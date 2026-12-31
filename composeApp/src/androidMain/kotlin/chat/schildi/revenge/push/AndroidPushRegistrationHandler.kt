package chat.schildi.revenge.push

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import chat.schildi.lib.platform.platformDeviceName
import chat.schildi.lib.preferences.ScPrefs
import chat.schildi.lib.preferences.safeLookup
import chat.schildi.revenge.RevengeApplication
import chat.schildi.revenge.ScCoroutines
import chat.schildi.revenge.UiState
import chat.schildi.revenge.androidWindowManager
import chat.schildi.revenge.database.push.PushRegistrationEntity
import chat.schildi.revenge.database.revengeDatabase
import chat.schildi.revenge.glue.RevengeOkHttpClient
import chat.schildi.revenge.nowme.NowMeConfig
import chat.schildi.revenge.preferences.RevengePrefs
import co.touchlab.kermit.Logger
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.pusher.SetHttpPusherData
import io.element.android.libraries.matrix.api.pusher.UnsetHttpPusherData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.uuid.Uuid

const val DEFAULT_GATEWAY = NowMeConfig.PUSH_GATEWAY_URL
const val MATRIX_NOTIFY_PATH = "/_matrix/push/v1/notify"
val DEFINITE_NON_GATEWAY_CODES = setOf(401, 403, 404, 405, 406)

@OptIn(ExperimentalAtomicApi::class)
object AndroidPushRegistrationHandler {

    private const val NOTIFICATION_PERMISSION_REQUEST_CODE = 1

    private const val PUSH_REFRESH_INTERVAL = 6 * 60 * 60 * 1000L
    private const val PUSH_REFRESH_ATTEMPTS = 12
    private const val PUSH_REFRESH_RETRY_DELAY = 10_000L

    private val lastPushRefresh = ConcurrentHashMap<String, Long>()

    private val log = Logger.withTag("AndroidPushRegistration")

    private val pushAppId = RevengeApplication.instance.packageName

    private val isLaunched = AtomicBoolean(false)
    private val notificationPermissionRequested = AtomicBoolean(false)
    private val scope = ScCoroutines.scope(Dispatchers.IO, "AndroidPushRegistration")

    private val pushDao = revengeDatabase.pushNotificationDao()

    private val deviceName = platformDeviceName ?: "Android"

    fun launch() {
        if (!isLaunched.exchange(true)) {
            loopRegisterUnifiedPush()
        }
    }

    private fun loopRegisterUnifiedPush() {
        combine(
            RevengePrefs.combinedSettingFlow { lookup ->
                Pair(
                    ScPrefs.PUSH_NOTIFICATIONS.safeLookup(lookup),
                    // NowMe: no embedded FCM distributor, so "force FCM" is never honoured.
                    false,
                )
            },
            androidWindowManager.windows.map { it.isEmpty() }.distinctUntilChanged(),
            UiState.knownSessionIds,
            UiState.mutedAccounts,
        ) { (enabled, _), backgrounded, sessionIds, muted ->
            if (backgrounded || muted == null) {
                return@combine
            }
            val notifiableSessions = sessionIds.mapNotNull { if (it in muted) null else it.value }.toSet()
            val activity = androidWindowManager.currentActivity?.get() ?: return@combine

            val currentRegistrations = pushDao.getPushRegistrations()

            if (!enabled) {
                currentRegistrations.forEach {
                    unregisterPush(it, unregisterUnifiedPush = false)
                }
                UnifiedPush.removeDistributor(RevengeApplication.instance)
                return@combine
            }

            if (notifiableSessions.isNotEmpty()) {
                requestNotificationPermissionIfNeeded(activity)
            }

            val registeredSessions = currentRegistrations.map { it.sessionId }.toSet()
            val needsRegistration = notifiableSessions - registeredSessions
            val newRegistrations = needsRegistration.map { sessionId ->
                PushRegistrationEntity(
                    sessionId = sessionId,
                    clientSecret = Uuid.random().toString(),
                )
            }
            val needsEndpoint = currentRegistrations.filter {
                it.sessionId in notifiableSessions && it.endpoint == null
            } + newRegistrations
            val needsUnregistration = currentRegistrations.filter { it.sessionId !in notifiableSessions }
            log.v { "Push state: registered=${registeredSessions.size}, adding=${needsRegistration.size}, removing=${needsUnregistration.size}" }
            if (needsEndpoint.isNotEmpty()) {
                log.i { "Try registering push endpoints for ${needsEndpoint.size} sessions" }
                // NowMe: the app has no embedded distributor; always use the external one (ntfy).
                val selected = tryUseCurrentOrDefaultDistributor(activity)
                if (selected) {
                    newRegistrations.forEach { registration ->
                        pushDao.insertPushRegistration(registration)
                    }
                    needsEndpoint.forEach { registration ->
                        log.d { "Registering push for ${registration.sessionId}, instance=${registration.clientSecret}" }
                        UnifiedPush.register(RevengeApplication.instance, instance = registration.clientSecret)
                    }
                } else {
                    log.w { "No UnifiedPush distributor selected" }
                }
            }
            currentRegistrations.filter { it.sessionId in notifiableSessions && it.endpoint != null }.forEach(::refreshHomeserverPush)
            if (needsUnregistration.isNotEmpty()) {
                needsUnregistration.forEach { registration ->
                    log.i { "Unregistering push for ${registration.sessionId}" }
                    unregisterPush(registration)
                }
            }
        }.launchIn(scope)
    }

    /**
     * NowMe: the server forgets our pusher without telling us, e.g. after a password change or when other sessions
     * are signed out. Announce it again now and then while the app is open; repeating the same pusher is harmless.
     */
    private fun refreshHomeserverPush(registration: PushRegistrationEntity) {
        val now = SystemClock.elapsedRealtime()
        val previous = lastPushRefresh[registration.clientSecret]
        if (previous != null && now - previous < PUSH_REFRESH_INTERVAL) return
        lastPushRefresh[registration.clientSecret] = now
        scope.launch {
            // Right after launch the session may still be loading, or the phone may be offline.
            repeat(PUSH_REFRESH_ATTEMPTS) {
                // Unregistered in the meantime: do not bring it back.
                val current = pushDao.getPushRegistration(registration.clientSecret) ?: return@launch
                if (registerHomeserverPush(current)) return@launch
                delay(PUSH_REFRESH_RETRY_DELAY)
            }
            lastPushRefresh.remove(registration.clientSecret)
        }
    }

    private suspend fun requestNotificationPermissionIfNeeded(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED ||
            notificationPermissionRequested.exchange(true)
        ) {
            return
        }
        withContext(Dispatchers.Main.immediate) {
            activity.requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                NOTIFICATION_PERMISSION_REQUEST_CODE,
            )
        }
    }

    private suspend fun tryUseCurrentOrDefaultDistributor(activity: Activity): Boolean =
        suspendCancellableCoroutine { continuation ->
            UnifiedPush.tryUseCurrentOrDefaultDistributor(activity) { success ->
                if (continuation.isActive) {
                    continuation.resumeWith(Result.success(success))
                }
            }
        }

    fun onNewEndpoint(endpoint: PushEndpoint, instance: String) {
        log.i { "Received UnifiedPush endpoint for instance=$instance: ${endpoint.url}" }
        scope.launch(Dispatchers.IO) {
            pushDao.updateEndpoint(instance, endpoint.url)
            registerHomeserverPush(instance)
        }
    }

    fun onPushUnregistered(instance: String) {
        log.i { "UnifiedPush unregistered for instance=$instance" }
        scope.launch(Dispatchers.IO) {
            val registration = pushDao.getPushRegistration(instance) ?: run {
                log.i { "Did not find UnifiedPush registration for instance=$instance that just unregistered" }
                return@launch
            }
            unregisterPush(registration, unregisterUnifiedPush = false)
        }
    }

    private suspend fun unregisterPush(
        registration: PushRegistrationEntity,
        unregisterUnifiedPush: Boolean = true,
    ) {
        unregisterPushOnHomeserver(registration)
        if (unregisterUnifiedPush) {
            UnifiedPush.unregister(RevengeApplication.instance, registration.clientSecret)
        }
        pushDao.deletePushRegistration(registration)
    }

    private suspend fun unregisterPushOnHomeserver(registration: PushRegistrationEntity) {
        val pushKey = registration.endpoint ?: run {
            log.i { "Skip Matrix push unregistration for ${registration.sessionId}, no endpoint" }
            return
        }
        val client = UiState.currentClientFor(SessionId(registration.sessionId)) ?: run {
            log.w { "Skip Matrix push unregistration for ${registration.sessionId}, no client yet" }
            return
        }
        client.pushersService.unsetHttpPusher(
            UnsetHttpPusherData(
                appId = pushAppId,
                pushKey = pushKey,
            )
        ).onSuccess {
            log.i { "Matrix push unregistration successful for ${registration.sessionId}" }
        }.onFailure {
            log.e("Matrix push unregistration failed for ${registration.sessionId}", it)
        }
    }

    // TODO kick on connectivity change too?
    private suspend fun registerHomeserverPush(instance: String) {
        pushDao.getPendingPushRegistration(instance)?.let { registerHomeserverPush(it) }
    }

    /** Returns whether the server accepted the pusher. */
    private suspend fun registerHomeserverPush(registration: PushRegistrationEntity): Boolean {
        val client = UiState.currentClientFor(SessionId(registration.sessionId)) ?: run {
            log.w { "Skip Matrix push registration for ${registration.sessionId}, no client yet" }
            return false
        }
        val endpoint = registration.endpoint ?: run {
            log.e { "Skip Matrix push registration for ${registration.sessionId}, no endpoint" }
            return false
        }
        val gateway = resolveGateway(endpoint, registration.gateway, registration.sessionId)
        val payload = serializeUnifiedPushDefaultPayload(registration.clientSecret)
        log.i { "Registering push for ${registration.sessionId} via $gateway" }
        return client.pushersService.setHttpPusher(
            SetHttpPusherData(
                pushKey = endpoint,
                appId = pushAppId,
                url = gateway,
                appDisplayName = NowMeConfig.APP_NAME,
                deviceDisplayName = deviceName,
                profileTag = "mobile_",
                lang = "en",
                defaultPayload = payload,
                append = false,
            )
        ).onSuccess {
            log.i { "Matrix push registration successful for ${registration.sessionId}" }
            pushDao.insertPushRegistration(
                registration.copy(
                    gateway = gateway,
                    homeserverRegistered = true,
                )
            )
        }.onFailure {
            log.e("Matrix push registration failed for ${registration.sessionId}", it)
        }.isSuccess
    }

    /**
     * NowMe: push gateway announced by the user's own server in `.well-known/matrix/client`
     * under `chat.nowme.push.gateway` (e.g. giacomozucco.com). Used as the fallback instead of a
     * gateway address built into the app; [DEFAULT_GATEWAY] is only the last resort.
     */
    private fun wellKnownGateway(sessionId: String): String? {
        val server = sessionId.substringAfter(':', "").takeIf { it.isNotBlank() } ?: return null
        val request = Request.Builder().url("https://$server/.well-known/matrix/client").get().build()
        return runCatching {
            RevengeOkHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body?.string() ?: return@use null
                Json.parseToJsonElement(body).jsonObject["chat.nowme.push"]
                    ?.jsonObject?.get("gateway")?.jsonPrimitive?.content
                    ?.takeIf { it.startsWith("https://") }
            }
        }.getOrNull()
    }

    private fun resolveGateway(endpoint: String, previousGateway: String?, sessionId: String): String {
        val fallback by lazy { wellKnownGateway(sessionId) ?: DEFAULT_GATEWAY }
        val candidate = runCatching {
            val endpointUri = URI(endpoint)
            URI(endpointUri.scheme, null, endpointUri.host, endpointUri.port, MATRIX_NOTIFY_PATH, null, null).toString()
        }.getOrNull() ?: return fallback
        val request = Request.Builder().url(candidate).get().build()
        return runCatching {
            RevengeOkHttpClient.newCall(request).execute().use { response ->
                when {
                    response.isSuccessful -> {
                        val body = response.body?.string() ?: return@use fallback
                        val gateway = Json.parseToJsonElement(body).jsonObject["unifiedpush"]
                            ?.jsonObject?.get("gateway")?.jsonPrimitive?.content
                        candidate.takeIf { gateway == "matrix" } ?: fallback
                    }
                    response.code in DEFINITE_NON_GATEWAY_CODES -> fallback
                    else -> previousGateway ?: fallback
                }
            }
        }.getOrElse { previousGateway ?: fallback }
    }
}
