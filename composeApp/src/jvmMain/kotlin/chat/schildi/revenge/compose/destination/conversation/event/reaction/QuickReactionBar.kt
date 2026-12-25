/*
 * NowMe: one-click reactions (frequent emoji plus "+"), on hover (desktop) and at the top of the
 * long-press menu (phone).
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package chat.schildi.revenge.compose.destination.conversation.event.reaction

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.schildi.revenge.compose.components.WithTooltip
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.Res
import shire.res.generated.resources.action_react

/** Emoji offered before the account has any recent reactions, and to fill up a short list. */
val DEFAULT_QUICK_REACTIONS = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

const val QUICK_REACTION_COUNT = 6

/** The [QUICK_REACTION_COUNT] emoji to offer: most used first, then the defaults. */
fun quickReactionEmojis(recent: List<String>): List<String> =
    (recent + DEFAULT_QUICK_REACTIONS).distinct().take(QUICK_REACTION_COUNT)

@Composable
fun QuickReactionBar(
    emojis: List<String>,
    ownReactions: Set<String>,
    onReact: (String) -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    elevated: Boolean = true,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = if (elevated) 3.dp else 0.dp,
        shadowElevation = if (elevated) 3.dp else 0.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            emojis.forEach { emoji ->
                val isOwn = emoji in ownReactions
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .then(
                            if (isOwn) Modifier.background(MaterialTheme.colorScheme.secondaryContainer, CircleShape)
                            else Modifier
                        )
                        .clickable { onReact(emoji) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(emoji, fontSize = 20.sp)
                }
            }
            val moreDescription = stringResource(Res.string.action_react)
            WithTooltip(moreDescription) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onMore),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.Add,
                        moreDescription,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
