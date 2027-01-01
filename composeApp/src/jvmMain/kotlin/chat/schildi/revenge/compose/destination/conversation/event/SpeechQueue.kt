package chat.schildi.revenge.compose.destination.conversation.event

import chat.schildi.revenge.preferences.voiceAuthorization
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Stop
import chat.schildi.revenge.GlobalActionsScope
import chat.schildi.revenge.UiState
import chat.schildi.revenge.preferences.checkServer
import chat.schildi.revenge.model.conversation.ConversationViewModel
import io.element.android.libraries.matrix.api.timeline.item.event.*
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.net.URI
import javax.net.ssl.HttpsURLConnection

internal val italian = Regex("""(?iu)\b(ciao|grazie|buongiorno|buonasera|come|stai|che|sono|sei|per|una|il|gli|della|non|questo|anche|oggi|domani|bene|nel|con|del|ciao|mi|ti|ci|alla|ho|hai|quando|dove|perché)\b|[àèìòù]""")

internal data class Reading(val session: SessionId, val id: String, val text: String)
internal val reading = mutableStateOf<Reading?>(null)
private val readingStart = mutableStateOf<Reading?>(null)

internal expect fun stopSpeech()

internal fun beginReading(item: Reading) {
    chat.schildi.revenge.Playback.close()
    readingStart.value = item
    reading.value = item
}

internal fun endReading() {
    reading.value = null
    readingStart.value = null
}

internal fun isReading(item: Reading) = reading.value != null &&
    (reading.value == item || readingStart.value == item)

internal expect val desktopSpeech: Boolean
@Composable
internal expect fun rememberSpeech(session: SessionId): (List<Reading>) -> Unit

internal fun EventTimelineItem.reading(session: SessionId): Reading? {
    val text = when (val type = (content as? MessageContent)?.type) {
        is TextLikeMessageType -> type.body
        is MessageTypeWithAttachment -> type.caption
        is GalleryMessageType -> type.body
        else -> null
    }
    return Reading(session, eventId?.value ?: return null, text?.takeIf { it.isNotBlank() } ?: return null)
}

internal fun ConversationViewModel.readFrom(first: Reading): List<Reading> {
    val loaded = timelineItemsState.value?.items.orEmpty().mapNotNull {
        (it.item as? MatrixTimelineItem.Event)?.event
    }.mapNotNull { it.reading(sessionId) }
    val index = loaded.indexOf(first)
    return if (index < 0) listOf(first) else loaded.drop(index)
}

@Composable
internal fun SpeechButton(item: Reading, queue: List<Reading> = listOf(item)) {
    val speak = rememberSpeech(item.session)
    val active = isReading(item)
    IconButton(onClick = { speak(queue) }) {
        Icon(if (active) Icons.Default.Stop else Icons.Default.VolumeUp,
            stringResource(if (active) Res.string.stop_reading else Res.string.read_aloud))
    }
}

internal fun sentences(text: String): List<String> = buildList {
    var start = 0
    while (text.length - start > 800) {
        val window = text.substring(start, start + 800)
        val sentence = window.indexOfLast { it in ".!?…\n" }
        val space = window.indexOfLast { it.isWhitespace() }
        val size = when {
            sentence >= 0 -> sentence + 1
            space >= 0 -> space + 1
            window.last().isHighSurrogate() -> 799
            else -> 800
        }
        add(window.take(size))
        start += size
    }
    add(text.substring(start))
}

internal suspend fun download(session: SessionId, base: String, text: String, language: String): ByteArray {
    return postVoiceJson(session, base, "leggi", buildJsonObject {
        put("text", text)
        put("voice", language)
    }, 15000)
}

internal suspend fun postVoiceJson(
    session: SessionId, base: String, path: String, json: JsonObject, timeout: Int,
): ByteArray {
    val uri = URI("$base/$path")
    require(uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.query == null && uri.fragment == null)
    val connection = withContext(Dispatchers.IO) { uri.toURL().openConnection() as HttpsURLConnection }
    // Blocking URLConnection reads may outlive cancellation. Bound the caller's wait independently.
    val request = GlobalActionsScope.async(Dispatchers.IO) {
        try {
            val authorization = voiceAuthorization(session, base)
            ensureActive()
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15000
            connection.readTimeout = timeout
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Authorization", authorization)
            connection.setRequestProperty("Content-Type", "application/json")
            val body = json.toString().toByteArray()
            connection.setFixedLengthStreamingMode(body.size)
            connection.checkServer(session.value, base)
            connection.outputStream.use { it.write(body) }
            if (connection.responseCode == 401) chat.schildi.revenge.preferences.forgetVoiceAuthorization(session)
            check(connection.responseCode == 200 || (path == "leggi" && connection.responseCode in 200..299))
            connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16384)
                while (true) {
                    ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(output.size() + count <= 24 * 1024 * 1024)
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }
    try {
        return withTimeout(timeout.toLong()) { request.await() }
    } finally {
        request.cancel()
        if (!request.isCompleted) GlobalActionsScope.launch(Dispatchers.IO) { connection.disconnect() }
    }
}
