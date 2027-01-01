package chat.schildi.revenge.compose.destination.conversation.event

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import chat.schildi.revenge.Destination
import chat.schildi.revenge.LocalDestinationState
import chat.schildi.revenge.NavigationPreference
import chat.schildi.revenge.UiState
import chat.schildi.revenge.actions.LocalKeyboardActionHandler
import chat.schildi.revenge.compose.components.AvatarImage
import chat.schildi.revenge.compose.components.LocalSessionId
import chat.schildi.revenge.compose.destination.conversation.event.message.LocalMessageRenderContext
import chat.schildi.revenge.compose.destination.conversation.event.message.MessageRenderContext
import chat.schildi.revenge.model.RevengeRoomListDataSource
import chat.schildi.revenge.model.conversation.MessageMetadata
import chat.schildi.revenge.model.conversation.extractUrls
import chat.schildi.revenge.preferences.voiceServer
import chat.schildi.revenge.preferences.withVoiceServer
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.item.event.*
import kotlinx.coroutines.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*

internal val LocalChatLinks = compositionLocalOf<((String) -> Boolean)?> { null }

@Composable
internal fun rememberChatLinks(session: SessionId): ((String) -> Boolean)? {
    val base = voiceServer(session.value)
    if (base.isBlank()) return null
    var selected by remember(session, base) { mutableStateOf<ChatLink?>(null) }
    selected?.let { link ->
        key(session, base, link) { ChatLinkDialog(session, base, link) { selected = null } }
    }
    return remember(session, base) {
        { url: String -> chatLink(url)?.also { selected = it } != null }
    }
}

@Composable
private fun ChatNetwork.label() = stringResource(when (this) {
    ChatNetwork.SIGNAL -> Res.string.link_signal
    ChatNetwork.WHATSAPP -> Res.string.link_whatsapp
    ChatNetwork.TELEGRAM -> Res.string.link_telegram
})

@Composable
internal fun WithChatLinks(type: MessageType, metadata: MessageMetadata?, content: @Composable () -> Unit) {
    val open = LocalChatLinks.current
    if (open == null || LocalMessageRenderContext.current != MessageRenderContext.NORMAL) return content()
    val parsed = metadata?.preFormattedContent
    val links = remember(type, parsed) {
        val urls = parsed?.extractUrls().orEmpty().mapNotNull(::chatLink)
        val text = when (type) {
            is TextLikeMessageType -> type.body
            is MessageTypeWithAttachment -> type.caption
            else -> null
        }
        (urls + chatLinks(text.orEmpty())).distinct().take(3)
    }
    if (links.isEmpty()) return content()
    val session = LocalSessionId.current
    Column {
        content()
        links.forEach { link ->
            val network = link.network.label()
            val icon = remember(session, network) {
                RevengeRoomListDataSource.allRooms.replayCache.lastOrNull().orEmpty().asSequence()
                    .filter { it.sessionId == session }
                    .flatMap { it.summary.info.bridgeState.asSequence() }
                    .mapNotNull { it.protocol }
                    .firstOrNull { it.avatarUrl != null && (it.id.equals(network, true) || it.displayName.equals(network, true)) }
                    ?.avatarUrl
            }
            val badge: (@Composable () -> Unit)? = if (icon == null) null else {
                { AvatarImage(MediaSource(icon), 18.dp, network) }
            }
            AssistChip(
                onClick = { open(link.url) },
                label = { Text(stringResource(if (link.group) Res.string.link_join else Res.string.link_open, network)) },
                leadingIcon = badge,
            )
        }
    }
}

@Serializable
private data class LinkResult(
    val kind: String? = null,
    val name: String? = null,
    val members: Int? = null,
    @SerialName("room_id") val roomId: String? = null,
    val status: String,
    val message: String = "",
)

private val linkJson = Json { ignoreUnknownKeys = true }

@Composable
private fun ChatLinkDialog(session: SessionId, base: String, link: ChatLink, dismiss: () -> Unit) {
    val navigation = LocalDestinationState.current
    val handler = LocalKeyboardActionHandler.current
    val error = stringResource(Res.string.chat_link_error)
    val inbox = stringResource(Res.string.chat_link_inbox)
    var result by remember { mutableStateOf<LinkResult?>(null) }
    var opening by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(opening) {
        try {
            val reply = withVoiceServer(session.value, base) {
                val body = buildJsonObject {
                    put("url", link.url)
                    put("action", if (opening) "open" else "preview")
                }
                linkJson.decodeFromString<LinkResult>(postVoiceJson(session, base, "link", body, 75000).decodeToString())
            }
            result = reply
            when {
                reply.status == "pending" -> notice = reply.message
                reply.status !in listOf("ready", "open") -> failure = reply.message.ifBlank { error }
                !opening -> Unit
                reply.roomId.isNullOrBlank() -> failure = reply.message.ifBlank { error }
                else -> {
                    val room = RoomId(reply.roomId)
                    val client = checkNotNull(UiState.currentClientFor(session))
                    val synced = withTimeoutOrNull(15000) {
                        while (client.getRoomInfo(room).getOrNull() == null) delay(300)
                        true
                    }
                    if (synced == true) {
                        checkNotNull(navigation).navigate(
                            Destination.Conversation(session, room, allowRoomTypeBasedReNavigation = true),
                            NavigationPreference.NEW_WINDOW_SAME_TASK,
                        )
                        dismiss()
                    } else notice = inbox
                }
            }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            failure = error
        } finally {
            busy = false
        }
    }

    val group = result?.kind?.let { it == "group" } ?: link.group
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(if (group) Res.string.link_group else Res.string.link_person, link.network.label())) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                result?.name?.let { Text(it) }
                result?.members?.let { Text(stringResource(Res.string.link_members, it)) }
                if (busy) CircularProgressIndicator(Modifier.size(24.dp))
                (notice ?: failure ?: result?.message?.takeIf { it.isNotBlank() && !opening })?.let { Text(it) }
            }
        },
        confirmButton = {
            Column {
                if (notice != null) {
                    TextButton(onClick = dismiss) { Text(stringResource(Res.string.chat_link_ok)) }
                } else {
                    if (!busy && failure == null) {
                        val label = when {
                            result?.status == "open" && !result?.roomId.isNullOrBlank() -> Res.string.link_go
                            group -> Res.string.link_join_group
                            else -> Res.string.link_open_chat
                        }
                        Button(onClick = { busy = true; opening = true }) { Text(stringResource(label)) }
                    }
                    if (!opening || !busy) {
                        TextButton(onClick = { dismiss(); handler.openLink(link.url) }) {
                            Text(stringResource(Res.string.link_outside))
                        }
                    }
                    TextButton(onClick = dismiss) { Text(stringResource(Res.string.chat_link_cancel)) }
                }
            }
        },
    )
}
