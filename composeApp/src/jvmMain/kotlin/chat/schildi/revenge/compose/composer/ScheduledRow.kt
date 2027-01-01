package chat.schildi.revenge.compose.composer

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.*
import chat.schildi.revenge.model.DraftType
import chat.schildi.revenge.model.DraftValue
import chat.schildi.revenge.model.conversation.*
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

@Composable
internal fun ScheduledRow(model: ConversationViewModel, draft: DraftValue) {
    val controller = model.schedules
    val items by controller.items.collectAsState()
    val requested by model.scheduleRequested.collectAsState()
    val busy by controller.busy.collectAsState()
    val notice by controller.notice.collectAsState()
    var list by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    val revision by controller.changes.collectAsState()
    LaunchedEffect(controller, revision) {
        while (true) {
            runCatching { controller.refresh() }.onFailure {
                if (it is kotlinx.coroutines.CancellationException && it !is kotlinx.coroutines.TimeoutCancellationException) throw it
                controller.notice.value = Res.string.schedule_sync_failed
            }
            now = System.currentTimeMillis()
            delay(schedulePollDelay(controller.items.value, now))
        }
    }
    if (items.isNotEmpty()) {
        TextButton(onClick = { list = true }) { Text(stringResource(Res.string.schedule_count, items.size)) }
    }
    if (list && items.isNotEmpty()) AlertDialog(
        onDismissRequest = { list = false },
        title = { Text(stringResource(Res.string.schedule_count, items.size)) },
        text = {
            Column(androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())) {
                items.forEach { item ->
                    Text(Instant.ofEpochMilli(item.entry.time).atZone(ZoneId.systemDefault()).format(scheduleFormat))
                    if (item.entry.time <= now) Text(stringResource(Res.string.schedule_due))
                    Text(item.draft?.text ?: stringResource(Res.string.schedule_elsewhere))
                    BoxWithConstraints {
                        val compact = maxWidth < 248.dp * LocalDensity.current.fontScale
                        var expanded by remember(item) { mutableStateOf(false) }
                        val edit: () -> Unit = {
                            expanded = false
                            list = false
                            controller.update(item, sendNow = false, edit = true)
                        }
                        val cancel: () -> Unit = {
                            expanded = false
                            controller.update(item, sendNow = false)
                        }
                        Row {
                            if (!compact && item.draft != null) TextButton(enabled = !busy, onClick = edit) {
                                Text(stringResource(Res.string.schedule_edit))
                            }
                            TextButton(enabled = !busy, onClick = { controller.update(item, sendNow = true) }) {
                                Text(stringResource(Res.string.schedule_now))
                            }
                            if (compact) Box {
                                IconButton(enabled = !busy, onClick = { expanded = true }) {
                                    Icon(Icons.Default.MoreVert, stringResource(Res.string.selection_more))
                                }
                                DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                                    if (item.draft != null) DropdownMenuItem(
                                        text = { Text(stringResource(Res.string.schedule_edit)) },
                                        enabled = !busy, onClick = edit,
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(Res.string.snooze_cancel)) },
                                        enabled = !busy, onClick = cancel,
                                    )
                                }
                            } else TextButton(enabled = !busy, onClick = cancel) {
                                Text(stringResource(Res.string.snooze_cancel))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ list = false }) { Text(stringResource(Res.string.schedule_close)) } }
    )
    if (requested) {
        val original = remember(controller) { draft }
        val close = { model.scheduleRequested.value = false }
        if (original.type !in listOf(DraftType.TEXT, DraftType.NOTICE, DraftType.EMOTE) ||
            !original.canSend() || original.bodyValidationError() != null || model.threadId.value != null
        ) {
            LaunchedEffect(Unit) {
                close()
                controller.notice.value = Res.string.schedule_invalid
            }
        } else ScheduleDialog(close) {
            if (controller.schedule(original, it.toInstant().toEpochMilli())) close()
        }
    }
    notice?.let {
        val close = { controller.notice.value = null }
        AlertDialog(onDismissRequest = close, text = { Text(stringResource(it)) },
            confirmButton = { TextButton(close) { Text(stringResource(Res.string.schedule_close)) } })
    }
}

@Composable
private fun ScheduleDialog(close: () -> Unit, save: (ZonedDateTime) -> Unit) {
    val now = remember { ZonedDateTime.now() }
    val choices = remember { scheduleChoices(now) }
    var custom by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf(choices[2].format(scheduleFormat)) }
    val parsed = scheduleTime(input, ZonedDateTime.now())
    val title = stringResource(Res.string.schedule_message)
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = {
            Column {
                if (custom) {
                    OutlinedTextField(input, { input = it }, singleLine = true,
                        label = { Text(stringResource(Res.string.snooze_format)) }, isError = parsed == null)
                    if (parsed == null) Text(stringResource(Res.string.snooze_future))
                } else {
                    listOf(Res.string.snooze_hour, Res.string.snooze_evening, Res.string.snooze_tomorrow,
                        Res.string.snooze_monday).zip(choices).forEach { (label, time) ->
                        TextButton(enabled = time.isAfter(now), onClick = { save(time) }) { Text(stringResource(label)) }
                    }
                    TextButton(onClick = { custom = true }) { Text(stringResource(Res.string.snooze_custom)) }
                }
            }
        },
        confirmButton = {
            if (custom) TextButton(enabled = parsed != null, onClick = { parsed?.let(save) }) { Text(title) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(Res.string.snooze_cancel)) } }
    )
}
