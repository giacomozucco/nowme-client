package chat.schildi.revenge.compose.destination.conversation.event

import androidx.compose.material3.*
import androidx.compose.runtime.*
import chat.schildi.lib.preferences.ScPrefs
import chat.schildi.revenge.GlobalActionsScope
import chat.schildi.revenge.UiState
import chat.schildi.revenge.actions.ActionResult
import chat.schildi.revenge.compose.components.ContextMenuCallbackEntry
import chat.schildi.revenge.compose.components.LocalSessionId
import chat.schildi.revenge.preferences.value
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.media.toFile
import io.element.android.libraries.matrix.api.timeline.item.event.VoiceMessageType
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import chat.schildi.resources.toStringHolder

private data class Key(val session: SessionId, val event: String)
private sealed interface State {
    data class Confirm(val endpoint: String, val voice: VoiceMessageType) : State
    data object Loading : State
    data object Failed : State
    data class Done(val text: String) : State
}

private val transcripts = mutableStateMapOf<Key, State>()

@Composable
internal fun transcriptionEntry(session: SessionId, event: String, voice: VoiceMessageType): ContextMenuCallbackEntry? {
    val endpoint = ScPrefs.TRANSCRIPTION_ENDPOINT.value().trim()
    val key = Key(session, event)
    if (endpoint.isEmpty() || transcripts[key] is State.Done) return null
    return ContextMenuCallbackEntry(Res.string.voice_transcribe.toStringHolder(), action = {
        if (transcripts[key] == null || transcripts[key] == State.Failed) {
            transcripts[key] = State.Confirm(endpoint, voice)
        }
        ActionResult.Success()
    })
}

@Composable
internal fun Transcript(event: String) {
    val key = Key(LocalSessionId.current ?: return, event)
    when (val state = transcripts[key]) {
        null -> Unit
        State.Loading -> LinearProgressIndicator()
        State.Failed -> Text(stringResource(Res.string.voice_failure))
        is State.Done -> {
            var open by remember(key) { mutableStateOf(true) }
            TextButton({ open = !open }) {
                Text((if (open) "▾ " else "▸ ") + stringResource(Res.string.voice_result))
            }
            if (open) Text(state.text)
        }
        is State.Confirm -> AlertDialog(
            onDismissRequest = { transcripts.remove(key) },
            text = { Text(stringResource(Res.string.voice_warn) + "\n\n" + state.endpoint) },
            dismissButton = {
                TextButton({ transcripts.remove(key) }) { Text(stringResource(Res.string.voice_cancel)) }
            },
            confirmButton = {
                TextButton({
                    if (transcripts[key] === state) {
                        transcripts[key] = State.Loading
                        GlobalActionsScope.launch(Dispatchers.Main) {
                            transcripts[key] = try {
                                State.Done(withContext(Dispatchers.IO) { transcribe(key, state) })
                            } catch (cancelled: CancellationException) {
                                transcripts.remove(key)
                                throw cancelled
                            } catch (failure: Exception) {
                                State.Failed
                            }
                        }
                    }
                }) { Text(stringResource(Res.string.voice_transcribe)) }
            }
        )
    }
}

private suspend fun transcribe(key: Key, request: State.Confirm): String {
    val uri = URI(request.endpoint)
    require(uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.fragment == null)
    val loader = checkNotNull(UiState.currentClientFor(key.session)).matrixMediaLoader
    val mime = request.voice.info?.mimetype?.takeIf { it.matches(Regex("audio/[a-zA-Z0-9.+-]+")) } ?: "audio/ogg"
    return loader.downloadMediaFile(
        source = request.voice.source, mimeType = mime, filename = null, useCache = false,
    ).getOrThrow().use { media ->
        val token = checkNotNull(UiState.appGraph.sessionStore.getSession(key.session.value)).accessToken
        val boundary = java.util.UUID.randomUUID().toString()
        val connection = uri.toURL().openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15000
            connection.readTimeout = 90000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            connection.setChunkedStreamingMode(16384)
            connection.outputStream.use { output ->
                output.write(("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"voice.ogg\"\r\n" +
                    "Content-Type: $mime\r\n\r\n").toByteArray())
                media.toFile().inputStream().use { it.copyTo(output) }
                output.write("\r\n--$boundary--\r\n".toByteArray())
            }
            check(connection.responseCode in 200..299)
            val response = connection.inputStream.bufferedReader().use { it.readText() }
            Json.parseToJsonElement(response).jsonObject.getValue("text").jsonPrimitive.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: error("Empty transcript")
        } finally {
            connection.disconnect()
        }
    }
}
