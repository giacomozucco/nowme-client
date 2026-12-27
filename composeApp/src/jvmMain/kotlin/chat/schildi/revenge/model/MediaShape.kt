package chat.schildi.revenge.model

import io.element.android.libraries.matrix.api.timeline.item.event.*

// Sender perspective. STREAM is reserved for future live sources and calls.
enum class MediaMode { NONE, PREREC, STREAM }

data class MediaShape(
    val audio: MediaMode = MediaMode.NONE,
    val video: MediaMode = MediaMode.NONE,
    val voice: Boolean = false,
) {
    val inlineAudio get() = audio == MediaMode.PREREC && video == MediaMode.NONE
    val transcribable get() = audio != MediaMode.NONE
}

fun MessageType.mediaShape() = when (this) {
    is VoiceMessageType -> MediaShape(MediaMode.PREREC, voice = true)
    is AudioMessageType -> MediaShape(MediaMode.PREREC)
    is VideoMessageType -> MediaShape(MediaMode.PREREC, MediaMode.PREREC)
    else -> MediaShape()
}
