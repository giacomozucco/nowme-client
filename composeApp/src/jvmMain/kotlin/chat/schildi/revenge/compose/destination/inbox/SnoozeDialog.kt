package chat.schildi.revenge.compose.destination.inbox

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import chat.schildi.resources.toStringHolder
import chat.schildi.revenge.GlobalActionsScope
import chat.schildi.revenge.UiState
import chat.schildi.revenge.actions.ActionResult
import chat.schildi.revenge.compose.components.ContextMenuCallbackEntry
import chat.schildi.revenge.actionReason
import chat.schildi.revenge.compose.components.feedback
import chat.schildi.revenge.model.ScopedRoomId
import chat.schildi.revenge.model.snooze
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.time.temporal.TemporalAdjusters

@Composable
fun snoozeEntry(id: ScopedRoomId, active: Boolean): ContextMenuCallbackEntry {
    var open by remember(id) { mutableStateOf(false) }
    fun save(time: ZonedDateTime?) {
        open = false
        GlobalActionsScope.launch {
            val client = UiState.currentClientFor(id.sessionId)
            val result = client?.snooze(id.roomId, time?.toInstant()?.toEpochMilli())
                ?: Result.failure(IllegalStateException("Client unavailable"))
            result.onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                co.touchlab.kermit.Logger.withTag("Snooze").e("Snooze failed", error)
                feedback.emit(false to error.actionReason())
            }
        }
    }
    if (open) SnoozeDialog({ open = false }, ::save)
    return ContextMenuCallbackEntry(
        (if (active) Res.string.snooze_clear else Res.string.snooze_room).toStringHolder(),
        action = {
            if (active) save(null) else open = true
            ActionResult.Success()
        }
    )
}

@Composable
private fun SnoozeDialog(close: () -> Unit, save: (ZonedDateTime) -> Unit) {
    val now = remember { ZonedDateTime.now() }
    val morning = now.withHour(9).withMinute(30).withSecond(0).withNano(0)
    val format = remember { DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(ResolverStyle.STRICT) }
    var custom by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf(morning.plusDays(1).format(format)) }
    val parsed = runCatching {
        LocalDateTime.parse(input, format).atZone(now.zone)
            .also { it.toInstant().toEpochMilli() } // NowMe: reject dates that overflow the stored timestamp
    }.getOrNull()?.takeIf { it.isAfter(ZonedDateTime.now()) && it.format(format) == input }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(Res.string.snooze_room)) },
        text = {
            Column {
                if (custom) {
                    OutlinedTextField(input, { input = it }, singleLine = true,
                        label = { Text(stringResource(Res.string.snooze_format)) },
                        isError = parsed == null)
                    if (parsed == null) Text(stringResource(Res.string.snooze_future))
                } else {
                    val evening = morning.withHour(18).withMinute(0)
                    listOf(
                        Res.string.snooze_hour to now.plusHours(1),
                        Res.string.snooze_evening to evening,
                        Res.string.snooze_tomorrow to morning.plusDays(1),
                        Res.string.snooze_monday to morning.with(TemporalAdjusters.next(DayOfWeek.MONDAY)),
                    ).forEach { (label, time) ->
                        TextButton(enabled = time.isAfter(now), onClick = {
                            if (time.isAfter(ZonedDateTime.now())) save(time) else close()
                        }) { Text(stringResource(label)) }
                    }
                    TextButton(onClick = { custom = true }) { Text(stringResource(Res.string.snooze_custom)) }
                }
            }
        },
        confirmButton = {
            if (custom) TextButton(enabled = parsed != null, onClick = {
                parsed?.takeIf { it.isAfter(ZonedDateTime.now()) }?.let(save)
            }) { Text(stringResource(Res.string.snooze_room)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(Res.string.snooze_cancel)) } }
    )
}
