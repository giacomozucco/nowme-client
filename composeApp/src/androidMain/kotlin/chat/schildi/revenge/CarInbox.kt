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
import chat.schildi.revenge.model.MergedChats
import chat.schildi.revenge.model.PersonChats
import chat.schildi.revenge.model.RevengeRoomListDataSource
import chat.schildi.revenge.model.ScopedRoomSummary
import chat.schildi.revenge.model.archived
import chat.schildi.revenge.model.groupByPerson
import chat.schildi.revenge.notification.AndroidNotifier
import chat.schildi.revenge.preferences.RevengePrefs
import co.touchlab.kermit.Logger
import io.element.android.libraries.matrix.api.core.RoomId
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
        val allRoomIds: List<RoomId>,
        val name: String,
        val sender: String,
        val text: String,
        val time: Long,
        val unread: Boolean,
        val group: Boolean,
    ) {
        // Everything visible, so that unrelated room updates do not redraw the screen.
        val shown = listOf(room.sessionId.value, room.summary.roomId.value, allRoomIds.map { it.value }, name, sender, text, time, unread)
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
                MergedChats.state,
                hiddenAccounts,
                RevengePrefs.settingFlow(ScPrefs.HIDE_NOTIFICATION_TEXT),
            ) { rooms, people, hidden, hideText ->
                if (hidden == null || (chats == null && rooms.isEmpty())) null
                else Triple(rooms to people, hidden, hideText)
            }.collectLatest { state ->
                val (roomsAndPeople, hidden, hideText) = state ?: return@collectLatest
                val (rooms, people) = roomsAndPeople
                val updated = withContext(Dispatchers.Default) {
                    rooms.filter {
                        it.sessionId.value !in hidden && !it.summary.info.isSpace
                    }.groupByPerson(people).filterNot { it.archived }.take(MAX_CHATS).map { chat(it, hideText) }
                }
                if (updated.map { it.shown } != chats?.map { it.shown }) {
                    chats = updated
                    invalidate()
                }
            }
        }
    }

    private suspend fun chat(person: PersonChats, hideText: Boolean): Chat {
        val primary = person.primary
        val latest = person.latest

        val latestInfo = latest.summary.info
        val name = person.displayName.take(120).ifBlank { "?" }
        val latestEvent = latest.summary.latestEvent
        val profile = when (latestEvent) {
            is LatestEventValue.Remote -> latestEvent.senderProfile
            is LatestEventValue.Local -> latestEvent.senderProfile
            else -> null
        }
        val direct = person.isMerged || latestInfo.isDm || (latestInfo.isDirect && latestInfo.activeMembersCount <= 2)
        val unread = person.chats.any { chat ->
            val info = chat.summary.info
            info.isMarkedUnread || maxOf(info.unreadCount, info.numUnreadMessages, info.notificationCount) > 0
        }
        return Chat(
            room = latest,
            allRoomIds = person.chats.map { it.summary.roomId },
            name = name,
            sender = (profile as? ProfileDetails.Ready)?.displayName?.takeIf { it.isNotBlank() } ?: name,
            text = if (hideText) getString(Res.string.notification_hidden_message)
            else InboxWidget.messageText(carContext, latestEvent).take(500).ifBlank { "…" },
            time = latest.activityTime ?: 0L,
            unread = unread,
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
                    var firstError: Throwable? = null
                    chat.allRoomIds.forEach { id ->
                        runCatching {
                            checkNotNull(client.getRoom(id)).use { it.markAsRead(ReceiptType.READ_PRIVATE).getOrThrow() }
                            AndroidNotifier.dismiss(session.value, id.value)
                        }.onFailure {
                            if (it is kotlinx.coroutines.CancellationException) throw it
                            if (firstError == null) firstError = it
                        }
                    }
                    firstError?.let { throw it }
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
                if (it is kotlinx.coroutines.CancellationException) throw it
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
