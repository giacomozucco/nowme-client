package chat.schildi.revenge.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReactionEmojisTest {
    @Test
    fun emptyHistoryUsesDefaults() {
        assertEquals(listOf("👍", "❤️", "😂", "😮", "😢", "🙏"), ReactionEmojis(emptyList()).strip)
    }

    @Test
    fun tiedCountsKeepRecencyAndSkipRepeatedDefaults() {
        val reactions = ReactionEmojis(listOf(
            "🚀" to 2uL,
            "👍" to 2uL,
            "🎉" to 5uL,
        ))
        assertEquals(listOf("🎉", "🚀", "👍", "❤️", "😂", "😮"), reactions.strip)
    }

    @Test
    fun duplicateKeysShareCountsAndKeepMostRecentSpelling() {
        val reactions = ReactionEmojis(listOf(
            "❤" to 1uL,
            "🚀" to 3uL,
            "❤️" to 2uL,
            "❤" to 1uL,
        ))
        assertEquals(listOf("❤", "🚀", "👍", "😂", "😮", "😢"), reactions.strip)
    }

    @Test
    fun searchIncludesHundredPoints() {
        assertTrue("💯" in ReactionEmojis(emptyList()).search("100"))
    }

    @Test
    fun searchRanksUsageBeforePositionAcrossAliasesAndDescriptions() {
        val reactions = ReactionEmojis(listOf("😺" to 2uL))
        val catalog = listOf(
            ComposerEmojiSuggestion("🐈", listOf("house_cat"), null),
            ComposerEmojiSuggestion("🐱", emptyList(), "Cat face"),
            ComposerEmojiSuggestion("😺", listOf("happy_cat"), null),
        )
        assertEquals(listOf("😺", "🐱", "🐈"), reactions.search("CAT", catalog))
        assertTrue(reactions.search("missing", catalog).isEmpty())
    }
}
