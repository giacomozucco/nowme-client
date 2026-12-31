package chat.schildi.revenge

import android.content.*
import android.media.*
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import java.io.File
import kotlinx.coroutines.*

internal actual suspend fun playRecording(file: File, offset: Long, speed: Float, tick: (Long, Long) -> Unit) {
    // NowMe: Android Auto and car audio only route players that declare media usage and hold audio focus.
    val context = RevengeApplication.instance
    val manager = context.getSystemService(AudioManager::class.java)
    val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener({ if (it < 0) Playback.pause() }, Handler(Looper.getMainLooper()))
        .build()
    // Unplugging the car or the headphones pauses instead of falling back to the phone speaker.
    val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = Playback.pause()
    }
    val player = MediaPlayer()
    var registered = false
    try {
        player.setAudioAttributes(attributes)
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
        // Refused only while something exclusive, such as a call, is using the audio.
        check(manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        ContextCompat.registerReceiver(
            context, unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        registered = true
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
        if (registered) context.unregisterReceiver(unplugged)
        manager.abandonAudioFocusRequest(focus)
    }
}
