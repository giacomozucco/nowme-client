package chat.schildi.revenge.model.conversation

import chat.schildi.revenge.config.ScAppDirs
import co.touchlab.kermit.Logger
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.ThreadId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** NowMe: a recording that could not be sent, kept on this device until it is sent or discarded. */
@Serializable
data class UnsentVoice(
    val id: String,
    val sessionId: String,
    val roomId: String,
    val threadId: String?,
    val replyTo: String?,
    val durationMs: Long,
    val levels: List<Float>,
    val sending: Boolean = false,
    /** Only when the recording could not be moved to our folder. */
    val path: String? = null,
) {
    val file get() = path?.let(::File) ?: File(UnsentVoices.directory, "$id.ogg")
}

object UnsentVoices {
    private val log = Logger.withTag("UnsentVoices")
    internal val directory by lazy { File(ScAppDirs.getUserDataDir(), "unsent-voices") }
    private val voices = MutableStateFlow<List<UnsentVoice>>(emptyList())
    val all = voices.asStateFlow()

    private fun description(id: String) = File(directory, "$id.json")

    /** Restores what was kept, and forgets recordings of accounts that are gone. */
    @Synchronized
    fun retain(ids: List<SessionId>) {
        // No accounts may also mean that they are not loaded yet
        if (ids.isEmpty()) return
        val known = ids.map { it.value }.toSet()
        val restored = directory.listFiles { file -> file.extension == "json" }.orEmpty().sortedBy { it.lastModified() }.mapNotNull { file ->
            val voice = try {
                Json.decodeFromString<UnsentVoice>(file.readText())
            } catch (error: Exception) {
                // Keep the files: the recording may still be good
                log.w("Unreadable unsent voice message", error)
                return@mapNotNull null
            }
            if (voice.sessionId !in known) {
                file.delete()
                voice.file.delete()
                null
            } else voice.takeIf { it.file.exists() }
        }
        voices.update { current ->
            current.filter { it.sessionId in known } + restored.filter { voice -> current.none { it.id == voice.id } }
        }
    }

    /** Takes over [recording]. Whatever fails, it stays available at least until the app is closed. */
    @Synchronized
    internal fun keep(
        session: SessionId, room: RoomId, thread: ThreadId?,
        recording: File, durationMs: Long, levels: List<Float>, replyTo: EventId?,
    ) {
        var voice = UnsentVoice(
            id = UUID.randomUUID().toString(),
            sessionId = session.value,
            roomId = room.value,
            threadId = thread?.value,
            replyTo = replyTo?.value,
            durationMs = durationMs,
            levels = levels,
        )
        try {
            directory.mkdirs()
            Files.move(recording.toPath(), voice.file.toPath())
        } catch (error: Exception) {
            log.e("Failed to move an unsent voice message", error)
            voice.file.delete()
            voice = voice.copy(path = recording.path)
        }
        try {
            val temporary = File(directory, "${voice.id}.tmp")
            temporary.writeText(Json.encodeToString(voice))
            Files.move(temporary.toPath(), description(voice.id).toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (error: Exception) {
            log.e("Failed to describe an unsent voice message", error)
        }
        voices.update { it + voice }
    }

    /** False when it is already being sent. */
    @Synchronized
    internal fun start(voice: UnsentVoice): Boolean {
        val current = voices.value.find { it.id == voice.id }
        if (current == null || current.sending) return false
        set(voice, true)
        return true
    }

    @Synchronized
    internal fun failed(voice: UnsentVoice) = set(voice, false)

    private fun set(voice: UnsentVoice, sending: Boolean) =
        voices.update { all -> all.map { if (it.id == voice.id) it.copy(sending = sending) else it } }

    @Synchronized
    fun discard(voice: UnsentVoice) {
        description(voice.id).delete()
        voice.file.delete()
        voices.update { all -> all.filterNot { it.id == voice.id } }
    }
}
