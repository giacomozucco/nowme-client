package chat.schildi.revenge.model

import chat.schildi.resources.HardcodedStringHolder
import chat.schildi.resources.StringResourceHolder
import chat.schildi.revenge.actions.ActionContext
import chat.schildi.revenge.actions.AppMessage
import chat.schildi.revenge.notification.NotificationId
import chat.schildi.revenge.notification.platformNotifyAppMessage
import co.touchlab.kermit.Logger
import com.beeper.android.messageformat.composer.MatrixMarkdownTextFieldState
import com.beeper.android.messageformat.markdown.MatrixMarkdownContent
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import shire.res.generated.resources.Res
import shire.res.generated.resources.incoming_share_file_error

sealed interface SharedFile {
    val source: DraftAttachmentSource
    val mimeType: String?
    val sessionId: SessionId?

    data class Local(
        override val source: DraftAttachmentSource.Local,
        override val mimeType: String? = null,
    ) : SharedFile {
        override val sessionId: SessionId? = null
    }

    data class Remote(
        val attachment: Attachment,
        override val sessionId: SessionId,
    ) : SharedFile {
        override val source: DraftAttachmentSource
            get() = attachment.source
        override val mimeType: String? = when (attachment) {
            is Attachment.Audio -> attachment.audioInfo.mimetype
            is Attachment.Generic -> attachment.fileInfo.mimetype
            is Attachment.Image -> attachment.imageInfo.mimetype
            is Attachment.Video -> attachment.videoInfo.mimetype
        }
    }
}

// NowMe: only external shares become drafts.
data class PendingShare(
    val textContent: MatrixMarkdownContent?,
    val file: SharedFile?,
    val additionalFiles: List<SharedFile> = emptyList(),
) {
    val files get() = listOfNotNull(file) + additionalFiles
}

/**
 * Tracks incoming shared content (Android share intents, `file:` URIs on desktop)
 * waiting for the user to select a destination room from the inbox.
 */
object IncomingShare {
    private val log = Logger.withTag("IncomingShare")

    private val _share = MutableStateFlow<PendingShare?>(null)
    val share: StateFlow<PendingShare?> = _share.asStateFlow()

    fun set(text: String?, file: SharedFile?) {
        set(PendingShare(text?.let { MatrixMarkdownContent(it) }, file))
    }

    fun set(share: PendingShare) {
        _share.update { old ->
            old?.files?.forEach(::discardFile)
            if (share.textContent?.text.isNullOrBlank() && share.file == null) {
                null
            } else {
                share
            }
        }
    }

    /** Take the pending share without discarding its file; it becomes the composer draft's. */
    fun consume(): PendingShare? {
        val share = _share.value
        if (share != null) {
            _share.value = null
        }
        return share
    }

    fun clear(): Boolean {
        var didClear = false
        _share.update { old ->
            old?.files?.forEach(::discardFile)
            didClear = old != null
            null
        }
        return didClear
    }

    private fun discardFile(sharedFile: SharedFile) {
        val file = (sharedFile.source as? DraftAttachmentSource.Local)?.takeIf { it.isFileAppOwned }?.file ?: return
        if (file.parentFile?.deleteRecursively() == false) {
            log.w("Failed to delete shared file ${file.absolutePath}")
        }
    }

    suspend fun applyShare(
        context: ActionContext?,
        draftKey: DraftKey,
        share: PendingShare,
    ) {
        val textContent = share.textContent?.takeUnless { it.text.isBlank() }
        val files = share.files
        if (files.size + (DraftRepo.lookupDraft(draftKey)?.auxState?.attachments?.size ?: 0) > MAX_ATTACHMENTS) {
            files.forEach(::discardFile)
            val error = AppMessage(HardcodedStringHolder(ATTACHMENT_LIMIT_MESSAGE), isError = true)
            if (context != null) context.publishMessage(error)
            else platformNotifyAppMessage(NotificationId.AppMessage("ShareFailure"), error, transient = true)
            return
        }
        val attachments = files.mapNotNull { sharedFile ->
            when (sharedFile) {
                is SharedFile.Local -> {
                    val source = sharedFile.source
                    buildAttachmentForFile(source.file, sharedFile.mimeType, source.isFileAppOwned)
                        ?: run {
                            log.w("Failed to build attachment for shared file ${source.file.name}")
                            val message =
                                AppMessage(
                                    StringResourceHolder(
                                        Res.string.incoming_share_file_error,
                                        HardcodedStringHolder(source.file.name),
                                    ),
                                    isError = true,
                                )
                            if (context == null) {
                                platformNotifyAppMessage(
                                    NotificationId.AppMessage("ShareFailure"),
                                    message,
                                    transient = true,
                                )
                            } else {
                                context.publishMessage(message)
                            }
                            null
                        }
                }
                is SharedFile.Remote -> sharedFile.attachment
            } ?: run { discardFile(sharedFile); null }
        }

        val updated = withContext(Dispatchers.Main.immediate) {
            val old = DraftRepo.lookupDraft(draftKey)
            val aux = old?.auxState ?: DraftAuxState()
            if (aux.editEventId != null || aux.attachments.size + attachments.size > MAX_ATTACHMENTS) return@withContext false
            if (textContent == null) {
                DraftRepo.update(draftKey) { it.addFiles(attachments) }
            } else {
                val text = old?.textFieldState?.content?.appendShare(textContent) ?: textContent
                DraftRepo.replace(draftKey, DraftStateWrapper(
                    textFieldState = MatrixMarkdownTextFieldState(text),
                    auxState = aux.addFiles(attachments),
                ))
            }
        }
        if (!updated) files.forEach(::discardFile)
    }
}

internal fun MatrixMarkdownContent.appendShare(shared: MatrixMarkdownContent) =
    if (text.isEmpty()) shared else MatrixMarkdownContent(text + "\n" + shared.text, entities)
