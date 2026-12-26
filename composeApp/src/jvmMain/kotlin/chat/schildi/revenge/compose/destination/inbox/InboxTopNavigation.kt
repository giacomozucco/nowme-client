package chat.schildi.revenge.compose.destination.inbox

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import chat.schildi.revenge.model.InboxView
import chat.schildi.revenge.Destination
import chat.schildi.revenge.LocalDestinationState
import chat.schildi.revenge.compose.components.TopNavigation
import chat.schildi.revenge.compose.components.TopNavigationIcon
import chat.schildi.revenge.actions.LocalKeyboardActionHandler
import chat.schildi.revenge.compose.search.LocalSearchProvider
import chat.schildi.revenge.compose.search.SearchBar
import chat.schildi.revenge.model.spaces.PSEUDO_SPACE_ID_NO_FILTER
import chat.schildi.revenge.model.spaces.SpaceListDataSource.*
import io.element.android.libraries.matrix.api.core.SessionId
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.Res
import shire.res.generated.resources.hint_search
import shire.res.generated.resources.inbox_all_networks
import shire.res.generated.resources.inbox_important
import shire.res.generated.resources.inbox_normal
import shire.res.generated.resources.inbox_archived
import shire.res.generated.resources.create_room
import shire.res.generated.resources.hint_settings

@Composable
fun InboxTopNavigation(
    view: InboxView,
    importantCount: Int?,
    onView: (InboxView) -> Unit,
    spaces: List<AbstractSpaceHierarchyItem>,
    selection: List<String>,
    onSelect: (List<String>) -> Unit,
    showCreateRoom: Boolean,
    preferredSessionId: SessionId? = null,
) {
    TopNavigation {
        val destination = LocalDestinationState.current
        val handler = LocalKeyboardActionHandler.current
        val provider = requireNotNull(LocalSearchProvider.current)
        if (handler.needsKeyboardSearchBar(provider).collectAsState().value) {
            SearchBar(provider, null, Modifier.weight(1f), showClearButton = true)
        } else {
            TopNavigationIcon(Icons.Default.Search, stringResource(Res.string.hint_search)) {
                handler.onSearchEnter(provider, null, "")
            }
            if (showCreateRoom) {
                TopNavigationIcon(Icons.Default.Add, stringResource(Res.string.create_room)) {
                    destination?.navigate(Destination.CreateRoom(preferredSessionId))
                }
            }
            val networks = spaces.filterNot { it is PseudoSpaceItem && it !is SessionIdPseudoSpaceItem }
            val labels = mapOf(
                InboxView.Important to (stringResource(Res.string.inbox_important) + (importantCount?.let { " ($it)" } ?: "")),
                InboxView.Normal to stringResource(Res.string.inbox_normal),
                InboxView.Archived to stringResource(Res.string.inbox_archived),
            )
            var expanded by remember { mutableStateOf(false) }
            Box(Modifier.weight(1f)) {
                TextButton(onClick = { expanded = true }) {
                    Text(labels.getValue(view), Modifier.weight(1f, fill = false),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Default.ArrowDropDown, null)
                }
                DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                    labels.forEach { (item, label) ->
                        DropdownMenuItem(text = { Text(label) }, onClick = {
                            expanded = false
                            onView(item)
                        })
                    }
                }
            }
            FilterMenu(networks, selection, stringResource(Res.string.inbox_all_networks), true, Modifier.weight(1f), onSelect)
        }
        TopNavigationIcon(Icons.Default.Settings, stringResource(Res.string.hint_settings)) {
            destination?.navigate(Destination.Settings())
        }
    }
}

@Composable
private fun FilterMenu(
    items: List<AbstractSpaceHierarchyItem>,
    selection: List<String>,
    all: String,
    showAll: Boolean,
    modifier: Modifier,
    onSelect: (List<String>) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var current = items.find { it.selectionId == selection.firstOrNull() }
    for (id in selection.drop(1)) {
        current = current?.spaces?.find { it.selectionId == id } ?: break
    }
    Box(modifier) {
        TextButton(onClick = { expanded = true }) {
            Text(current?.name?.render() ?: all, Modifier.weight(1f, fill = false),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Default.ArrowDropDown, null)
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            if (showAll) {
                DropdownMenuItem(text = { Text(all) }, onClick = {
                    expanded = false
                    onSelect(listOf(PSEUDO_SPACE_ID_NO_FILTER))
                })
            }
            SpaceMenuItems(items, emptyList()) {
                expanded = false
                onSelect(it)
            }
        }
    }
}

@Composable
private fun SpaceMenuItems(
    items: List<AbstractSpaceHierarchyItem>,
    parent: List<String>,
    onSelect: (List<String>) -> Unit,
) {
    items.forEach { item ->
        val path = parent + item.selectionId
        DropdownMenuItem(
            text = { Text("    ".repeat(parent.size) + item.name.render()) },
            onClick = { onSelect(path) },
        )
        SpaceMenuItems(item.spaces, path, onSelect)
    }
}
