/*
 * NowMe: in-app playback of received audio and voice messages.
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package chat.schildi.revenge.media

import co.touchlab.kermit.Logger
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.item.event.AudioMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VoiceMessageType
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * A platform audio output that plays one local file at a time. Calls are serialized by
 * [AudioPlayback]; implementations need not be thread-safe.
 */
interface PlatformAudioPlayer {
    /** Start [file] at [positionMs]. [onCompletion] runs when the end is reached. */
    fun play(file: File, positionMs: Long, onCompletion: () -> Unit, onError: (Throwable) -> Unit)
    fun pause()
    fun resume()
    fun seekTo(positionMs: Long)
    fun stop()

    /** Current position in milliseconds. */
    val positionMs: Long

    /** Duration of the current file in milliseconds, if the platform knows it. */
    val durationMs: Long?
}

/** Null if the platform cannot play audio in-app (the old "open with another app" path is used then). */
internal expect fun createPlatformAudioPlayer(): PlatformAudioPlayer?

/** What to play: one attachment of one event. */
data class AudioPlaybackTarget(
    val sessionId: SessionId,
    val roomId: RoomId,
    val source: MediaSource,
    val mimeType: String?,
    val filename: String?,
    /** Event timestamp, used for the local file name of the download. */
    val sourceTimestamp: Long,
    /** Duration announced by the sender, if any. */
    val announcedDurationMs: Long?,
) {
    val key: String get() = "${sessionId.value}|${source.safeUrl}"
}

fun MessageType.audioPlaybackTarget(sessionId: SessionId, roomId: RoomId, sourceTimestamp: Long): AudioPlaybackTarget? =
    when (this) {
        is VoiceMessageType -> AudioPlaybackTarget(
            sessionId, roomId, source, info?.mimetype, filename, sourceTimestamp, info?.duration?.inWholeMilliseconds,
        )
        is AudioMessageType -> AudioPlaybackTarget(
            sessionId, roomId, source, info?.mimetype, filename, sourceTimestamp, info?.duration?.inWholeMilliseconds,
        )
        else -> null
    }

data class AudioPlaybackState(
    val key: String,
    val isPlaying: Boolean,
    val isLoading: Boolean,
    val positionMs: Long,
    val durationMs: Long?,
    val failed: Boolean = false,
) {
    /** Progress in 0..1, or null while the duration is unknown. */
    val progress: Float?
        get() = durationMs?.takeIf { it > 0 }?.let { (positionMs.toFloat() / it).coerceIn(0f, 1f) }
}

/**
 * The single in-app audio player: one message plays at a time, starting another one stops the
 * previous. Downloads go through [MediaDownloadRepo], so a file opened before is reused.
 */
@OptIn(ExperimentalCoroutinesApi::class)
object AudioPlayback {
    private val log = Logger.withTag("AudioPlayback")
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)
    // A player call that throws (device gone, player in an invalid state) must never crash the app
    private val scope = CoroutineScope(
        SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, t ->
            log.w("Audio playback error: ${t::class.simpleName}")
            current?.let { fail(it) }
        }
    )

    private val player: PlatformAudioPlayer? by lazy {
        runCatching { createPlatformAudioPlayer() }
            .onFailure { log.w("No in-app audio player: ${it::class.simpleName}") }
            .getOrNull()
    }

    val isSupported: Boolean get() = player != null

    private val _state = MutableStateFlow<AudioPlaybackState?>(null)
    val state: StateFlow<AudioPlaybackState?> = _state.asStateFlow()

    private var current: AudioPlaybackTarget? = null
    private var loadJob: Job? = null
    private var tickJob: Job? = null

    /** Play [target], or pause / resume it if it is the current one. */
    fun toggle(target: AudioPlaybackTarget) {
        scope.launch {
            val state = _state.value
            if (state != null && state.key == target.key && !state.failed) {
                if (state.isLoading) return@launch
                if (state.isPlaying) {
                    player?.pause()
                    _state.update { it?.copy(isPlaying = false, positionMs = player?.positionMs ?: it.positionMs) }
                    tickJob?.cancel()
                } else {
                    player?.resume()
                    _state.update { it?.copy(isPlaying = true) }
                    startTicking()
                }
            } else {
                start(target, startFraction = null)
            }
        }
    }

    /** Jump to [fraction] (0..1) of [target]; starts it if it is not the current one. */
    fun seek(target: AudioPlaybackTarget, fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        scope.launch {
            val state = _state.value
            if (state != null && state.key == target.key && !state.isLoading && !state.failed) {
                val duration = state.durationMs ?: return@launch
                val position = (duration * clamped).toLong()
                player?.seekTo(position)
                _state.update { it?.copy(positionMs = position) }
            } else {
                start(target, startFraction = clamped)
            }
        }
    }

    fun stop() {
        scope.launch { stopInternal() }
    }

    /**
     * NowMe: stop playback if it belongs to [roomId] of [sessionId]. Called when that room screen
     * is left or disposed, so audio never keeps going in the background of another screen.
     */
    fun stopForRoom(sessionId: SessionId, roomId: RoomId) {
        scope.launch {
            val target = current ?: return@launch
            if (target.sessionId == sessionId && target.roomId == roomId) stopInternal()
        }
    }

    private fun stopInternal() {
        loadJob?.cancel()
        tickJob?.cancel()
        player?.stop()
        current = null
        _state.value = null
    }

    private fun start(target: AudioPlaybackTarget, startFraction: Float?) {
        val player = player ?: return
        stopInternal()
        current = target
        _state.value = AudioPlaybackState(
            key = target.key,
            isPlaying = false,
            isLoading = true,
            positionMs = 0,
            durationMs = target.announcedDurationMs,
        )
        loadJob = scope.launch {
            val file = MediaDownloadRepo.requestAttachmentDownload(
                sessionId = target.sessionId,
                roomId = target.roomId,
                sourceTimestamp = target.sourceTimestamp,
                mediaSource = target.source,
                mimeType = target.mimeType,
                filename = target.filename,
            ).getOrElse {
                log.w("Audio download failed: ${it::class.simpleName}")
                fail(target)
                return@launch
            }
            if (current != target) return@launch
            val startMs = startFraction?.let { fraction ->
                target.announcedDurationMs?.let { (it * fraction).toLong() }
            } ?: 0L
            try {
                player.play(
                    file = file,
                    positionMs = startMs,
                    onCompletion = { scope.launch { onCompleted(target) } },
                    onError = { error ->
                        log.w("Audio playback failed: ${error::class.simpleName}")
                        scope.launch { fail(target) }
                    },
                )
            } catch (t: Throwable) {
                log.w("Audio playback failed: ${t::class.simpleName}")
                fail(target)
                return@launch
            }
            _state.value = AudioPlaybackState(
                key = target.key,
                isPlaying = true,
                isLoading = false,
                positionMs = startMs,
                durationMs = player.durationMs ?: target.announcedDurationMs,
            )
            startTicking()
        }
    }

    private fun onCompleted(target: AudioPlaybackTarget) {
        if (current != target) return
        tickJob?.cancel()
        player?.stop()
        current = null
        _state.value = null
    }

    private fun fail(target: AudioPlaybackTarget) {
        if (current != target) return
        tickJob?.cancel()
        runCatching { player?.stop() }
        current = null
        _state.value = AudioPlaybackState(
            key = target.key,
            isPlaying = false,
            isLoading = false,
            positionMs = 0,
            durationMs = target.announcedDurationMs,
            failed = true,
        )
    }

    private fun startTicking() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (isActive) {
                val player = player ?: break
                _state.update { state ->
                    state?.takeIf { it.isPlaying }?.copy(
                        positionMs = player.positionMs,
                        durationMs = player.durationMs ?: state.durationMs,
                    ) ?: state
                }
                delay(TICK_MS)
            }
        }
    }

    private const val TICK_MS = 100L
}
