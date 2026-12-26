package chat.schildi.revenge.compose.destination.conversation.event

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.Res
import shire.res.generated.resources.speech_failed
import shire.res.generated.resources.speech_warn
import shire.res.generated.resources.read_aloud
import android.media.MediaPlayer
import android.media.MediaDataSource
import chat.schildi.lib.preferences.ScPrefs
import chat.schildi.revenge.GlobalActionsScope
import chat.schildi.revenge.UiState
import chat.schildi.revenge.compose.components.speechFallback
import chat.schildi.revenge.preferences.voiceServer
import chat.schildi.revenge.preferences.checkServer
import chat.schildi.revenge.preferences.withVoiceServer
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.net.URI
import javax.net.ssl.HttpsURLConnection

@Composable
internal actual fun rememberSpeech(session: SessionId): ((String) -> Unit)? {
    val context = LocalContext.current
    val error = stringResource(Res.string.speech_failed)
    val base = voiceServer(session.value)
    val warning = stringResource(Res.string.speech_warn)
    val read = stringResource(Res.string.read_aloud)
    return { text ->
        if (!Speech.stop(text, session)) {
            fun start() = Speech.start(context.applicationContext, session, base, text, error)
            if (base.isEmpty() || base == ScPrefs.DEFAULT_VOICE_SERVER) start()
            else android.app.AlertDialog.Builder(context)
                .setMessage("$warning\n\n$base/leggi")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(read) { _, _ -> start() }
                .show()
        }
    }
}

private object Speech {
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var current: String? = null
    private var pending = false
    private val italian = Regex("""(?iu)\b(ciao|grazie|buongiorno|buonasera|come|stai|che|sono|sei|per|una|il|gli|della|non|questo|anche|oggi|domani|bene|nel|con|del|ciao|mi|ti|ci|alla|ho|hai|quando|dove|perché)\b|[àèìòù]""")

    private var playback: Job? = null
    private var owner: SessionId? = null

    fun stop(text: String, session: SessionId): Boolean {
        val same = owner == session && current == text &&
            (pending || playback?.isActive == true || engine?.isSpeaking == true)
        playback?.cancel()
        playback = null
        engine?.stop()
        engine?.shutdown()
        engine = null
        current = null
        pending = false
        return same
    }

    fun start(context: Context, session: SessionId, base: String, text: String, error: String) {
        stop(text, session)
        owner = session
        current = text
        val language = if (italian.containsMatchIn(text)) "it" else "en"
        playback = GlobalActionsScope.launch(Dispatchers.Main) {
            val parts = sentences(text).filterNot { it.isBlank() }
            var index = 0
            if (base.isNotEmpty()) {
                try {
                    withVoiceServer(session.value, base) { coroutineScope {
                        fun fetch(part: String) = async { download(session, base, part, language) }
                        var next = fetch(parts.first())
                        while (index < parts.size) {
                            val bytes = next.await()
                            if (index < parts.lastIndex) next = fetch(parts[index + 1])
                            play(bytes)
                            index++
                        }
                    } }
                    return@launch
                } catch (failure: Exception) {
                    ensureActive()
                    speechFallback.tryEmit(Unit)
                }
            }
            offline(context, parts.drop(index).joinToString(""), language, error)
        }
    }

    private fun offline(context: Context, text: String, language: String, error: String) {
        pending = true
        lateinit var reader: TextToSpeech
        reader = TextToSpeech(context) { status ->
            main.post init@{
                if (engine !== reader) return@init
                pending = false
                val voice = if (status == TextToSpeech.SUCCESS) reader.voices?.firstOrNull {
                    it.locale.language == language && !it.isNetworkConnectionRequired &&
                        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
                } else null
                val parts = text.chunked(TextToSpeech.getMaxSpeechInputLength() - 1)
                fun complete(failed: Boolean) {
                    main.post {
                        if (engine === reader) {
                            reader.shutdown()
                            engine = null
                            current = null
                            if (failed) Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                        }
                    }
                }
                val listener = object : android.speech.tts.UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == parts.lastIndex.toString()) complete(false)
                    }
                    override fun onError(utteranceId: String?) = complete(true)
                }
                if (parts.isEmpty() || reader.setOnUtteranceProgressListener(listener) != TextToSpeech.SUCCESS ||
                    voice == null || reader.setVoice(voice) != TextToSpeech.SUCCESS ||
                    parts.withIndex().any { (index, part) ->
                        reader.speak(part, TextToSpeech.QUEUE_ADD, null, index.toString()) == TextToSpeech.ERROR
                    }) {
                    reader.shutdown()
                    engine = null
                    current = null
                    Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                }
            }
        }
        engine = reader
    }
}

private fun sentences(text: String): List<String> = buildList {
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

private suspend fun download(session: SessionId, base: String, text: String, language: String): ByteArray {
    val uri = URI("$base/leggi")
    require(uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.query == null && uri.fragment == null)
    val connection = uri.toURL().openConnection() as HttpsURLConnection
    // Blocking URLConnection reads may outlive cancellation. Bound the caller's wait independently.
    val request = GlobalActionsScope.async(Dispatchers.IO) {
        try {
            val token = checkNotNull(UiState.appGraph.sessionStore.getSession(session.value)).accessToken
            ensureActive()
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15000
            connection.readTimeout = 15000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Content-Type", "application/json")
            val body = buildJsonObject {
                put("text", text)
                put("voice", language)
            }.toString().toByteArray()
            connection.setFixedLengthStreamingMode(body.size)
            connection.checkServer(session.value, base)
            connection.outputStream.use { it.write(body) }
            check(connection.responseCode in 200..299)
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
        return withTimeout(15000) { request.await() }
    } finally {
        request.cancel()
        if (!request.isCompleted) GlobalActionsScope.launch(Dispatchers.IO) { connection.disconnect() }
    }
}

private suspend fun play(bytes: ByteArray) {
    val player = MediaPlayer()
    try {
        player.setDataSource(object : MediaDataSource() {
            override fun getSize() = bytes.size.toLong()
            override fun close() = Unit
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                if (position !in 0L until getSize()) return -1
                val from = position.toInt()
                val count = minOf(size, bytes.size - from)
                bytes.copyInto(buffer, offset, from, from + count)
                return count
            }
        })
        val done = CompletableDeferred<Unit>()
        player.setOnErrorListener { _, _, _ ->
            done.completeExceptionally(java.io.IOException())
            true
        }
        player.setOnPreparedListener {
            runCatching { it.start() }.onFailure { cause -> done.completeExceptionally(cause) }
        }
        player.setOnCompletionListener { done.complete(Unit) }
        player.prepareAsync()
        done.await()
    } finally {
        player.release()
    }
}
