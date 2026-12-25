package chat.schildi.revenge.compose.search

import androidx.compose.runtime.compositionLocalOf

val LocalSearchProvider = compositionLocalOf<SearchProvider?> { null }

interface SearchProvider {
    fun onSearchType(query: String)
    fun onSearchEnter(query: String)
    fun onSearchCleared()
}

/**
 * NowMe: the search that Ctrl+K targets from anywhere (the inbox search field, which searches
 * chats and messages on every account).
 */
interface GlobalSearchProvider : SearchProvider
