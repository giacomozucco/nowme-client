package chat.schildi.revenge

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.*
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.util.LruCache
import android.view.View
import android.widget.RemoteViews
import chat.schildi.lib.preferences.ScPrefs
import chat.schildi.revenge.compose.R
import chat.schildi.revenge.glue.AndroidSyncOrchestrationAppStateProvider
import chat.schildi.revenge.compose.destination.inbox.isInvite
import chat.schildi.revenge.model.MergedChats
import chat.schildi.revenge.model.PersonChats
import chat.schildi.revenge.model.RevengeRoomListDataSource
import chat.schildi.revenge.model.ScopedRoomSummary
import chat.schildi.revenge.model.groupByPerson
import chat.schildi.revenge.notification.AndroidNotifier
import chat.schildi.revenge.preferences.RevengePrefs
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.roomlist.LatestEventValue
import io.element.android.libraries.matrix.api.timeline.item.event.*
import java.util.Date
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withPermit
import org.jetbrains.compose.resources.getString
import shire.res.generated.resources.Res
import shire.res.generated.resources.message_placeholder_audio_message
import shire.res.generated.resources.message_placeholder_file
import shire.res.generated.resources.message_placeholder_image
import shire.res.generated.resources.message_placeholder_video
import shire.res.generated.resources.message_placeholder_voice_message

class InboxWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = start(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        start(context)

    override fun onDisabled(context: Context) {
        observer?.cancel()
        observer = null
    }

    companion object {
        private var observer: Job? = null
        private val refresh = MutableStateFlow(0L)
        private const val SIZE = 80
        private val avatars = LruCache<String, Bitmap>(64)
        private val retryAfter = LruCache<String, Long>(64)
        private val downloads = kotlinx.coroutines.sync.Semaphore(4)

        fun isInstalled(context: Context) = runCatching {
            AppWidgetManager.getInstance(context)
                ?.getAppWidgetIds(ComponentName(context, InboxWidget::class.java))?.isNotEmpty() == true
        }.getOrDefault(false)

        fun start(context: Context) {
            val app = context.applicationContext
            val manager = AppWidgetManager.getInstance(app) ?: return
            val provider = ComponentName(app, InboxWidget::class.java)
            if (manager.getAppWidgetIds(provider).isEmpty()) return
            if (observer?.isActive == true) {
                refresh.update { it + 1 }
                return
            }
            observer = CoroutineScope(Dispatchers.Default).launch {
                val recent = RevengeRoomListDataSource.allRooms.conflate().transform {
                    emit(it)
                    if (it.isNotEmpty()) {
                        // Nobody sees the widget while the app is open: update it rarely, then as soon as the app is closed.
                        val foreground = AndroidSyncOrchestrationAppStateProvider.isInForeground
                        if (foreground.value) withTimeoutOrNull(30_000) { foreground.first { open -> !open } } else delay(2_000)
                    }
                }
                val hiddenAccounts = UiState.appStateStore.config.map { config ->
                    config?.let { it.lastInboxState?.hiddenAccounts.orEmpty() }
                }.distinctUntilChanged()
                val privacy = RevengePrefs.settingFlow(ScPrefs.HIDE_NOTIFICATION_TEXT)
                var loaded = false
                val reverseInbox = RevengePrefs.settingFlow(ScPrefs.REVERSE_INBOX)
                combine(
                    combine(recent, MergedChats.state, ::Pair),
                    hiddenAccounts,
                    privacy,
                    reverseInbox,
                    refresh,
                ) { (rooms, people), hidden, hideText, reverse, _ ->
                    // Preserve the launcher's last snapshot during initial sync, unless it may show text that must now be hidden.
                    if (hidden == null || (!loaded && rooms.isEmpty() && !hideText)) return@combine null
                    loaded = loaded || rooms.isNotEmpty()
                    rooms.filter {
                        it.sessionId.value !in hidden && !it.summary.info.isSpace && !it.summary.info.isLowPriority
                    }.groupByPerson(people).take(25).let { Triple(it, hideText, reverse) }
                }.filterNotNull().collectLatest { (people, hideText, reverse) ->
                    val missing = mutableMapOf<String, ScopedRoomSummary>()
                    suspend fun update() {
                        manager.getAppWidgetIds(provider).forEach { id ->
                            try {
                                render(app, manager, id, people, hideText, reverse, missing)
                            } catch (error: RuntimeException) {
                                if (error is CancellationException) throw error
                                android.util.Log.w("InboxWidget", "Unable to update widget", error)
                            }
                        }
                    }
                    update()
                    if (missing.isNotEmpty()) {
                        coroutineScope {
                            missing.forEach { (key, room) ->
                                launch {
                                    downloads.withPermit {
                                        val url = room.avatarUrl() ?: return@withPermit
                                        val bitmap = runCatching {
                                            AndroidNotifier.loadMediaBitmap(room.sessionId, MediaSource(url), SIZE)
                                        }.getOrNull()
                                        ensureActive()
                                        if (bitmap != null) {
                                            avatars.put(key, circle(bitmap, ""))
                                        } else {
                                            retryAfter.put(key, android.os.SystemClock.elapsedRealtime() + 300_000)
                                        }
                                    }
                                }
                            }
                        }
                        update()
                    }
                }
            }
        }

        private suspend fun render(
            app: Context,
            manager: AppWidgetManager,
            id: Int,
            people: List<PersonChats>,
            hideText: Boolean,
            reverse: Boolean,
            missing: MutableMap<String, ScopedRoomSummary>,
        ) {
            val landscape = app.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val height = manager.getAppWidgetOptions(id).getInt(
                if (landscape) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,
                180
            )
            val views = RemoteViews(
                app.packageName,
                // Same order as the inbox: latest chat at the bottom, list opened there.
                if (reverse) R.layout.widget_inbox_reverse else R.layout.widget_inbox
            )
            views.setOnClickPendingIntent(R.id.widget_title, app.open(Destination.Inbox))
            views.setViewVisibility(R.id.widget_empty, if (people.isEmpty()) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_rows, if (people.isEmpty()) View.GONE else View.VISIBLE)
            if (Build.VERSION.SDK_INT >= 31) {
                val items = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1)
                (if (reverse) people.asReversed() else people).forEachIndexed { index, person ->
                    val row = row(app, person, hideText, missing)
                    val fill = Intent().putExtra(MainActivity.EXTRA_DESTINATION, person.latest.destination().serializedToString())
                    row.setOnClickFillInIntent(R.id.widget_chat, fill)
                    items.addItem(index.toLong(), row)
                }
                val template = app.widgetIntent().setAction("${app.packageName}.widget.chats")
                views.setPendingIntentTemplate(R.id.widget_rows,
                    PendingIntent.getActivity(app, id, template, PendingIntent.FLAG_MUTABLE))
                views.setRemoteAdapter(R.id.widget_rows, items.build())
            } else {
                views.removeAllViews(R.id.widget_rows)
                val visible = people.take(((height - 44) / 56).coerceAtLeast(1))
                (if (reverse) visible.asReversed() else visible).forEach { person ->
                    val row = row(app, person, hideText, missing)
                    row.setOnClickPendingIntent(R.id.widget_chat, app.open(person.latest.destination()))
                    views.addView(R.id.widget_rows, row)
                }
            }
            manager.updateAppWidget(id, views)
        }

        private fun ScopedRoomSummary.avatarUrl() = summary.info.avatarUrl
        ?: summary.info.heroes.singleOrNull()?.avatarUrl?.takeIf { !summary.isInvite() }

    private fun ScopedRoomSummary.destination() = Destination.Conversation(sessionId, summary.roomId)

        private suspend fun row(
            app: Context,
            person: PersonChats,
            hideText: Boolean,
            missing: MutableMap<String, ScopedRoomSummary>,
        ): RemoteViews {
            val primary = person.primary
            val latest = person.latest
            val primaryInfo = primary.summary.info
            val name = (primaryInfo.privateRoomName ?: primaryInfo.name ?: primary.summary.roomId.value).take(120).ifBlank { "?" }
            val count = person.chats.sumOf { chat ->
                val info = chat.summary.info
                maxOf(info.unreadCount, info.numUnreadMessages, info.notificationCount)
            }
            val markedUnread = person.chats.any { it.summary.info.isMarkedUnread }
            val avatar = primary.avatarUrl()?.let { url ->
                val key = "${primary.sessionId.value}|$url"
                avatars.get(key).also {
                    if (it == null && android.os.SystemClock.elapsedRealtime() >= (retryAfter.get(key) ?: 0L)) {
                        missing[key] = primary
                    }
                }
            } ?: avatars.get("initial:$name") ?: circle(null, name).also { avatars.put("initial:$name", it) }
            return RemoteViews(app.packageName, R.layout.widget_chat).apply {
                setImageViewBitmap(R.id.widget_avatar, avatar)
                setTextViewText(R.id.widget_name, name)
                setTextViewText(R.id.widget_status, latest.activityTime?.let {
                    // Only the time would make an old message look like today's
                    val format = if (DateUtils.isToday(it)) DateFormat.getTimeFormat(app) else DateFormat.getDateFormat(app)
                    format.format(Date(it))
                })
                setViewVisibility(R.id.widget_badge, if (count > 0 || markedUnread) View.VISIBLE else View.GONE)
                setTextViewText(R.id.widget_badge, if (count > 99) "99+" else if (count > 0) count.toString() else "")
                setViewVisibility(R.id.widget_preview, if (hideText) View.GONE else View.VISIBLE)
                setTextViewText(R.id.widget_preview, if (hideText) "" else preview(app, latest).take(160))
            }
        }

        private suspend fun preview(app: Context, room: ScopedRoomSummary): String {
            room.draftPreview?.let { return it }
            val latest = room.summary.latestEvent
            val profile = when (latest) {
                is LatestEventValue.Remote -> latest.senderProfile
                is LatestEventValue.Local -> latest.senderProfile
                else -> return app.getString(R.string.widget_event)
            }
            val text = messageText(app, latest)
            val sender = (profile as? ProfileDetails.Ready)?.displayName
            val info = room.summary.info
            val direct = info.isDm || (info.isDirect && info.activeMembersCount <= 2)
            return if (!direct && !sender.isNullOrBlank()) "$sender: $text" else text
        }

        internal suspend fun messageText(app: Context, latest: LatestEventValue): String {
            val event = when (latest) {
                is LatestEventValue.Remote -> latest.content
                is LatestEventValue.Local -> latest.content
                else -> null
            }
            val message = event as? MessageContent
            return when (message?.type) {
                is ImageMessageType -> getString(Res.string.message_placeholder_image)
                is VideoMessageType -> getString(Res.string.message_placeholder_video)
                is VoiceMessageType -> getString(Res.string.message_placeholder_voice_message)
                is AudioMessageType -> getString(Res.string.message_placeholder_audio_message)
                is FileMessageType -> getString(Res.string.message_placeholder_file)
                else -> message?.body ?: app.getString(R.string.widget_event)
            }
        }

        private fun circle(source: Bitmap?, name: String): Bitmap {
            val result = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(result)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val radius = SIZE / 2f
            if (source != null) {
                val scale = SIZE.toFloat() / minOf(source.width, source.height)
                paint.shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                    setLocalMatrix(Matrix().apply {
                        setScale(scale, scale)
                        postTranslate(radius - source.width * scale / 2, radius - source.height * scale / 2)
                    })
                }
            } else {
                paint.color = Color.HSVToColor(floatArrayOf((name.hashCode() and 0xffff) % 360f, .65f, .65f))
            }
            canvas.drawCircle(radius, radius, radius, paint)
            if (source == null) {
                paint.color = Color.WHITE
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = radius
                val initial = name.take(Character.charCount(name.codePointAt(0)))
                canvas.drawText(initial, radius, radius - (paint.ascent() + paint.descent()) / 2, paint)
            }
            return result
        }

        private fun Context.widgetIntent() = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        private fun Context.open(destination: Destination): PendingIntent {
            val target = destination.serializedToString()
            val intent = widgetIntent()
                .setAction("$packageName.widget.$target")
                .putExtra(MainActivity.EXTRA_DESTINATION, target)
            return PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        }
    }
}
