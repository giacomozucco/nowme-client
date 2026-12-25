/*
 * NowMe: small marker of the network a chat lives on (Matrix or a bridged network).
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package chat.schildi.revenge.compose.destination.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.schildi.revenge.Dimens
import chat.schildi.revenge.compose.components.AvatarImage
import chat.schildi.revenge.compose.components.WithTooltip
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.room.BridgeState

/** A network as shown on chat rows: short label, colour and a readable name. */
data class ChatNetwork(
    val id: String,
    val label: String,
    val color: Color,
    val displayName: String,
    /** Bridge-provided icon, used only for networks NowMe has no local marker for. */
    val avatarUrl: String? = null,
)

object ChatNetworks {
    val MATRIX = ChatNetwork("matrix", "m", Color(0xFF0DBD8B), "Matrix")

    private val KNOWN = listOf(
        ChatNetwork("telegram", "T", Color(0xFF2AABEE), "Telegram"),
        ChatNetwork("whatsapp", "W", Color(0xFF25D366), "WhatsApp"),
        ChatNetwork("signal", "S", Color(0xFF3A76F0), "Signal"),
        ChatNetwork("twitter", "X", Color(0xFF000000), "X"),
        ChatNetwork("instagram", "I", Color(0xFFE1306C), "Instagram"),
        ChatNetwork("facebook", "f", Color(0xFF0866FF), "Messenger"),
        ChatNetwork("messenger", "f", Color(0xFF0866FF), "Messenger"),
        ChatNetwork("linkedin", "in", Color(0xFF0A66C2), "LinkedIn"),
        ChatNetwork("gmail", "@", Color(0xFFEA4335), "Email"),
        ChatNetwork("email", "@", Color(0xFFEA4335), "Email"),
        ChatNetwork("imap", "@", Color(0xFFEA4335), "Email"),
        ChatNetwork("discord", "D", Color(0xFF5865F2), "Discord"),
        ChatNetwork("slack", "S", Color(0xFF4A154B), "Slack"),
        ChatNetwork("googlechat", "G", Color(0xFF00AC47), "Google Chat"),
        ChatNetwork("gmessages", "G", Color(0xFF1A73E8), "Google Messages"),
        ChatNetwork("imessage", "i", Color(0xFF34C759), "iMessage"),
        ChatNetwork("irc", "#", Color(0xFF6B7280), "IRC"),
    )

    /**
     * The network of a room from its bridge state (`m.bridge` / `uk.half-shot.bridge`), Matrix
     * when it has none. Matching is on the protocol id, then its display name.
     */
    fun of(bridgeState: List<BridgeState>): ChatNetwork {
        val protocol = bridgeState.firstOrNull { it.protocol != null }?.protocol ?: return MATRIX
        val candidates = listOfNotNull(protocol.id, protocol.displayName).map { it.lowercase().replace(" ", "") }
        KNOWN.firstOrNull { network -> candidates.any { it.contains(network.id) } }?.let { return it }
        val name = protocol.displayName ?: protocol.id ?: "?"
        return ChatNetwork(
            id = protocol.id ?: name.lowercase(),
            label = name.take(1).uppercase(),
            color = Color(0xFF6B7280),
            displayName = name,
            avatarUrl = protocol.avatarUrl,
        )
    }
}

@Composable
fun NetworkBadge(
    bridgeState: List<BridgeState>,
    modifier: Modifier = Modifier,
    size: Dp = Dimens.Inbox.accountAvatar,
) {
    val network = ChatNetworks.of(bridgeState)
    WithTooltip(network.displayName, modifier, hoverOnly = true) {
        val badgeModifier = Modifier
            .size(size)
            .border(1.dp, MaterialTheme.colorScheme.surface, CircleShape)
            .semantics { contentDescription = network.displayName }
        if (network.avatarUrl != null) {
            AvatarImage(
                source = MediaSource(network.avatarUrl),
                size = size,
                shape = CircleShape,
                displayName = network.displayName,
                modifier = badgeModifier,
            )
        } else {
            Box(
                badgeModifier.background(network.color, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    network.label,
                    color = Color.White,
                    fontSize = if (network.label.length > 1) 7.sp else 9.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}
