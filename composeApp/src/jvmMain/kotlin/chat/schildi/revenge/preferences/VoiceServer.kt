package chat.schildi.revenge.preferences

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import javax.net.ssl.HttpsURLConnection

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
