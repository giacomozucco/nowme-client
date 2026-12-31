package chat.schildi.revenge

import android.content.Intent
import android.widget.Toast
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.messaging.model.CarMessage
import androidx.car.app.messaging.model.ConversationCallback
import androidx.car.app.messaging.model.ConversationItem
import androidx.car.app.model.Action
import androidx.car.app.model.CarText
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.core.app.Person
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import chat.schildi.lib.preferences.ScPrefs
import chat.schildi.revenge.compose.R
import chat.schildi.revenge.glue.AndroidSyncOrchestrationAppStateProvider
import chat.schildi.revenge.model.RevengeRoomListDataSource
import chat.schildi.revenge.model.ScopedRoomSummary
import chat.schildi.revenge.notification.AndroidNotifier
import chat.schildi.revenge.preferences.RevengePrefs
import co.touchlab.kermit.Logger
import io.element.android.libraries.matrix.api.roomlist.LatestEventValue
import io.element.android.libraries.matrix.api.timeline.ReceiptType
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import shire.res.generated.resources.Res
import shire.res.generated.resources.hint_send_error
import shire.res.generated.resources.hint_sync_state_error
import shire.res.generated.resources.notification_hidden_message

/** NowMe: recent chats on the car screen. New messages are still announced through notifications. */
class CarInboxService : CarAppService() {
    // Only the car hosts known to the library may read the chats.
    override fun createHostValidator(): HostValidator = HostValidator.Builder(this)
        .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
        .build()

    override fun onCreateSession(): Session = object : Session() {
        init {
            // The phone app is usually closed while driving: keep syncing as long as the car shows the chats.
            lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) = AndroidSyncOrchestrationAppStateProvider.setCarActive(true)
                override fun onStop(owner: LifecycleOwner) = AndroidSyncOrchestrationAppStateProvider.setCarActive(false)
            })
        }

        override fun onCreateScreen(intent: Intent): Screen = CarInboxScreen(carContext)
    }
}

private class CarInboxScreen(context: CarContext) : Screen(context) {
    private class Chat(
        val room: ScopedRoomSummary,
        val name: String,
        val sender: String,
        val text: String,
        val time: Long,
        val unread: Boolean,
        val group: Boolean,
    ) {
        // Everything visible, so that unrelated room updates do not redraw the screen.
        val shown = listOf(room.sessionId.value, room.summary.roomId.value, name, sender, text, time, unread)
    }

    private val log = Logger.withTag("CarInbox")
    private var chats: List<Chat>? = null

    init {
        lifecycleScope.launch {
            val hiddenAccounts = UiState.appStateStore.config
                .map { config -> config?.let { it.lastInboxState?.hiddenAccounts.orEmpty() } }
                .distinctUntilChanged()
            combine(
                RevengeRoomListDataSource.allRooms.conflate(),
                hiddenAccounts,
                RevengePrefs.settingFlow(ScPrefs.HIDE_NOTIFICATION_TEXT),
            ) { rooms, hidden, hideText -> Triple(rooms, hidden, hideText) }.collectLatest { (rooms, hidden, hideText) ->
                if (hidden == null || (chats == null && rooms.isEmpty())) return@collectLatest
                val updated = withContext(Dispatchers.Default) {
                    rooms.asSequence().filter {
                        it.sessionId.value !in hidden && !it.summary.info.isSpace && !it.summary.info.isLowPriority
                    }.take(MAX_CHATS).toList().map { chat(it, hideText) }
                }
                if (updated.map { it.shown } != chats?.map { it.shown }) {
                    chats = updated
                    invalidate()
                }
            }
        }
    }

    private suspend fun chat(room: ScopedRoomSummary, hideText: Boolean): Chat {
        val info = room.summary.info
        val name = (info.privateRoomName ?: info.name ?: room.summary.roomId.value).take(120).ifBlank { "?" }
        val latest = room.summary.latestEvent
        val profile = when (latest) {
            is LatestEventValue.Remote -> latest.senderProfile
            is LatestEventValue.Local -> latest.senderProfile
            else -> null
        }
        val direct = info.isDm || (info.isDirect && info.activeMembersCount <= 2)
        return Chat(
            room = room,
            name = name,
            sender = (profile as? ProfileDetails.Ready)?.displayName?.takeIf { it.isNotBlank() } ?: name,
            text = if (hideText) getString(Res.string.notification_hidden_message)
            else InboxWidget.messageText(carContext, latest).take(500).ifBlank { "…" },
            time = room.activityTime ?: 0L,
            unread = info.isMarkedUnread || maxOf(info.unreadCount, info.numUnreadMessages, info.notificationCount) > 0,
            group = !direct,
        )
    }

    override fun onGetTemplate(): Template {
        val header = Header.Builder()
            .setStartHeaderAction(Action.APP_ICON)
            .setTitle(carContext.getString(R.string.widget_inbox))
            .build()
        val current = chats ?: return ListTemplate.Builder().setHeader(header).setLoading(true).build()
        val limit = carContext.getCarService(ConstraintManager::class.java)
            .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        val list = ItemList.Builder().setNoItemsMessage(carContext.getString(R.string.widget_empty))
        current.take(limit).forEach { list.addItem(item(it)) }
        return ListTemplate.Builder().setHeader(header).setSingleList(list.build()).build()
    }

    private fun item(chat: Chat): ConversationItem {
        val session = chat.room.sessionId
        val roomId = chat.room.summary.roomId
        val message = CarMessage.Builder()
            .setSender(Person.Builder().setName(chat.sender).setKey(chat.sender).build())
            .setBody(CarText.create(chat.text))
            .setReceivedTimeEpochMillis(chat.time)
            .setRead(!chat.unread)
            .build()
        return ConversationItem.Builder()
            // Same identity as the notification of this chat.
            .setId(AndroidNotifier.conversationShortcutId(session, roomId))
            .setTitle(CarText.create(chat.name))
            .setSelf(Person.Builder().setName(session.value).setKey(session.value).build())
            .setGroupConversation(chat.group)
            .setMessages(listOf(message))
            .setConversationCallback(object : ConversationCallback {
                override fun onMarkAsRead() = run("mark as read") {
                    val client = RevengeAppGraph.sessionCache.getOrRestore(session).getOrThrow()
                    checkNotNull(client.getRoom(roomId)).use { it.markAsRead(ReceiptType.READ_PRIVATE).getOrThrow() }
                    AndroidNotifier.dismiss(session.value, roomId.value)
                }

                override fun onTextReply(replyText: String) {
                    val text = replyText.trim().ifEmpty { return }
                    run("reply") {
                        val client = RevengeAppGraph.sessionCache.getOrRestore(session).getOrThrow()
                        checkNotNull(client.getJoinedRoom(roomId)).use {
                            it.liveTimeline.sendMessage(text, null, emptyList(), asPlainText = true).getOrThrow()
                        }
                    }
                }
            })
            .build()
    }

    private fun run(what: String, block: suspend () -> Unit) {
        // Not tied to the screen: a dictated reply must be sent even if the driver switches app.
        scope.launch {
            runCatching { block() }.onFailure {
                log.e("Failed to $what from the car", it)
                val error = getString(if (what == "reply") Res.string.hint_send_error else Res.string.hint_sync_state_error)
                withContext(Dispatchers.Main) {
                    runCatching { CarToast.makeText(carContext, error, CarToast.LENGTH_LONG).show() }
                        .onFailure { Toast.makeText(RevengeApplication.instance, error, Toast.LENGTH_LONG).show() }
                }
            }
        }
    }

    private companion object {
        const val MAX_CHATS = 10
        val scope = ScCoroutines.scope(Dispatchers.IO, "CarInbox")
    }
}
