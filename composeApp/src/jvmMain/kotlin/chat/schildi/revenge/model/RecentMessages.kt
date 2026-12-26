package chat.schildi.revenge.model

import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.*
import kotlinx.serialization.json.*

internal object RecentMessages {
    private val snapshots = linkedMapOf<ScopedRoomId, JsonArray>()

    @Synchronized
    fun get(key: ScopedRoomId) = snapshots[key] ?: JsonArray(emptyList())

    fun capture(key: ScopedRoomId, items: List<MatrixTimelineItem>) {
        val recent = items.asReversed().asSequence()
            .mapNotNull { (it as? MatrixTimelineItem.Event)?.event }
            .filter { it.isRemote && it.content is MessageContent }
            .take(15).sortedBy { it.timestamp }
            .map { event ->
                val message = event.content as MessageContent
                val text = when (message.type) {
                    is ImageMessageType -> "[immagine]"
                    is VideoMessageType -> "[video]"
                    is AudioMessageType, is VoiceMessageType -> "[audio]"
                    is StickerMessageType -> "[adesivo]"
                    is FileMessageType, is GalleryMessageType -> "[allegato]"
                    is LocationMessageType -> "[posizione]"
                    else -> message.body.take(1000).dropLastWhile { it.isHighSurrogate() }
                }
                buildJsonObject {
                    put("mittente", event.sender.value)
                    put("nome", event.senderProfile.getDisplayName() ?: event.sender.value)
                    put("ts", event.timestamp)
                    put("testo", text)
                }
            }.toList()
        synchronized(this) {
            snapshots.remove(key)
            snapshots[key] = JsonArray(recent)
            if (snapshots.size > 32) snapshots.remove(snapshots.keys.first())
        }
    }
}

internal fun triagePreview(value: String) = value
    .replace(Regex("[\\r\\n\u0085\u2028\u2029\u0060]+"), " ")
    .take(120)
