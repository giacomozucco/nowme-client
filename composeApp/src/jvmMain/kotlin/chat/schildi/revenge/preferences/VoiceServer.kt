package chat.schildi.revenge.preferences

import androidx.compose.runtime.*
import chat.schildi.revenge.UiState
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import javax.net.ssl.HttpsURLConnection

private data class Identity(val token: String, val expiresAt: Long)
private val identities = java.util.concurrent.ConcurrentHashMap<Pair<SessionId, String>, Identity>()

/**
 * The voice server gets a temporary proof of identity, never the access token of the Matrix session.
 * One per server, so a server never receives a proof already given to another one.
 */
internal suspend fun voiceAuthorization(session: SessionId, base: String): String {
    // Wall clock: the monotonic one stops while the device sleeps
    val now = System.currentTimeMillis()
    val key = session to base
    val identity = identities[key]?.takeIf { it.expiresAt > now }
        ?: checkNotNull(UiState.currentClientFor(session)).requestIdentityToken().let { (token, lifetime) ->
            Identity(token, now + (lifetime - 300) * 1000).also { identities[key] = it }
        }
    return "OpenID ${identity.token}"
}

/** After a refusal, the next request asks for a new proof. */
internal fun forgetVoiceAuthorization(session: SessionId) {
    identities.keys.removeAll { it.first == session }
}

internal fun retainVoiceAuthorizations(sessions: List<SessionId>) {
    identities.keys.removeAll { it.first !in sessions }
}

@Composable
internal fun voiceServer(user: String) =
    remember(user) { RevengePrefs.voiceServer(user) }.collectAsState("").value

internal suspend fun <T> withVoiceServer(user: String, base: String, work: suspend () -> T): T =
    coroutineScope {
        val owner = currentCoroutineContext().job
        val monitor = launch(Dispatchers.IO) {
            RevengePrefs.voiceServer(user).first { it != base }
            owner.cancel()
        }
        try {
            work()
        } finally {
            monitor.cancel()
        }
    }

internal suspend fun HttpsURLConnection.checkServer(user: String, base: String) {
    val configured = RevengePrefs.voiceServer(user).first()
    check(configured == base && url.host.equals(java.net.URI(configured).host, true))
    currentCoroutineContext().ensureActive()
}
