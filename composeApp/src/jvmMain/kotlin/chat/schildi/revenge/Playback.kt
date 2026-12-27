package chat.schildi.revenge

import androidx.compose.runtime.*
import chat.schildi.revenge.config.ScAppDirs
import chat.schildi.revenge.model.*
import io.element.android.libraries.matrix.api.core.*
import io.element.android.libraries.matrix.api.media.toFile
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

internal expect suspend fun playRecording(file: File, offset: Long, speed: Float, tick: (Long, Long) -> Unit)

internal data class Recording(
    val session: SessionId, val room: RoomId, val event: EventId, val sender: String,
    val type: MessageTypeWithAttachment, val duration: Long, val mime: String?,
) {
    val id = "${session.value}/${event.value}"
    val shape = type.mediaShape()
}

internal fun EventTimelineItem.recording(session: SessionId, room: RoomId): Recording? {
    val type = (content as? MessageContent)?.type as? MessageTypeWithAttachment ?: return null
    if (!type.mediaShape().inlineAudio) return null
    val info = when (type) {
        is AudioMessageType -> type.info
        is VoiceMessageType -> type.info
        else -> null
    }
    val duration = (type as? VoiceMessageType)?.details?.duration ?: info?.duration
    return Recording(session, room, eventId ?: return null, sender.value, type, duration?.inWholeMilliseconds ?: 0, info?.mimetype)
}

internal object Playback {
    private val history by lazy { Listening(File(ScAppDirs.getUserDataDir(), "listening.properties")) }
    private val saves = kotlinx.coroutines.channels.Channel<() -> Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    init {
        GlobalActionsScope.launch(Dispatchers.IO) {
            for (write in saves) write()
        }
    }

    private fun persist() {
        saves.trySend(history.snapshot())
    }

    private var revision by mutableStateOf(0)
    var current by mutableStateOf<Recording?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var speed by mutableStateOf(history.speed)
        private set
    private var queue = emptyList<Recording>()
    private val output = Mutex()
    private var worker: Job? = null
    private var lastSave = 0L

    fun progress(track: Recording): Progress {
        revision
        val saved = history[track.id]
        return if (saved.duration > 0) saved else saved.copy(duration = track.duration)
    }

    private fun update(track: Recording, value: Progress, flush: Boolean = true) {
        history[track.id] = value
        revision++
        if (flush || System.nanoTime() - lastSave > 2_000_000_000L) {
            lastSave = System.nanoTime()
            persist()
        }
    }

    fun retain(ids: List<SessionId>) {
        if (current?.let { it.session !in ids } == true) close()
        history.retain(ids.map { it.value })
        persist()
        revision++
    }

    fun close() {
        worker?.cancel()
        playing = false
        failed = false
        current = null
        queue = emptyList()
        persist()
    }

    fun cycle() {
        speed = nextSpeed(speed)
        history.speed = speed
        persist()
        if (playing) current?.let { start(it) }
    }

    fun seek(track: Recording, fraction: Float) {
        val value = progress(track)
        update(track, value.copy(position = (fraction.coerceIn(0f, 1f) * value.duration).toLong(), finished = false))
        if (current?.id == track.id && playing) start(track)
    }

    fun toggle(track: Recording, items: List<MatrixTimelineItem> = emptyList()) {
        if (current?.id == track.id && playing) {
            worker?.cancel()
            playing = false
            persist()
            return
        }
        if (current?.id != track.id || items.isNotEmpty()) {
            queue = if (!track.shape.voice) emptyList() else items.mapNotNull { (it as? MatrixTimelineItem.Event)?.event }
                .sortedBy { it.timestamp }.dropWhile { it.eventId != track.event }.drop(1)
                .filter { !it.isOwn }.mapNotNull { it.recording(track.session, track.room) }.filter { it.shape.voice }
        }
        start(track)
    }

    private fun start(track: Recording) {
        worker?.cancel()
        current = track
        playing = true
        failed = false
        val saved = progress(track)
        val offset = if (saved.finished) 0 else saved.position
        worker = GlobalActionsScope.launch(Dispatchers.Main) {
            try {
                output.withLock {
                    val loader = checkNotNull(UiState.currentClientFor(track.session)).matrixMediaLoader
                    loader.downloadMediaFile(
                        source = track.type.source, mimeType = track.mime ?: "audio/ogg",
                        filename = null, useCache = true,
                    ).getOrThrow().use { media ->
                        ensureActive()
                        playRecording(media.toFile(), offset, speed) { pos, duration ->
                            update(track, Progress(pos, duration.takeIf { it > 0 } ?: track.duration, heard = true), false)
                        }
                    }
                }
                ensureActive()
                val end = progress(track).duration
                update(track, Progress(end, end, heard = true, finished = true))
                playing = false
                val next = queue.nextUnheard { progress(it).heard }
                if (next == null) close() else {
                    queue = queue.dropWhile { it != next }.drop(1)
                    start(next)
                }
            } catch (failure: Exception) {
                ensureActive()
                playing = false
                failed = true
            }
        }
    }
}
