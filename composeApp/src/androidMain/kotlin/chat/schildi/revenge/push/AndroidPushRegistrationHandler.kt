package chat.schildi.revenge.push

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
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
import chat.schildi.revenge.glue.RevengeDiscoveryOkHttpClient
import chat.schildi.revenge.nowme.NowMeConfig
import chat.schildi.revenge.preferences.RevengePrefs
import co.touchlab.kermit.Logger
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.pusher.SetHttpPusherData
import io.element.android.libraries.matrix.api.pusher.UnsetHttpPusherData
import kotlinx.coroutines.Dispatchers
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
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.uuid.Uuid

const val DEFAULT_GATEWAY = NowMeConfig.PUSH_GATEWAY_URL
const val MATRIX_NOTIFY_PATH = "/_matrix/push/v1/notify"
val DEFINITE_NON_GATEWAY_CODES = setOf(401, 403, 404, 405, 406)
/** Max body size read from gateway discovery responses (.well-known, gateway probe). */
private const val MAX_DISCOVERY_BODY_BYTES = 64L * 1024
private const val MAX_WELL_KNOWN_REDIRECTS = 3

@OptIn(ExperimentalAtomicApi::class)
object AndroidPushRegistrationHandler {

    private const val NOTIFICATION_PERMISSION_REQUEST_CODE = 1

    private val log = Logger.withTag("AndroidPushRegistration")

    private val pushAppId = RevengeApplication.instance.packageName

    private val isLaunched = AtomicBoolean(false)
    private val notificationPermissionRequested = AtomicBoolean(false)
    private val scope = ScCoroutines.scope(Dispatchers.IO, "AndroidPushRegistration")

    private val pushDao = revengeDatabase.pushNotificationDao()

    private val deviceName = platformDeviceName ?: "Android"

    // NowMe: registrations whose gateway was already re-checked in this process (see loop below).
    private val gatewayRechecked = ConcurrentHashMap.newKeySet<String>()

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
                        log.d { "Registering UnifiedPush for ${registration.sessionId}" }
                        UnifiedPush.register(RevengeApplication.instance, instance = registration.clientSecret)
                    }
                } else {
                    log.w { "No UnifiedPush distributor selected" }
                }
            }
            // NowMe: retry homeserver registrations that have an endpoint but failed earlier
            // (no client yet, setHttpPusher error); a simple retry on every loop run.
            val pendingHomeserver = currentRegistrations.filter {
                it.sessionId in notifiableSessions && it.endpoint != null && !it.homeserverRegistered
            }
            pendingHomeserver.forEach { registration ->
                log.i { "Retrying Matrix push registration for ${registration.sessionId}" }
                registerHomeserverPush(registration.clientSecret)
            }
            // NowMe: the gateway can change after a pusher was registered (new .well-known, distributor
            // moved). Re-check once per process start; if it differs, re-register (append=false and
            // the same appId+pushKey replace the existing pusher on the homeserver).
            currentRegistrations.filter {
                it.sessionId in notifiableSessions && it.endpoint != null && it.homeserverRegistered &&
                    gatewayRechecked.add(it.clientSecret)
            }.forEach { registration ->
                val resolved = resolveGateway(registration.endpoint!!, registration.gateway, registration.sessionId)
                if (resolved != registration.gateway) {
                    log.i { "Push gateway changed for ${registration.sessionId}, re-registering" }
                    pushDao.markHomeserverUnregistered(registration.clientSecret)
                    registerHomeserverPush(registration.clientSecret)
                }
            }
            if (needsUnregistration.isNotEmpty()) {
                needsUnregistration.forEach { registration ->
                    log.i { "Unregistering push for ${registration.sessionId}" }
                    unregisterPush(registration)
                }
            }
        }.launchIn(scope)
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
        log.i { "Received UnifiedPush endpoint (present) for ${sessionTag(instance)}" }
        scope.launch(Dispatchers.IO) {
            pushDao.updateEndpoint(instance, endpoint.url)
            registerHomeserverPush(instance)
        }
    }

    /** Non-sensitive identifier for an instance (clientSecret) in logs: a short hash, never the value. */
    private fun sessionTag(instance: String): String =
        "instance#" + instance.hashCode().toUInt().toString(16)

    fun onPushUnregistered(instance: String) {
        log.i { "UnifiedPush unregistered for ${sessionTag(instance)}" }
        scope.launch(Dispatchers.IO) {
            val registration = pushDao.getPushRegistration(instance) ?: run {
                log.i { "Did not find UnifiedPush registration for ${sessionTag(instance)} that just unregistered" }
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
        val toRegister = listOfNotNull(pushDao.getPendingPushRegistration(instance))
        if (toRegister.isEmpty()) {
            return
        }
        log.d { "Handling Matrix push registration for ${toRegister.size} sessions" }
        toRegister.forEach { registration ->
            val client = UiState.currentClientFor(SessionId(registration.sessionId)) ?: run {
                log.w { "Skip Matrix push registration for ${registration.sessionId}, no client yet" }
                return@forEach
            }
            registration.endpoint ?: run {
                log.e { "Skip Matrix push registration for ${registration.sessionId}, no endpoint" }
                return@forEach
            }
            val gateway = resolveGateway(registration.endpoint, registration.gateway, registration.sessionId)
            val payload = serializeUnifiedPushDefaultPayload(registration.clientSecret)
            log.i { "Registering push for ${registration.sessionId} via gateway host ${gateway.toHttpUrlOrNull()?.host}" }
            client.pushersService.setHttpPusher(
                SetHttpPusherData(
                    pushKey = registration.endpoint,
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
            }
        }
    }

    /**
     * NowMe: push gateway announced by the user's own server in `.well-known/matrix/client`
     * as `{"chat.nowme.push": {"gateway": "https://…/_matrix/push/v1/notify"}}`
     * ([NowMeConfig.WELL_KNOWN_PUSH_KEY] / [NowMeConfig.WELL_KNOWN_PUSH_GATEWAY_FIELD]),
     * e.g. giacomozucco.com. Used as the fallback instead of a gateway address built into the app;
     * [DEFAULT_GATEWAY] is only the last resort. Values that fail [validGatewayUrl] are ignored.
     */
    private fun wellKnownGateway(sessionId: String): String? = runCatching {
        val server = sessionId.substringAfter(':', "").takeIf { it.isNotBlank() } ?: return@runCatching null
        val url = "https://$server/.well-known/matrix/client".toHttpUrlOrNull() ?: return@runCatching null
        val body = fetchWellKnown(url, MAX_WELL_KNOWN_REDIRECTS) ?: return@runCatching null
        val gateway = Json.parseToJsonElement(body).jsonObject[NowMeConfig.WELL_KNOWN_PUSH_KEY]
            ?.jsonObject?.get(NowMeConfig.WELL_KNOWN_PUSH_GATEWAY_FIELD)?.jsonPrimitive?.content
        gateway?.let(::validGatewayUrl)
    }.getOrNull()

    /**
     * The discovery client follows no redirects on its own, but servers commonly redirect the
     * bare domain (e.g. giacomozucco.com to www.giacomozucco.com). Follow a few redirects by
     * hand, https only and never to a private/LAN host; the announced gateway is still checked by [validGatewayUrl].
     */
    private fun fetchWellKnown(url: HttpUrl, redirectsLeft: Int): String? {
        val request = Request.Builder().url(url).get().build()
        return RevengeDiscoveryOkHttpClient.newCall(request).execute().use { response ->
            when {
                response.isRedirect -> {
                    val next = response.header("Location")?.let(url::resolve)
                    if (redirectsLeft <= 0 || next == null || !next.isHttps || isPrivateHost(next.host)) null
                    else fetchWellKnown(next, redirectsLeft - 1)
                }
                response.isSuccessful -> readLimitedBody(response)
                else -> null
            }
        }
    }

    /** Reads at most [MAX_DISCOVERY_BODY_BYTES]; null if larger or missing. */
    private fun readLimitedBody(response: Response): String? {
        val body = response.body ?: return null
        if (body.contentLength() > MAX_DISCOVERY_BODY_BYTES) return null
        val source = body.source()
        // Ask for one byte more than the limit: if it is there, the body is too large.
        if (source.request(MAX_DISCOVERY_BODY_BYTES + 1)) return null
        return source.buffer.clone().readUtf8()
    }

    /**
     * Returns the normalized gateway URL if it is acceptable: https, non-empty host, no userinfo,
     * not a loopback/private/link-local/internal address. Otherwise null (treated as missing).
     */
    private fun validGatewayUrl(raw: String): String? {
        val url = raw.trim().toHttpUrlOrNull() ?: return null
        if (!url.isHttps) return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        if (url.host.isBlank() || isPrivateHost(url.host)) return null
        return url.toString()
    }

    private val ipv4Literal = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    private fun isPrivateHost(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") ||
            h.endsWith(".internal") || h.endsWith(".lan") || h.endsWith(".home.arpa") || '.' !in h && ':' !in h
        ) {
            return true
        }
        // Only IP literals are checked here (no DNS lookup); HttpUrl gives IPv6 without brackets.
        if (!ipv4Literal.matches(h) && ':' !in h) return false
        val address = runCatching { InetAddress.getByName(h) }.getOrNull() ?: return true
        if (address.isLoopbackAddress || address.isAnyLocalAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress
        ) {
            return true
        }
        val b = address.address
        return when (address) {
            // 100.64.0.0/10 (CGNAT, Tailscale)
            is Inet4Address -> (b[0].toInt() and 0xff) == 100 && (b[1].toInt() and 0xc0) == 64
            // fc00::/7 (unique local)
            is Inet6Address -> (b[0].toInt() and 0xfe) == 0xfc
            else -> true
        }
    }

    private fun resolveGateway(endpoint: String, previousGateway: String?, sessionId: String): String {
        // wellKnownGateway() never throws (everything is inside its runCatching).
        val fallback by lazy { wellKnownGateway(sessionId) ?: DEFAULT_GATEWAY }
        val candidate: HttpUrl = runCatching {
            val endpointUri = URI(endpoint)
            URI(endpointUri.scheme, null, endpointUri.host, endpointUri.port, MATRIX_NOTIFY_PATH, null, null)
                .toString().toHttpUrlOrNull()
        }.getOrNull() ?: return fallback
        return runCatching {
            val request = Request.Builder().url(candidate).get().build()
            RevengeDiscoveryOkHttpClient.newCall(request).execute().use { response ->
                when {
                    response.isSuccessful -> {
                        val body = readLimitedBody(response) ?: return@use fallback
                        val gateway = Json.parseToJsonElement(body).jsonObject["unifiedpush"]
                            ?.jsonObject?.get("gateway")?.jsonPrimitive?.content
                        candidate.toString().takeIf { gateway == "matrix" } ?: fallback
                    }
                    response.code in DEFINITE_NON_GATEWAY_CODES -> fallback
                    else -> previousGateway ?: fallback
                }
            }
        }.getOrElse { previousGateway ?: fallback }
    }
}
