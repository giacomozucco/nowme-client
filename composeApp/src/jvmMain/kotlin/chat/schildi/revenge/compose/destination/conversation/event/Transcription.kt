package chat.schildi.revenge.compose.destination.conversation.event

import chat.schildi.revenge.preferences.voiceAuthorization
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import chat.schildi.revenge.preferences.value
import chat.schildi.revenge.model.mediaShape
import kotlinx.coroutines.sync.withPermit
import androidx.compose.runtime.*
import chat.schildi.lib.preferences.ScPrefs
import chat.schildi.revenge.GlobalActionsScope
import chat.schildi.revenge.UiState
import chat.schildi.revenge.actions.ActionResult
import chat.schildi.revenge.compose.components.ContextMenuCallbackEntry
import chat.schildi.revenge.compose.components.LocalSessionId
import chat.schildi.revenge.preferences.voiceServer
import chat.schildi.revenge.preferences.checkServer
import chat.schildi.revenge.preferences.withVoiceServer
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.media.toFile
import io.element.android.libraries.matrix.api.timeline.item.event.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*
import chat.schildi.revenge.config.ScAppDirs
import java.io.File
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import chat.schildi.resources.toStringHolder

private data class Key(val session: SessionId, val event: String)
private sealed interface State {

    data object Loading : State
    data object Failed : State
    data class Done(val text: String, val alternative: String? = null, val english: Boolean = false) : State
}

private data class Request(val endpoint: String, val voice: MessageTypeWithAttachment)
private val permits = kotlinx.coroutines.sync.Semaphore(2)

private object transcripts {
    val hidden = mutableStateMapOf<Key, Boolean>()
    private val values = mutableStateMapOf<Key, State>()
    private val order = LinkedHashMap<Key, Unit>(256, 0.75f, true)
    val jobs = mutableMapOf<Key, Job>()
    operator fun get(key: Key): State? {
        order[key]
        return values[key]
    }
    operator fun set(key: Key, state: State) {
        order[key] = Unit
        values[key] = state
        if (order.size > 200) remove(order.keys.first())
    }
    fun remove(key: Key) {
        jobs.remove(key)?.cancel()
        hidden.remove(key)
        order.remove(key)
        values.remove(key)
    }
    fun retain(ids: List<SessionId>) {
        (order.keys + jobs.keys).filter { it.session !in ids }.forEach(::remove)
    }
}

private fun directory(session: SessionId) =
    java.util.UUID.nameUUIDFromBytes(session.value.toByteArray()).toString()

private fun root() = File(ScAppDirs.getUserCacheDir(), "transcripts")

internal suspend fun retainTranscripts(ids: List<SessionId>) {
    chat.schildi.revenge.preferences.retainVoiceAuthorizations(ids)
    withContext(Dispatchers.IO) { chat.schildi.revenge.model.conversation.UnsentVoices.retain(ids) }
    withContext(Dispatchers.Main) { transcripts.retain(ids); chat.schildi.revenge.Playback.retain(ids) }
    withContext(Dispatchers.IO) {
        val keep = ids.map(::directory)
        synchronized(transcripts) {
            // Legacy flat files have no recoverable session identifier.
            root().listFiles()?.filter { it.name !in keep }?.forEach { it.deleteRecursively() }
        }
    }
}

internal suspend fun forgetTranscripts(session: SessionId, events: List<String>) {
    if (events.isEmpty()) return
    val keys = events.map { Key(session, it) }
    withContext(Dispatchers.Main) { keys.forEach(transcripts::remove) }
    withContext(Dispatchers.IO) {
        synchronized(transcripts) { keys.forEach { it.cacheFile().delete() } }
    }
}

private fun java.io.InputStream.readResponse(): String = use {
    val bytes = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        require(bytes.size() + count <= 1_048_576)
        bytes.write(buffer, 0, count)
    }
    bytes.toString("UTF-8")
}

@Composable
internal fun transcriptionEntry(session: SessionId, event: String, type: MessageType?): ContextMenuCallbackEntry? {
    val voice = type as? MessageTypeWithAttachment ?: return null
    val endpoint = voiceServer(session.value)
    val key = Key(session, event)
    if (endpoint.isEmpty() || !voice.mediaShape().transcribable) return null
    return ContextMenuCallbackEntry(Res.string.voice_transcribe.toStringHolder(), action = {
        withContext(Dispatchers.Main) {
            transcripts.hidden.remove(key)
            if (transcripts[key] == null || transcripts[key] == State.Failed) {
                start(key, Request("$endpoint/trascrivi", voice))
            }
        }
        ActionResult.Success()
    })
}

@Composable
internal fun Transcript(event: String, voice: MessageTypeWithAttachment, own: Boolean) {
    val key = Key(LocalSessionId.current ?: return, event)
    val endpoint = voiceServer(key.session.value)
    val auto = ScPrefs.AUTO_TRANSCRIBE.value() && !own && voice.mediaShape().voice
    val state = transcripts[key]
    val request = Request("$endpoint/trascrivi", voice)
    var visible by remember(key) { mutableStateOf(false) }
    var checked by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        if (transcripts[key] != null || key in transcripts.jobs) return@LaunchedEffect
        val job = currentCoroutineContext().job
        transcripts.jobs[key] = job
        try {
            val cached = withContext(Dispatchers.IO) { cachedTranscript(key) }
            if (cached != null && transcripts[key] == null) transcripts[key] = cached
            checked = true
        } finally {
            transcripts.jobs.remove(key, job)
        }
    }
    LaunchedEffect(key, auto, endpoint, visible, checked) {
        if (!checked || !auto || !visible || endpoint.isEmpty()) return@LaunchedEffect
        delay(300)
        if (transcripts[key] == null && key !in transcripts.jobs) {
            start(key, request, this)
        }
    }
    if (endpoint.isEmpty() && state == null) return
    val hidden = transcripts.hidden[key] == true
    // The "Aa" action lives in the selection bar (next to read aloud); here only a thin visibility probe
    // for automatic transcription, so the voice bubble keeps its shape.
    androidx.compose.foundation.layout.Spacer(
        Modifier.fillMaxWidth().height(1.dp).onGloballyPositioned {
            visible = !it.boundsInWindow().isEmpty
        }
    )
    if (hidden) return
    when (state) {
        null -> Unit
        State.Loading -> LinearProgressIndicator()
        State.Failed -> {
            Text(stringResource(Res.string.voice_failure))
            TextButton({ start(key, request) }, enabled = endpoint.isNotEmpty()) {
                Text(stringResource(Res.string.voice_retry))
            }
        }
        is State.Done -> {
            Text(state.text)
            state.alternative?.let { other ->
                var expanded by remember(key) { mutableStateOf(false) }
                val language = if (state.english) Res.string.voice_en else Res.string.voice_it
                TextButton({ expanded = !expanded }) {
                    Text(stringResource(language, if (expanded) other else "…"), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

internal suspend fun disconnectOnCancellation(disconnect: () -> Unit): Job {
    val sender = currentCoroutineContext().job
    return CoroutineScope(currentCoroutineContext()).launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            if (!sender.isActive) disconnect()
        }
    }
}

private suspend fun transcribe(key: Key, request: Request, owner: Job): State.Done {
    val uri = URI(request.endpoint)
    require(uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.fragment == null && uri.query == null)
    val loader = checkNotNull(UiState.currentClientFor(key.session)).matrixMediaLoader
    val mime = when (val type = request.voice) {
        is VoiceMessageType -> type.info?.mimetype
        is AudioMessageType -> type.info?.mimetype
        is VideoMessageType -> type.info?.mimetype
        else -> null
    }?.takeIf { it.matches(Regex("(audio|video)/[a-zA-Z0-9.+-]+")) } ?: "audio/ogg"
    return loader.downloadMediaFile(
        source = request.voice.source, mimeType = mime, filename = null, useCache = false,
    ).getOrThrow().use { media ->
        val boundary = java.util.UUID.randomUUID().toString()
        val connection = uri.toURL().openConnection() as HttpsURLConnection
        val base = request.endpoint.removeSuffix("/trascrivi")
        val authorization = voiceAuthorization(key.session, base)
        val sender = currentCoroutineContext().job
        val watcher = disconnectOnCancellation { connection.disconnect() }
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15000
            connection.readTimeout = 120000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Authorization", authorization)
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            connection.setChunkedStreamingMode(16384)
            connection.checkServer(key.session.value, base)
            connection.outputStream.use { output ->
                output.write(("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"voice.ogg\"\r\n" +
                    "Content-Type: $mime\r\n\r\n").toByteArray())
                media.toFile().inputStream().use { it.copyTo(output) }
                output.write("\r\n--$boundary--\r\n".toByteArray())
            }
            if (connection.responseCode == 401) chat.schildi.revenge.preferences.forgetVoiceAuthorization(key.session)
            check(connection.responseCode in 200..299)
            val response = connection.inputStream.readResponse()
            parseTranscript(response).also {
                synchronized(transcripts) {
                    owner.ensureActive()
                    sender.ensureActive()
                    saveTranscript(key, response)
                }
            }
        } finally {
            watcher.cancel()
            connection.disconnect()
        }
    }
}

private fun start(key: Key, state: Request, scope: CoroutineScope = GlobalActionsScope) {
    transcripts[key] = State.Loading
    transcripts.jobs.remove(key)?.cancel()
    scope.launch(Dispatchers.Main, start = CoroutineStart.UNDISPATCHED) {
        val requestJob = currentCoroutineContext().job
        transcripts.jobs[key] = requestJob
        try {
            permits.withPermit {
                withVoiceServer(key.session.value, state.endpoint.removeSuffix("/trascrivi")) {
                    val owner = currentCoroutineContext().job
                    val task = GlobalActionsScope.async(Dispatchers.IO) {
                        if (scope === GlobalActionsScope) cachedTranscript(key) ?: transcribe(key, state, owner)
                        else transcribe(key, state, owner)
                    }
                    try {
                        transcripts[key] = withTimeoutOrNull(120_000) { task.await() } ?: State.Failed
                    } finally {
                        task.cancel()
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            if (transcripts.jobs[key] === currentCoroutineContext().job) transcripts.remove(key)
            throw cancelled
        } catch (failure: Exception) {
            ensureActive()
            transcripts[key] = State.Failed
        } finally {
            transcripts.jobs.remove(key, currentCoroutineContext().job)
        }
    }
}

private fun parseTranscript(response: String): State.Done {
    val json = Json.parseToJsonElement(response).jsonObject
    val text = json.getValue("text").jsonPrimitive.contentOrNull?.takeIf { it.isNotBlank() }
        ?: error("Empty transcript")
    val primary = State.Done(text)
    val itReading = json["it"] as? JsonObject ?: return primary
    val enReading = json["en"] as? JsonObject ?: return primary
    fun JsonObject.reading() = get("text")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    val italian = itReading.reading() ?: return primary
    val english = enReading.reading() ?: return primary
    val detected = json["detected_language"]?.jsonPrimitive?.contentOrNull
    val pIt = itReading["avg_p"]?.jsonPrimitive?.doubleOrNull
    val pEn = enReading["avg_p"]?.jsonPrimitive?.doubleOrNull
    if (detected in listOf("it", "en") &&
        (pIt == null || pEn == null || kotlin.math.abs(pIt - pEn) > 0.1)) return primary

    fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter(String::isNotEmpty).toSet()
    val a = words(italian)
    val b = words(english)
    if (a.intersect(b).size * 2 >= a.union(b).size) return primary
    val showEnglish = when (text.trim()) {
        italian -> true
        english -> false
        else -> detected != "en"
    }
    return State.Done(text, if (showEnglish) english else italian, showEnglish)
}

private fun Key.cacheFile(): File {
    val name = java.util.UUID.nameUUIDFromBytes("${session.value}\u0000$event".toByteArray())
    return File(File(root(), directory(session)), "$name.json")
}

private fun cachedTranscript(key: Key) = runCatching {
    key.cacheFile().takeIf { it.isFile }?.let { parseTranscript(it.inputStream().readResponse()) }
}.getOrNull()

@Synchronized
private fun saveTranscript(key: Key, response: String) {
    runCatching {
        val file = key.cacheFile()
        val dir = checkNotNull(file.parentFile)
        dir.mkdirs()
        val existing = checkNotNull(dir.listFiles()).filter { it.extension == "json" && it != file }
        existing.sortedByDescending { it.lastModified() }.drop(499).forEach { check(it.delete()) }
        file.writeText(response)
    }
}

/** "Aa" in the selection bar: transcribe the selected voice message, or show/hide its transcript. */
internal enum class TranscriptAction { START, SHOW, TOGGLE }

internal fun transcriptAction(single: Boolean, availableOrPending: Boolean, configured: Boolean) = when {
    availableOrPending && single -> TranscriptAction.TOGGLE
    availableOrPending -> TranscriptAction.SHOW
    configured -> TranscriptAction.START
    else -> null
}

@Composable
internal fun transcribeAction(session: SessionId, items: List<EventTimelineItem>): (() -> Unit)? {
    val endpoint = voiceServer(session.value)
    val voices = items.mapNotNull { item ->
        val key = Key(session, item.eventId?.value ?: return@mapNotNull null)
        val voice = (item.content as? MessageContent)?.type as? MessageTypeWithAttachment
            ?: return@mapNotNull null
        if (!voice.mediaShape().transcribable || (endpoint.isEmpty() && transcripts[key] == null))
            return@mapNotNull null
        key to voice
    }
    if (voices.isEmpty()) return null
    return {
        for ((key, voice) in voices) {
            val state = transcripts[key]
            when (transcriptAction(items.size == 1, state is State.Done || state == State.Loading, endpoint.isNotEmpty())) {
                TranscriptAction.TOGGLE -> transcripts.hidden[key] = transcripts.hidden[key] != true
                TranscriptAction.SHOW -> transcripts.hidden.remove(key)
                TranscriptAction.START -> {
                    transcripts.hidden.remove(key)
                    start(key, Request("$endpoint/trascrivi", voice))
                }
                null -> Unit
            }
        }
    }
}
