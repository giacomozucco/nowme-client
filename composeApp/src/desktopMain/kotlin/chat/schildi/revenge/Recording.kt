package chat.schildi.revenge

import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

// A sibling on IO can close the device even while the feeder is blocked in native code.
internal suspend fun <T> withAudioCleanup(cleanup: () -> Unit, block: suspend () -> T): T = coroutineScope {
    val watcher = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            cleanup()
        }
    }
    try {
        ensureActive()
        block()
    } finally {
        watcher.cancel()
    }
}

internal fun Process.stopAudioProcess() {
    // Kill before closing pipes: a blocked writer can hold the stream lock.
    if (isAlive) toHandle().destroyForcibly()
    waitFor()
    runCatching { outputStream.close() }
    runCatching { inputStream.close() }
    runCatching { errorStream.close() }
}

private suspend fun duration(file: File): Long {
    val probe = try {
        ProcessBuilder("ffprobe", "-v", "error", "-show_entries", "format=duration",
            "-of", "default=noprint_wrappers=1:nokey=1", file.absolutePath)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
    } catch (_: java.io.IOException) {
        return 0L
    }
    return withAudioCleanup(probe::stopAudioProcess) {
        probe.inputStream.bufferedReader().use { it.readLine() }?.toDoubleOrNull()?.times(1000)?.toLong() ?: 0L
    }
}

internal actual suspend fun playRecording(file: File, offset: Long, speed: Float, tick: (Long, Long) -> Unit) {
    withContext(Dispatchers.IO) {
        val duration = duration(file)
        val positions = Channel<Long>(Channel.CONFLATED)
        launch(Dispatchers.Main) {
            for (position in positions) tick(position, duration)
        }
        try {
            val format = javax.sound.sampled.AudioFormat(48000f, 16, 2, true, false)
            val line = javax.sound.sampled.AudioSystem.getSourceDataLine(format)
            try {
                line.open(format, 48000)
                line.start()
                val process = ProcessBuilder("ffmpeg", "-nostdin", "-loglevel", "error", "-ss", (offset / 1000.0).toString(),
                    "-i", file.absolutePath, "-vn", "-af", "atempo=$speed", "-ar", "48000", "-ac", "2", "-f", "s16le", "-")
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start()
                withAudioCleanup({
                    runCatching { line.stop() }
                    runCatching { line.flush() }
                    runCatching { line.close() }
                    process.stopAudioProcess()
                }) {
                    val bytes = ByteArray(11520)
                    process.inputStream.use { stream ->
                        while (true) {
                            ensureActive()
                            val count = stream.readNBytes(bytes, 0, bytes.size)
                            if (count == 0) break
                            ensureActive()
                            line.write(bytes, 0, count)
                            positions.trySend(offset + (line.microsecondPosition * speed / 1000).toLong())
                        }
                    }
                    check(process.waitFor() == 0)
                    line.drain()
                }
            } finally {
                line.close()
            }
        } finally {
            positions.close()
        }
    }
}
