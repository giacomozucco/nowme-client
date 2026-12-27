package chat.schildi.revenge

import java.io.File
import kotlinx.coroutines.*

internal actual suspend fun playRecording(file: File, offset: Long, speed: Float, tick: (Long, Long) -> Unit) {
    withContext(Dispatchers.IO) {
        val format = javax.sound.sampled.AudioFormat(48000f, 16, 2, true, false)
        val line = javax.sound.sampled.AudioSystem.getSourceDataLine(format)
        val process = ProcessBuilder("ffmpeg", "-nostdin", "-loglevel", "error", "-ss", (offset / 1000.0).toString(),
            "-i", file.absolutePath, "-vn", "-af", "atempo=$speed", "-ar", "48000", "-ac", "2", "-f", "s16le", "-")
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            val duration = chat.schildi.revenge.util.MediaInfoUtil.probeAudio(file).durationMs ?: 0L
            line.open(format, 19200)
            line.start()
            val bytes = ByteArray(11520)
            process.inputStream.use { stream ->
                while (true) {
                    ensureActive()
                    val count = stream.readNBytes(bytes, 0, bytes.size)
                    if (count == 0) break
                    line.write(bytes, 0, count)
                    val position = offset + (line.microsecondPosition * speed / 1000).toLong()
                    withContext(Dispatchers.Main) { tick(position, duration) }
                }
            }
            check(process.waitFor() == 0)
            line.drain()
        } finally {
            process.destroyForcibly()
            line.close()
        }
    }
}
