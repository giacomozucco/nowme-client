/*
 * NowMe: in-app audio playback on Android, with the platform MediaPlayer.
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package chat.schildi.revenge.media

import android.media.AudioAttributes
import android.media.MediaPlayer
import java.io.File

internal actual fun createPlatformAudioPlayer(): PlatformAudioPlayer? = AndroidAudioPlayer()

/** Plays Ogg/Opus voice messages and the usual audio formats; no extra dependency needed. */
private class AndroidAudioPlayer : PlatformAudioPlayer {
    private var mediaPlayer: MediaPlayer? = null

    override fun play(file: File, positionMs: Long, onCompletion: () -> Unit, onError: (Throwable) -> Unit) {
        stop()
        val player = MediaPlayer()
        try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            player.setDataSource(file.absolutePath)
            player.setOnCompletionListener { onCompletion() }
            player.setOnErrorListener { _, what, extra ->
                onError(IllegalStateException("MediaPlayer error $what/$extra"))
                true
            }
            player.prepare()
            if (positionMs > 0) player.seekTo(positionMs.toInt())
            player.start()
        } catch (t: Throwable) {
            player.release()
            throw t
        }
        mediaPlayer = player
    }

    override fun pause() {
        mediaPlayer?.takeIf { it.isPlaying }?.pause()
    }

    override fun resume() {
        mediaPlayer?.start()
    }

    override fun seekTo(positionMs: Long) {
        mediaPlayer?.seekTo(positionMs.toInt())
    }

    override fun stop() {
        mediaPlayer?.let {
            runCatching { it.stop() }
            it.release()
        }
        mediaPlayer = null
    }

    override val positionMs: Long
        get() = runCatching { mediaPlayer?.currentPosition?.toLong() }.getOrNull() ?: 0L

    override val durationMs: Long?
        get() = runCatching { mediaPlayer?.duration?.takeIf { it > 0 }?.toLong() }.getOrNull()
}
