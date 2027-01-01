package chat.schildi.revenge.model

import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange
import chat.schildi.lib.preferences.ComposerFormat
import chat.schildi.revenge.GlobalActionsScope
import chat.schildi.revenge.ScCoroutines
import chat.schildi.revenge.config.ScAppDirs
import chat.schildi.revenge.model.conversation.ConversationPermissions
import chat.schildi.revenge.config.writeTextAtomically
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import co.touchlab.kermit.Logger
import com.beeper.android.messageformat.composer.MatrixMarkdownTextFieldState
import com.beeper.android.messageformat.markdown.MarkdownFeature
import com.beeper.android.messageformat.markdown.MatrixFormattedMessageDraft
import com.beeper.android.messageformat.markdown.MatrixInlineEntity
import com.beeper.android.messageformat.markdown.MatrixMarkdownContent
import com.beeper.android.messageformat.markdown.MatrixMarkdownParser
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.AudioInfo
import io.element.android.libraries.matrix.api.media.FileInfo
import io.element.android.libraries.matrix.api.media.ImageInfo
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.media.VideoInfo
import io.element.android.libraries.matrix.api.room.IntentionalMention
import io.element.android.libraries.matrix.api.timeline.InMemoryMediaThumbnail
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.api.timeline.item.event.InReplyTo
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Transient
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.encodeToJsonElement
import java.io.File
import kotlin.time.Duration.Companion.seconds

data class DraftKey(
    val sessionId: SessionId,
    val roomId: RoomId,
    val threadId: ThreadId?,
)

@Serializable
enum class DraftType {
    TEXT,
    NOTICE,
    EMOTE,
    EDIT,
    EDIT_CAPTION,
    REACTION,
    STICKER,
    ATTACHMENT,
    CUSTOM_EVENT,
    CUSTOM_STATE_EVENT,
}

fun DraftType.shouldSendTypingIndicator() = when (this) {
    DraftType.TEXT,
    DraftType.EMOTE,
    DraftType.ATTACHMENT -> true
    DraftType.NOTICE,
    DraftType.EDIT,
    DraftType.EDIT_CAPTION,
    DraftType.REACTION,
    DraftType.STICKER,
    DraftType.CUSTOM_EVENT,
    DraftType.CUSTOM_STATE_EVENT -> false
}

// Whether it's *technically* possible to send empty (not whether you *should*).
fun DraftType.canSendEmpty() = when (this) {
    DraftType.TEXT,
    DraftType.NOTICE,
    DraftType.EMOTE,
    DraftType.EDIT,
    DraftType.EDIT_CAPTION -> true
    else -> false
}

fun DraftType.sendsNewTimelineMessage() = when (this) {
    DraftType.TEXT,
    DraftType.NOTICE,
    DraftType.EMOTE,
    DraftType.STICKER,
    DraftType.ATTACHMENT,
    DraftType.CUSTOM_EVENT -> true
    DraftType.REACTION,
    DraftType.EDIT,
    DraftType.EDIT_CAPTION,
    DraftType.CUSTOM_STATE_EVENT -> false
}

@Serializable
sealed interface DraftAttachmentSource {
    val filename: String?

    @Serializable
    @SerialName("local")
    data class Local(
        val path: String,
        val isFileAppOwned: Boolean
    ) : DraftAttachmentSource {
        @Transient
        val file = File(path)
        @Transient
        override val filename: String = file.name
    }

    @Serializable
    @SerialName("remote")
    data class Remote(
        val mediaSource: MediaSource,
        override val filename: String?,
    ) : DraftAttachmentSource
}

val Attachment.fileOrNull: File?
    get() = (source as? DraftAttachmentSource.Local)?.file

sealed interface Attachment {
    val source: DraftAttachmentSource
    val info: JsonElement

    val isFileAppOwned: Boolean
        get() = (source as? DraftAttachmentSource.Local)?.isFileAppOwned == true

    sealed interface VisualAttachment : Attachment {
        val thumbnail: InMemoryMediaThumbnail?
    }

    data class Audio(
        override val source: DraftAttachmentSource,
        val audioInfo: AudioInfo,
    ) : Attachment {
        override val info = Json.encodeToJsonElement(audioInfo)
    }
    data class Generic( // Not called "File" to make it less confusing with java File
        override val source: DraftAttachmentSource,
        val fileInfo: FileInfo,
    ) : Attachment {
        override val info = Json.encodeToJsonElement(fileInfo)
    }
    data class Image(
        override val source: DraftAttachmentSource,
        override val thumbnail: InMemoryMediaThumbnail?,
        val imageInfo: ImageInfo,
    ) : VisualAttachment {
        override val info = Json.encodeToJsonElement(imageInfo)
    }
    data class Video(
        override val source: DraftAttachmentSource,
        override val thumbnail: InMemoryMediaThumbnail?,
        val videoInfo: VideoInfo,
    ) : VisualAttachment {
        override val info = Json.encodeToJsonElement(videoInfo)
    }
}

sealed interface ComposerState {
    fun isEmpty(): Boolean

    data object ComposerLessTimeline : ComposerState {
        override fun isEmpty() = true
    }

    data object NoSendPermission : ComposerState {
        override fun isEmpty() = true
    }
}

data class DraftAuxState(
    val type: DraftType = DraftType.TEXT,
    val inReplyTo: InReplyTo? = null,
    val editEventId: EventOrTransactionId? = null, // Only for DraftType.EDIT and DraftType.EDIT_CAPTION
    val initialBody: String = "", // For edits the original message content, else empty
    val attachments: List<Attachment> = emptyList(), // Mandatory for DraftType.ATTACHMENT, otherwise unused
    val customEventType: String? = null, // Only for DraftType.CUSTOM_EVENT and DraftType.CUSTOM_STATE_EVENT
    val stateKey: String? = null, // Only for DraftType.CUSTOM_STATE_EVENT
)

internal const val MAX_ATTACHMENTS = 20
internal const val ATTACHMENT_LIMIT_MESSAGE = "You can attach up to 20 files per message."

internal fun DraftAuxState.addFiles(files: List<Attachment>): DraftAuxState {
    if (files.isEmpty() || editEventId != null || attachments.size + files.size > MAX_ATTACHMENTS) return this
    return copy(type = DraftType.ATTACHMENT, attachments = attachments + files)
}

internal fun DraftAuxState.removeFile(index: Int): DraftAuxState {
    if (index !in attachments.indices) return this
    val remaining = attachments.filterIndexed { i, _ -> i != index }
    return copy(attachments = remaining, type = if (remaining.isEmpty()) DraftType.TEXT else DraftType.ATTACHMENT)
}

internal suspend fun DraftAuxState.queueFiles(
    caption: String?,
    send: suspend (Int, Attachment, String?, InReplyTo?) -> Result<Unit>,
    progress: (DraftAuxState) -> Unit,
): Result<Unit> {
    for ((index, file) in attachments.withIndex()) {
        val result = send(index, file, caption.takeIf { index == 0 }, inReplyTo.takeIf { index == 0 })
        if (result.isFailure) return result
        if (index < attachments.lastIndex) {
            progress(DraftAuxState(type = DraftType.ATTACHMENT, attachments = attachments.drop(index + 1)))
        }
    }
    return Result.success(Unit)
}

class DraftEdits internal constructor(initial: PersistedDraft? = null) {
    private var previous = initial

    @Synchronized
    internal fun timestamp(record: PersistedDraft): PersistedDraft {
        val old = previous
        if (old != null && old.copy(updatedAt = 0) == record) return old
        return record.copy(updatedAt = System.currentTimeMillis()).also { previous = it }
    }
}

data class DraftStateWrapper(
    val edits: DraftEdits = DraftEdits(),
    val textFieldState: MatrixMarkdownTextFieldState = MatrixMarkdownTextFieldState(),
    val auxState: DraftAuxState = DraftAuxState(),
) {
    fun snapshot() = DraftValue(auxState, textFieldState.content, textFieldState.selection)
}

/**
 * Snapshot of states held by [DraftStateWrapper].
 */
data class DraftValue(
    val auxState: DraftAuxState = DraftAuxState(),
    val textContent: MatrixMarkdownContent = MatrixMarkdownContent("", emptyList()),
    val textSelection: TextRange = TextRange(0),
): ComposerState {
    val type: DraftType
        get() = auxState.type
    val inReplyTo: InReplyTo?
        get() = auxState.inReplyTo
    val editEventId: EventOrTransactionId?
        get() = auxState.editEventId
    val initialBody: String
        get() = auxState.initialBody
    val attachment: Attachment?
        get() = auxState.attachments.firstOrNull()
    val customEventType: String?
        get() = auxState.customEventType
    val stateKey: String?
        get() = auxState.stateKey

    val rawBody: String
        get() = textContent.text.trim()
    val formatOverride: ComposerFormat? = when (type) {
        DraftType.TEXT,
        DraftType.NOTICE,
        DraftType.EMOTE,
        DraftType.EDIT,
        DraftType.ATTACHMENT,
        DraftType.EDIT_CAPTION -> null
        else -> ComposerFormat.PLAIN
    }

    val fullBodyCustomEmote = (textContent.entities.singleOrNull() as? MatrixInlineEntity.InlineImage)?.takeIf {
        it.start == 0 && it.end == textContent.text.length
    }
    private val customEmoteUsage = fullBodyCustomEmote?.pack?.usage
    val isValidReaction = textContent.entities.isEmpty() ||
            (fullBodyCustomEmote != null && (customEmoteUsage.isNullOrEmpty() || "emoticon" in customEmoteUsage))
    val isValidSticker = fullBodyCustomEmote != null && (customEmoteUsage.isNullOrEmpty() || "sticker" in customEmoteUsage)

    val allowsMention = when (type) {
        DraftType.TEXT,
        DraftType.NOTICE,
        DraftType.EMOTE,
        DraftType.ATTACHMENT,
        DraftType.EDIT,
        DraftType.EDIT_CAPTION -> true
        DraftType.REACTION,
        DraftType.STICKER,
        DraftType.CUSTOM_EVENT,
        DraftType.CUSTOM_STATE_EVENT -> false
    }
    val allowsCustomEmote = when (type) {
        DraftType.TEXT,
        DraftType.NOTICE,
        DraftType.EMOTE,
        DraftType.ATTACHMENT,
        DraftType.EDIT,
        DraftType.EDIT_CAPTION,
        DraftType.REACTION -> true
        DraftType.STICKER,
        DraftType.CUSTOM_EVENT,
        DraftType.CUSTOM_STATE_EVENT -> false
    }
    val allowsImagePackImage = type == DraftType.STICKER || allowsCustomEmote

    override fun isEmpty() = attachment?.takeIf { type == DraftType.ATTACHMENT } == null &&
            (textContent.text.isBlank() || textContent.text == initialBody)
    fun canSend() = !isEmpty() && when (type) {
        DraftType.STICKER -> isValidSticker
        DraftType.REACTION -> isValidReaction
        else -> true
    }
    /** Whether an attachment can be added to the current composer state without dropping state. */
    fun canAddAttachment() = editEventId == null && (type == DraftType.TEXT || type == DraftType.ATTACHMENT)

    fun bodyValidationError() = when (type) {
        DraftType.CUSTOM_STATE_EVENT,
        DraftType.CUSTOM_EVENT -> {
            try {
                Json.parseToJsonElement(textContent.text)
                null
            } catch (e: SerializationException) {
                e.message
            }
        }
        else -> null
    }
}

object DraftRepo {
    private data class RepoState(
        val drafts: ImmutableMap<DraftKey, DraftStateWrapper> = persistentMapOf(),
        val sending: Set<DraftKey> = emptySet(),
        val loadingAttachment: Set<DraftKey> = emptySet(),
    )

    private val log = Logger.withTag("DraftRepo")
    private val repoState = MutableStateFlow(RepoState())
    private val drafts = repoState.map { it.drafts }.distinctUntilChanged()
    private val persistenceScope = ScCoroutines.scope(Dispatchers.IO, "DraftPersistence")

    @OptIn(ExperimentalCoroutinesApi::class)
    private val persistenceChanges = repoState.flatMapLatest { state ->
        snapshotFlow { state.drafts.values.map { it.textFieldState.content } }
    }.map {
        withContext(Dispatchers.Main) { SyncedDrafts.localChanges() }
    }

    private val file by lazy { File(ScAppDirs.getUserDataDir(), "drafts.json") }
    private val serializer = ListSerializer(PersistedDraft.serializer())
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val writing = Mutex()
    private var persistenceJob: Job? = null
    @Volatile private var restored = false

    @Synchronized
    @OptIn(FlowPreview::class)
    fun startPersistence() {
        if (persistenceJob != null) return
        persistenceJob = persistenceScope.launch {
            val records = try {
                if (file.exists()) json.decodeFromString(serializer, file.readText()) else null
            } catch (e: java.io.IOException) {
                log.w("Could not read drafts.json", e)
                null
            } catch (_: IllegalArgumentException) {
                log.w("Could not decode drafts.json")
                null
            }
            records.orEmpty().forEach { record ->
                record.history?.let { SyncedDrafts.history[record.key()] = it }
            }
            val savedDrafts = records.orEmpty()
                .mapNotNull { record -> record.restore()?.let { record.key() to it } }
                .toMap()
            withContext(Dispatchers.Main) {
                repoState.update { current ->
                    val restorable = savedDrafts - current.sending
                    val merged = restorable + current.drafts.filter { (key, draft) ->
                        key !in restorable || !draft.snapshot().isEmpty()
                    }
                    current.copy(drafts = merged.toPersistentMap())
                }
            }
            restored = true
            persistenceScope.launch { SyncedDrafts.start() }
            merge(persistenceChanges, SyncedDrafts.changes.map { Unit })
                .debounce(1.seconds).collect { saveDrafts() }
        }
    }

    // Serialize snapshot and replacement together so a pending debounce cannot undo a scheduled edit.
    internal suspend fun flushDrafts() = withContext(Dispatchers.IO) {
        writing.withLock {
            check(restored)
            val records = snapshotFlow {
                val drafts = repoState.value.drafts
                (drafts.keys + SyncedDrafts.history.keys).mapNotNull { key ->
                    val draft = drafts[key]
                    val record = draft?.let { PersistedDraft.from(key, it) }
                    val history = SyncedDrafts.history[key] ?: return@mapNotNull record
                    // An edit or reaction is not persisted: keep the text it set aside, an empty one would erase it everywhere.
                    val aside = if (draft == null || draft.auxState.type == DraftType.TEXT || history.clearing) null else history.synced
                    record?.copy(history = history) ?: PersistedDraft(
                        key.sessionId.value, key.roomId.value, type = DraftType.TEXT,
                        text = aside?.text ?: draft?.takeIf { it.auxState.type == DraftType.TEXT }?.textFieldState?.content?.text.orEmpty(),
                        replyToEventId = if (aside != null) aside.reply
                        else draft?.takeIf { it.auxState.type == DraftType.TEXT }?.auxState?.inReplyTo?.eventId?.value,
                        history = history,
                    )
                }
            }.first()
            file.writeTextAtomically(json.encodeToString(serializer, records))
        }
    }

    private suspend fun saveDrafts() {
        try {
            flushDrafts()
        } catch (e: java.io.IOException) {
            log.w("Could not write drafts.json", e)
        } catch (e: SerializationException) {
            log.w("Could not encode drafts.json", e)
        }
    }

    internal suspend fun stopAndFlush() {
        persistenceJob?.cancelAndJoin()
        if (restored) saveDrafts()
    }

    internal fun updateReplyPreview(draftKey: DraftKey, expected: InReplyTo.NotLoaded, preview: InReplyTo) {
        if (preview.eventId != expected.eventId) return
        repoState.update { current ->
            val draft = current.drafts[draftKey] ?: return@update current
            if (draftKey in current.sending || draft.auxState.inReplyTo !== expected) return@update current
            val updated = draft.copy(auxState = draft.auxState.copy(inReplyTo = preview))
            current.copy(drafts = (current.drafts + (draftKey to updated)).toPersistentMap())
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    internal val inboxDrafts = drafts.flatMapLatest { current ->
        snapshotFlow {
            current.mapNotNull { (key, draft) ->
                PersistedDraft.from(key, draft)?.let { ScopedRoomKey(key.sessionId, key.roomId) to it }
            }.groupBy({ it.first }, { it.second }).mapValues { entry -> entry.value.maxBy { it.updatedAt } }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val threadsWithDrafts = drafts.flatMapLatest {
        snapshotFlow {
            it.filterValues {
                !it.snapshot().isEmpty()
            }.keys.groupBy {
                ScopedRoomKey(it.sessionId, it.roomId)
            }.mapValues {
                it.value.map { it.threadId }.toPersistentList()
            }.toPersistentMap()
        }
    }

    fun tryBeginSend(draftKey: DraftKey): Boolean {
        while (true) {
            val current = repoState.value
            if (draftKey in current.sending || draftKey in current.loadingAttachment) return false
            if (repoState.compareAndSet(current, current.copy(sending = current.sending + draftKey))) return true
        }
    }

    internal fun restoreWhileSending(key: DraftKey, restored: DraftStateWrapper): Boolean {
        while (true) {
            val current = repoState.value
            if (key !in current.sending || key in current.loadingAttachment) return false
            val draft = current.drafts[key]
            if (draft != null && (draft.textFieldState.content.text.isNotEmpty() || draft.auxState != DraftAuxState())) return false
            val updated = current.copy(drafts = (current.drafts + (key to restored)).toPersistentMap())
            if (repoState.compareAndSet(current, updated)) return true
        }
    }

    internal fun keepUnqueued(key: DraftKey, aux: DraftAuxState) {
        // The caption went out with the first file.
        lookupDraft(key)?.snapshot()?.takeIf { it.rawBody.isNotEmpty() }?.let { SyncedDrafts.sent(key, it) }
        val remaining = DraftStateWrapper(auxState = aux)
        repoState.update { current ->
            current.copy(drafts = (current.drafts + (key to remaining)).toPersistentMap())
        }
    }

    fun clearSendInProgress(draftKey: DraftKey) {
        repoState.update { it.copy(sending = it.sending - draftKey) }
        if (SyncedDrafts.history[draftKey]?.clearing == true) SyncedDrafts.flush(draftKey)
    }

    fun tryBeginLoadAttachmentAsync(draftKey: DraftKey): Boolean {
        while (true) {
            val current = repoState.value
            if (draftKey in current.sending || draftKey in current.loadingAttachment) return false
            if (repoState.compareAndSet(current, current.copy(loadingAttachment = current.loadingAttachment + draftKey))) return true
        }
    }

    fun clearLoadAttachmentInProgress(draftKey: DraftKey) {
        repoState.update { it.copy(loadingAttachment = it.loadingAttachment - draftKey) }
    }

    fun update(draftKey: DraftKey, draftState: DraftAuxState) {
        update(draftKey) { draftState }
    }

    fun update(
        draftKey: DraftKey,
        transform: (DraftAuxState) -> DraftAuxState,
    ): Boolean = mutateDraft(draftKey) { old ->
        val auxState = transform(old?.auxState ?: DraftAuxState()).sanitized()
        old?.copy(auxState = auxState) ?: DraftStateWrapper(auxState = auxState)
    }

    fun replace(
        draftKey: DraftKey,
        state: DraftStateWrapper,
    ): Boolean = mutateDraft(draftKey) { state }

    private fun mutateDraft(
        draftKey: DraftKey,
        transform: (DraftStateWrapper?) -> DraftStateWrapper,
    ): Boolean {
        while (true) {
            val current = repoState.value
            if (draftKey in current.sending) {
                log.i { "Drop composer update while send is in progress" }
                return false
            }
            val old = current.drafts[draftKey]
            val new = transform(old)
            if (old == new) return false
            val updated = current.copy(drafts = (current.drafts + (draftKey to new)).toPersistentMap())
            if (repoState.compareAndSet(current, updated)) {
                val retained = new.auxState.attachments.map { it.fileOrNull?.absoluteFile }
                old?.auxState?.attachments.orEmpty().filter {
                    it.isFileAppOwned && it.fileOrNull?.absoluteFile !in retained
                }.distinctBy { it.fileOrNull }.forEach { oldAttachment ->
                    oldAttachment.fileOrNull?.let { file ->
                        GlobalActionsScope.launch {
                            if (!file.delete() && file.exists()) {
                                log.w("Failed to delete composer attachment ${file.name}")
                            }
                            file.parentFile?.delete()
                        }
                    }
                }
                return true
            }
        }
    }

    internal fun keys() = repoState.value.drafts.keys

    internal fun syncBody(key: DraftKey): DraftBody? {
        val state = repoState.value
        if (key in state.sending || key in state.loadingAttachment) return null
        val draft = state.drafts[key]?.snapshot() ?: return DraftBody()
        // Attachments stay on this device until the user sends them.
        if (draft.type != DraftType.TEXT || draft.auxState.attachments.isNotEmpty() ||
            draft.textContent.entities.isNotEmpty() || draft.textContent.text.length > 20000
        ) return null
        return DraftBody(draft.textContent.text, draft.inReplyTo?.eventId?.value)
    }

    internal fun applyRemote(key: DraftKey, remote: RemoteDraft): Boolean {
        val field = MatrixMarkdownTextFieldState()
        field.edit { replace(0, length, remote.text) }
        return replace(key, DraftStateWrapper(
            textFieldState = field,
            auxState = DraftAuxState(inReplyTo = remote.reply?.let { InReplyTo.NotLoaded(EventId(it)) }),
        ))
    }

    fun deleteDraft(draftKey: DraftKey) {
        lookupDraft(draftKey)?.snapshot()?.let { SyncedDrafts.sent(draftKey, it) }
        repoState.update {
            it.copy(drafts = (it.drafts - draftKey).toPersistentMap())
        }
    }

    fun lookupDraft(draftKey: DraftKey?) = draftKey?.let { repoState.value.drafts[it] }

    fun isSendInProgress(draftKey: DraftKey) = draftKey in repoState.value.sending

    fun ensureDraftState(draftKey: DraftKey): DraftStateWrapper {
        return repoState.updateAndGet {
            if (draftKey in it.drafts) {
                it
            } else {
                it.copy(drafts = (it.drafts + (draftKey to DraftStateWrapper())).toPersistentMap())
            }
        }.drafts.getValue(draftKey)
    }

    fun followSendInProgress(draftKey: DraftKey?): Flow<Boolean> {
        return if (draftKey == null) {
            flowOf(false)
        } else {
            repoState.map { draftKey in it.sending }.distinctUntilChanged()
        }
    }

    fun followIsLoadingAttachment(draftKey: DraftKey?): Flow<Boolean> {
        return if (draftKey == null) {
            flowOf(false)
        } else {
            repoState.map { draftKey in it.loadingAttachment }.distinctUntilChanged()
        }
    }


    fun followComposerTextFieldState(draftKey: DraftKey): Flow<MatrixMarkdownTextFieldState> = drafts.map {
        it[draftKey]?.textFieldState ?: ensureDraftState(draftKey).textFieldState
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun followComposerState(draftKey: DraftKey?, permissions: Flow<ConversationPermissions?>): Flow<ComposerState> {
        return if (draftKey == null) {
            flowOf(ComposerState.ComposerLessTimeline)
        } else {
            combine(
                drafts,
               permissions
            ) { drafts, permissions ->
                val draft = drafts[draftKey]
                val draftAllowed = when (draft?.auxState?.type) {
                    DraftType.REACTION -> permissions?.canSendReactions != false
                    else -> permissions?.canSendMessages != false
                }
                Pair(draftAllowed, draft.takeIf { draftAllowed })
            }
                .distinctUntilChanged()
                .flatMapLatest { (draftAllowed, draft) ->
                    if (draftAllowed) {
                        snapshotFlow {
                            draft?.snapshot() ?: DraftValue()
                        }
                    } else {
                        flowOf(ComposerState.NoSendPermission)
                    }
                }
        }
    }

    private fun DraftAuxState.sanitized(): DraftAuxState {
        var result = this
        // Enforce draft type were it's clear, rather than dropping the reference on accident
        if (attachments.isNotEmpty() && type != DraftType.ATTACHMENT) {
            log.w("Unexpected attachment for draft type $type, enforce attachment")
            result = result.copy(type = DraftType.ATTACHMENT)
        }
        // Clear draft types with insufficient information
        val isDraftTypeFulfilled = when (type) {
            DraftType.TEXT,
            DraftType.NOTICE,
            DraftType.EMOTE,
            DraftType.STICKER -> true
            DraftType.EDIT,
            DraftType.EDIT_CAPTION -> editEventId != null
            DraftType.REACTION -> inReplyTo != null
            DraftType.ATTACHMENT -> attachments.isNotEmpty()
            DraftType.CUSTOM_EVENT,
            DraftType.CUSTOM_STATE_EVENT -> customEventType != null
        }
        if (!isDraftTypeFulfilled) {
            log.e("Unsatisfied draft type $type, fall back to text")
            result = result.copy(type = DraftType.TEXT)
        }
        // initial body sanity
        val expectInitialBody = if (editEventId == null) {
            ""
        } else {
            null
        }
        if (expectInitialBody != null && initialBody != expectInitialBody) {
            log.w("Unexpected initial body for draft type $type, edit $editEventId, correcting")
            result = result.copy(initialBody = expectInitialBody)
        }
        return result
    }
}

val MatrixInlineEntity.textRange: TextRange
    get() = TextRange(start, end)

fun MatrixMarkdownContent.toFormattedDraft(
    format: ComposerFormat,
    markdownFeatures: Set<MarkdownFeature>,
): MatrixFormattedMessageDraft {
    val body = when (format) {
        ComposerFormat.MARKDOWN -> return MatrixMarkdownParser(markdownFeatures).toDraft(this)
        ComposerFormat.HTML -> {
            val parser = MatrixMarkdownParser(emptySet())
            expandEntities { entity, visibleText ->
                parser.toHtml(visibleText, listOf(entity.moved(0, visibleText.length)))
            }
        }
        ComposerFormat.PLAIN -> expandEntities { entity, visibleText ->
            when (entity) {
                is MatrixInlineEntity.UserMention -> entity.userId
                else -> entity.sentText(visibleText)
            }
        }
    }
    return MatrixFormattedMessageDraft(
        body = body,
        formattedBody = body.takeIf { format == ComposerFormat.HTML },
        mentionedUserIds = entities.filterIsInstance<MatrixInlineEntity.UserMention>().map { it.userId }.distinct(),
        mentionsRoom = entities.any { it is MatrixInlineEntity.RoomMention },
    )
}

private inline fun MatrixMarkdownContent.expandEntities(
    render: (MatrixInlineEntity, String) -> String,
): String = buildString {
    var offset = 0
    for (entity in entities) {
        append(text, offset, entity.start)
        append(render(entity, text.substring(entity.start, entity.end)))
        offset = entity.end
    }
    append(text, offset, text.length)
}.trim()

val MatrixFormattedMessageDraft.intentionalMentions: List<IntentionalMention>
    get() = mentionedUserIds.map { IntentionalMention.User(UserId(it)) } + listOfNotNull(
        IntentionalMention.Room.takeIf { mentionsRoom }
    )
