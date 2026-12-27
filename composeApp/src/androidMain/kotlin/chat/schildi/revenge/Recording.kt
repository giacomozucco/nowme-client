package chat.schildi.revenge

import java.io.File
import kotlinx.coroutines.*

internal actual suspend fun playRecording(file: File, offset: Long, speed: Float, tick: (Long, Long) -> Unit) {
    val player = android.media.MediaPlayer()
    try {
        val done = CompletableDeferred<Unit>()
        val prepared = CompletableDeferred<Unit>()
        val sought = CompletableDeferred<Unit>()
        player.setOnPreparedListener { prepared.complete(Unit) }
        player.setOnSeekCompleteListener { sought.complete(Unit) }
        player.setOnCompletionListener { done.complete(Unit) }
        player.setOnErrorListener { _, _, _ ->
            prepared.completeExceptionally(IllegalStateException())
            sought.completeExceptionally(IllegalStateException())
            done.completeExceptionally(IllegalStateException())
            true
        }
        withContext(Dispatchers.IO) {
            player.setDataSource(file.absolutePath)
        }
        player.prepareAsync()
        prepared.await()
        if (done.isCompleted) return done.await()
        if (offset > 0) {
            player.seekTo(offset.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            sought.await()
            if (done.isCompleted) return done.await()
        }
        player.start()
        player.playbackParams = player.playbackParams.setSpeed(speed)
        while (!done.isCompleted) {
            val pos = player.currentPosition.toLong()
            val duration = player.duration.toLong()
            if (!done.isCompleted && pos >= 0 && duration > 0) tick(pos, duration)
            delay(60)
        }
        done.await()
    } finally {
        player.release()
    }
}
