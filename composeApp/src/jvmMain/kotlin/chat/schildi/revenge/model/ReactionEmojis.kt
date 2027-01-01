package chat.schildi.revenge.model

import chat.schildi.revenge.compose.util.EmojiUtil.findSingleEmoji
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal val emojiHistoryRevision = MutableStateFlow(0)

internal fun MatrixClient.recordReaction(key: String) {
    if (!useReactionHistory) return
    sessionCoroutineScope.launch(kotlinx.coroutines.Dispatchers.Default) {
        if (key.findSingleEmoji() != null && addRecentEmoji(key).isSuccess) {
            emojiHistoryRevision.update { it + 1 }
        }
    }
}

internal val defaultReactions = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

private fun String.emojiKey() = replace("\uFE0F", "")

internal class ReactionEmojis(history: List<Pair<String, ULong>>) {
    private val counts = mutableMapOf<String, ULong>()
    init {
        for ((emoji, count) in history) {
            val key = emoji.emojiKey()
            counts[key] = (counts[key] ?: 0uL) + count
        }
    }

    private fun usage(value: String) = counts[value.emojiKey()] ?: 0uL

    val frequent = history.map { it.first }.distinctBy { it.emojiKey() }.sortedByDescending { usage(it) }
    val strip = (frequent + defaultReactions).distinctBy { it.emojiKey() }.take(defaultReactions.size)

    fun search(query: String, catalog: List<ComposerEmojiSuggestion> = emojiCatalog): List<String> {
        val term = query.trim()
        if (term.isEmpty()) return catalog.map { it.value }
        return catalog.mapNotNull { emoji ->
            val position = (emoji.aliases + listOfNotNull(emoji.description, "100".takeIf { emoji.value == "💯" }))
                .map { it.indexOf(term, ignoreCase = true) }
                .filter { it >= 0 }.minOrNull()
            position?.let { emoji.value to it }
        }.sortedWith(compareByDescending<Pair<String, Int>> { usage(it.first) }.thenBy { it.second })
            .map { it.first }
    }
}
