/*
 * NowMe: in-app audio playback on desktop.
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package chat.schildi.revenge.media

import co.touchlab.kermit.Logger
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/**
 * The JDK can only play PCM, and voice messages are Ogg/Opus. Rather than adding a decoder
 * library, the system `ffmpeg` (present on the Linux desktops NowMe targets) decodes to PCM and
 * the JDK's own sound output (`javax.sound.sampled`) plays it. Without `ffmpeg` on the PATH there
 * is no in-app player and audio opens in an external app as before.
 */
internal actual fun createPlatformAudioPlayer(): PlatformAudioPlayer? {
    val ffmpeg = findExecutable("ffmpeg") ?: return null
    return FfmpegAudioPlayer(ffmpeg, findExecutable("ffprobe"))
}

private fun findExecutable(name: String): File? =
    System.getenv("PATH").orEmpty().split(File.pathSeparatorChar)
        .filter { it.isNotBlank() }
        .map { File(it, name) }
        .firstOrNull { it.isFile && it.canExecute() }

private class FfmpegAudioPlayer(
    private val ffmpeg: File,
    private val ffprobe: File?,
) : PlatformAudioPlayer {
    private val log = Logger.withTag("FfmpegAudioPlayer")

    private class Session(
        val file: File,
        val process: Process,
        val line: SourceDataLine,
        val startMs: Long,
        val onCompletion: () -> Unit,
        val onError: (Throwable) -> Unit,
    ) {
        @Volatile var stopped = false
        @Volatile var paused = false
        lateinit var thread: Thread
    }

    private var session: Session? = null
    private var currentFile: File? = null
    private var currentDurationMs: Long? = null
    private var onCompletionForFile: (() -> Unit)? = null
    private var onErrorForFile: ((Throwable) -> Unit)? = null

    override fun play(file: File, positionMs: Long, onCompletion: () -> Unit, onError: (Throwable) -> Unit) {
        stop()
        currentFile = file
        currentDurationMs = probeDurationMs(file)
        onCompletionForFile = onCompletion
        onErrorForFile = onError
        startAt(file, positionMs, onCompletion, onError, paused = false)
    }

    private fun startAt(
        file: File,
        positionMs: Long,
        onCompletion: () -> Unit,
        onError: (Throwable) -> Unit,
        paused: Boolean,
    ) {
        val process = ProcessBuilder(
            ffmpeg.absolutePath,
            "-nostdin", "-hide_banner", "-loglevel", "error",
            *SAFE_INPUT_OPTIONS,
            "-ss", String.format(Locale.ROOT, "%.3f", positionMs / 1000.0),
            "-i", file.absolutePath,
            "-vn", "-f", "s16le", "-acodec", "pcm_s16le",
            "-ac", CHANNELS.toString(), "-ar", SAMPLE_RATE.toString(),
            "-",
        )
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        val format = AudioFormat(SAMPLE_RATE.toFloat(), 16, CHANNELS, true, false)
        val line = try {
            AudioSystem.getSourceDataLine(format).apply { open(format) }
        } catch (t: Throwable) {
            process.destroyForcibly()
            throw t
        }
        if (!paused) line.start()
        val newSession = Session(file, process, line, positionMs, onCompletion, onError)
        newSession.paused = paused
        newSession.thread = Thread({ pump(newSession, process.inputStream) }, "nowme-audio").apply {
            isDaemon = true
            start()
        }
        session = newSession
    }

    private fun pump(session: Session, input: InputStream) {
        val buffer = ByteArray(BUFFER_BYTES)
        val frameSize = session.line.format.frameSize
        var filled = 0
        try {
            input.use {
                while (!session.stopped) {
                    val read = it.read(buffer, filled, buffer.size - filled)
                    if (read < 0) break
                    filled += read
                    // The line only accepts whole frames; carry a partial frame over
                    val writable = filled - filled % frameSize
                    var offset = 0
                    while (offset < writable && !session.stopped) {
                        offset += session.line.write(buffer, offset, writable - offset)
                    }
                    val rest = filled - writable
                    if (rest > 0) System.arraycopy(buffer, writable, buffer, 0, rest)
                    filled = rest
                }
            }
            if (!session.stopped) {
                session.line.drain()
                if (!session.stopped) session.onCompletion()
            }
        } catch (t: Throwable) {
            if (!session.stopped) session.onError(t)
        }
    }

    override fun pause() {
        session?.let {
            it.paused = true
            it.line.stop()
        }
    }

    override fun resume() {
        session?.let {
            it.paused = false
            it.line.start()
        }
    }

    override fun seekTo(positionMs: Long) {
        val file = currentFile ?: return
        val onCompletion = onCompletionForFile ?: return
        val onError = onErrorForFile ?: return
        val wasPaused = session?.paused == true
        stopSession()
        startAt(file, positionMs, onCompletion, onError, paused = wasPaused)
    }

    override fun stop() {
        stopSession()
        currentFile = null
        currentDurationMs = null
        onCompletionForFile = null
        onErrorForFile = null
    }

    private fun stopSession() {
        val current = session ?: return
        session = null
        current.stopped = true
        runCatching {
            current.line.stop()
            current.line.flush()
        }
        current.process.destroy()
        runCatching { current.line.close() }
        if (!current.process.waitFor(1, TimeUnit.SECONDS)) {
            current.process.destroyForcibly()
        }
    }

    override val positionMs: Long
        get() {
            val current = session ?: return 0L
            return current.startMs + current.line.microsecondPosition / 1000
        }

    override val durationMs: Long?
        get() = currentDurationMs

    private fun probeDurationMs(file: File): Long? {
        val probe = ffprobe ?: return null
        return try {
            val process = ProcessBuilder(
                probe.absolutePath,
                "-v", "error",
                *SAFE_INPUT_OPTIONS,
                "-show_entries", "format=duration",
                "-of", "default=noprint_wrappers=1:nokey=1",
                file.absolutePath,
            ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            // Read on a helper thread so a stuck ffprobe cannot block the audio thread
            var output = ""
            val reader = Thread({
                output = runCatching { process.inputStream.bufferedReader().use { it.readText() }.trim() }
                    .getOrDefault("")
            }, "nowme-ffprobe").apply { isDaemon = true; start() }
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return null
            }
            reader.join(1000)
            output.toDoubleOrNull()?.let { (it * 1000).toLong() }?.takeIf { it > 0 }
        } catch (t: Throwable) {
            log.w("ffprobe failed: ${t::class.simpleName}")
            null
        }
    }

    companion object {
        private const val SAMPLE_RATE = 48_000
        private const val CHANNELS = 2
        private const val BUFFER_BYTES = 16 * 1024
    }
}

/**
 * Attachments come from other people: read only the local file (no network or other protocols a
 * playlist or concat file could point to) and only plain audio containers.
 */
private val SAFE_INPUT_OPTIONS = arrayOf(
    "-protocol_whitelist", "file",
    "-format_whitelist", "ogg,matroska,webm,mp3,mov,mp4,m4a,3gp,3g2,mj2,wav,flac,aac,amr",
)
