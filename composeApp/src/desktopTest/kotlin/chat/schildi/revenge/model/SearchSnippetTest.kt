package chat.schildi.revenge.model

import kotlin.test.*

class SearchSnippetTest {
    private fun highlighted(body: String, query: String) =
        searchSnippet(body, searchWords(query)).let { snippet -> snippet.matches.map { snippet.text.substring(it) } }

    @Test fun matchesWordStartsWithoutAccents() {
        assertEquals(listOf("Perch", "rist"), highlighted("Perché al ristorante?", "perch rist"))
        assertEquals(listOf("perché"), highlighted("Chissà perché", "PERCHE"))
        assertEquals(listOf("perche\u0301"), highlighted("Chissà perche\u0301 no", "perche"))
        assertEquals(emptyList(), highlighted("Il maristo", "risto"))
    }

    @Test fun longTextIsCutAroundTheMatch() {
        val body = "parola ".repeat(60) + "fattura 42 " + "altro ".repeat(60)
        val snippet = searchSnippet(body, searchWords("fattura"))
        assertTrue(snippet.text.startsWith("…") && snippet.text.endsWith("…"))
        assertTrue(snippet.text.length <= 142)
        assertEquals("fattura", snippet.text.substring(snippet.matches.single()))
    }

    @Test fun emojiAreNotSplit() {
        val snippet = searchSnippet("😀".repeat(200) + " ciao", searchWords("ciao"))
        assertFalse(snippet.text.trim('…').first().isLowSurrogate())
        assertEquals("ciao", snippet.text.substring(snippet.matches.single()))
    }
}
