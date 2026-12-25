package chat.schildi.revenge.compose.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import chat.schildi.revenge.actions.FocusRole
import chat.schildi.revenge.actions.LocalKeyboardActionHandler
import chat.schildi.revenge.compose.components.PlatformBackHandler
import chat.schildi.revenge.compose.components.TopNavigationIcon
import chat.schildi.revenge.compose.focus.keyFocusable
import chat.schildi.theme.scExposures
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.Res
import shire.res.generated.resources.action_clear_search
import shire.res.generated.resources.hint_search
import kotlin.uuid.Uuid

@Composable
fun SearchBar(
    searchProvider: SearchProvider?,
    searchFocusContainer: Uuid?,
    modifier: Modifier = Modifier,
    showClearButton: Boolean = false,
    alwaysVisible: Boolean = false,
) {
    val handler = LocalKeyboardActionHandler.current
    val isFocused = remember { mutableStateOf(false) }
    val searchValue = handler.globalSearchQuery.collectAsState("").value
    // NowMe: an always visible field must not grab focus while no search is active
    val searchActiveFlow = remember(handler, searchProvider) { handler.needsKeyboardSearchBar(searchProvider) }
    val isActive = !alwaysVisible || searchActiveFlow.collectAsState().value
    val focusManager = LocalFocusManager.current
    PlatformBackHandler(enabled = (isActive && searchValue.isNotEmpty()) || isFocused.value) {
        handler.clearSearch()
        focusManager.clearFocus()
    }
    TextField(
        value = if (isActive) searchValue else "",
        onValueChange = {
            handler.onSearchType(it, searchProvider, searchFocusContainer)
        },
        label = {
            Text(
                stringResource(Res.string.hint_search),
                color = if (showClearButton) Color.Unspecified else MaterialTheme.scExposures.searchHint,
            )
        },
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .onFocusChanged {
                val gained = it.isFocused && !isFocused.value
                isFocused.value = it.isFocused
                if (gained && !isActive) {
                    // Entering the field starts the search, so recent searches can show up
                    handler.onSearchType("", searchProvider, searchFocusContainer)
                }
            }
            .keyFocusable(role = if (isActive) FocusRole.SEARCH_BAR else FocusRole.SEARCH_BAR_IDLE),
        singleLine = true,
        keyboardActions = KeyboardActions {
            handler.onSearchEnter(searchProvider, searchFocusContainer)
        },
        colors = TextFieldDefaults.colors().copy(
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
        ),
        trailingIcon = if (showClearButton && isActive) {{
            TopNavigationIcon(
                Icons.Default.Clear,
                stringResource(Res.string.action_clear_search)
            ) {
                handler.clearSearch()
            }
        }} else null,
    )
}
