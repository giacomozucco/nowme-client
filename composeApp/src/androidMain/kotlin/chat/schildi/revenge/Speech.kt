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

@Composable
internal actual fun rememberSpeech(): ((String) -> Unit)? {
    val context = LocalContext.current.applicationContext
    val error = stringResource(Res.string.speech_failed)
    return { Speech.toggle(context, it, error) }
}

private object Speech {
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var current: String? = null
    private var pending = false
    private val italian = Regex("""(?iu)\b(ciao|grazie|buongiorno|buonasera|come|stai|che|sono|sei|per|una|il|gli|della|non|questo|anche|oggi|domani|bene|nel|con|del|ciao|mi|ti|ci|alla|ho|hai|quando|dove|perché)\b|[àèìòù]""")

    fun toggle(context: Context, text: String, error: String) {
        main.post {
            val stop = current == text && (pending || engine?.isSpeaking == true)
            engine?.stop()
            engine?.shutdown()
            engine = null
            current = null
            pending = false
            if (stop) return@post
            current = text
            pending = true
            lateinit var reader: TextToSpeech
            reader = TextToSpeech(context) { status ->
                main.post init@{
                    if (engine !== reader) return@init
                    pending = false
                    val language = if (italian.containsMatchIn(text)) "it" else "en"
                    val voice = if (status == TextToSpeech.SUCCESS) reader.voices?.firstOrNull {
                        it.locale.language == language && !it.isNetworkConnectionRequired &&
                            TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
                    } else null
                    if (voice == null || reader.setVoice(voice) != TextToSpeech.SUCCESS ||
                        text.chunked(TextToSpeech.getMaxSpeechInputLength() - 1).any {
                            reader.speak(it, TextToSpeech.QUEUE_ADD, null, java.util.UUID.randomUUID().toString()) == TextToSpeech.ERROR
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
}
