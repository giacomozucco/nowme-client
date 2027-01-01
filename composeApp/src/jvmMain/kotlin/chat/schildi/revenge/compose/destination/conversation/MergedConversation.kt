package chat.schildi.revenge.compose.destination.conversation

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import chat.schildi.revenge.compose.components.AvatarImage
import chat.schildi.revenge.model.conversation.ConversationViewModel
import chat.schildi.revenge.notification.distinctNetworkLabels
import io.element.android.libraries.matrix.api.media.MediaSource
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.Res
import shire.res.generated.resources.merged_draft
import shire.res.generated.resources.merged_send

@Composable
private fun ConversationViewModel.networkName(): String {
    val protocol = roomInfo.collectAsState().value?.bridgeState?.firstOrNull()?.protocol
    return protocol?.displayName ?: protocol?.id ?: roomId.value
}

@Composable
internal fun NetworkIcon(room: ConversationViewModel) {
    val url = room.roomInfo.collectAsState().value?.bridgeState
        ?.firstOrNull { it.protocol?.avatarUrl != null }?.protocol?.avatarUrl
    val name = room.networkName()
    AvatarImage(url?.let(::MediaSource), 20.dp, name, Modifier.padding(2.dp), contentDescription = name)
}

@Composable
internal fun Networks(
    rooms: List<ConversationViewModel>,
    selected: ConversationViewModel,
    saved: ConversationViewModel?,
    dismiss: () -> Unit,
) {
    val labels = distinctNetworkLabels(rooms.map { it.networkName() }, rooms.map { it.roomInfo.collectAsState().value?.name })
    Row(Modifier.fillMaxWidth()) {
        NetworkIcon(selected)
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
            rooms.sortedByDescending { it === selected }.forEach { room ->
                key(room) {
                    val label = labels[rooms.indexOf(room)]
                    FilterChip(
                        selected = room === selected,
                        onClick = { room.selectNetwork?.invoke() },
                        label = { Text(if (room === selected) stringResource(Res.string.merged_send, label) else label) },
                        leadingIcon = { if (room !== selected) NetworkIcon(room) },
                        modifier = Modifier.padding(horizontal = 3.dp),
                    )
                }
            }
        }
    }
    if (saved != null) {
        Text(stringResource(Res.string.merged_draft, labels.getOrNull(rooms.indexOf(saved)) ?: saved.networkName()))
        LaunchedEffect(saved) {
            kotlinx.coroutines.delay(3000)
            dismiss()
        }
    }
}
