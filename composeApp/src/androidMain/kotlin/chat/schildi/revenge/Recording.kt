package chat.schildi.revenge

import java.io.File
import kotlinx.coroutines.*

internal actual suspend fun playRecording(file: File, offset: Long, speed: Float, tick: (Long, Long) -> Unit) {
    val player = android.media.MediaPlayer()
    try {
        val done = CompletableDeferred<Unit>()
        player.setOnCompletionListener { done.complete(Unit) }
        player.setOnErrorListener { _, _, _ ->
            done.completeExceptionally(IllegalStateException())
            true
        }
        withContext(Dispatchers.IO) {
            player.setDataSource(file.absolutePath)
            player.prepare()
        }
        player.seekTo(offset.toInt())
        player.playbackParams = android.media.PlaybackParams().setSpeed(speed)
        player.start()
        while (!done.isCompleted) {
            tick(player.currentPosition.toLong(), player.duration.toLong())
            delay(60)
        }
        done.await()
    } finally {
        player.release()
    }
}
