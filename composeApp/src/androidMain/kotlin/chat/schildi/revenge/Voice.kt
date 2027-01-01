package chat.schildi.revenge.compose.composer

import androidx.compose.runtime.*
import chat.schildi.revenge.GlobalActionsScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import chat.schildi.revenge.model.DraftValue
import chat.schildi.revenge.model.conversation.ConversationViewModel
import android.media.MediaRecorder
import android.os.SystemClock.elapsedRealtime
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import java.io.File
import org.jetbrains.compose.resources.stringResource
import shire.res.generated.resources.*

internal actual val voiceAvailable = android.os.Build.VERSION.SDK_INT >= 29

private val recorderDispatcher = java.util.concurrent.Executors.newSingleThreadExecutor { task ->
    Thread(task, "VoiceRecorder").apply { isDaemon = true }
}.asCoroutineDispatcher()

private class Recording(val file: File) {
    var recorder: MediaRecorder? = null
    var start = 0L
    var x = 0f
    var y = 0f
    // Added on the main thread, read on the recorder thread
    val samples = java.util.concurrent.CopyOnWriteArrayList<Float>()
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal actual fun VoiceButton(model: ConversationViewModel, draft: DraftValue) {
    val context = LocalContext.current.applicationContext
    val error = stringResource(Res.string.voice_error)
    val denied = stringResource(Res.string.voice_permission)
    val hint = stringResource(Res.string.voice_hold)
    fun toast(message: String) {
        android.os.Handler(context.mainLooper).post { Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        toast(if (it) hint else denied)
    }
    var active by remember(model) { mutableStateOf<Recording?>(null) }
    var locked by remember(model) { mutableStateOf(false) }
    // keep: the recording was interrupted, so leave it above the composer instead of throwing it away
    fun finish(send: Boolean, keep: Boolean = false) {
        val take = active ?: return
        active = null
        model.recordingVoice.value = false
        locked = false
        val released = elapsedRealtime()
        GlobalActionsScope.launch(recorderDispatcher) {
            val duration = released - take.start
            val recorder = take.recorder
            val stopped = runCatching { checkNotNull(recorder).stop() }.isSuccess
            recorder?.release()
            if (stopped && (send && duration >= 350 || keep && duration >= 1000)) {
                // A failed repair must never cost the recording
                runCatching { chat.schildi.revenge.util.repairOggOpus(take.file) }
                val levels = take.samples.chunked((take.samples.size + 99).coerceAtLeast(100) / 100).map { it.max() }
                withContext(Dispatchers.Main) {
                    if (send) model.sendVoice(take.file, duration, levels, draft) { toast(error) }
                    else model.keepVoice(take.file, duration, levels, draft)
                }
            } else {
                take.file.delete()
                if (send && take.start != 0L) toast(hint)
            }
        }
    }
    DisposableEffect(model) { onDispose { finish(false) } }
    // 28/12: un pollice fermo non conta come attivita, quindi su un vocale lungo lo schermo si spegneva,
    // l'app andava in pausa (ON_PAUSE) e la registrazione veniva buttata. Schermo acceso finche si registra.
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(active != null) {
        view.keepScreenOn = active != null
        onDispose { view.keepScreenOn = false }
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) { finish(send = false, keep = true) }
    val mic = android.Manifest.permission.RECORD_AUDIO
    // 28/12 (Giacomo 75543): i vocali lunghi tenuti premuti si annullavano da soli. Il pollice che scivola a sinistra
    // di poco (64 dp) annullava, e un ACTION_CANCEL di sistema (genitore che intercetta) buttava la registrazione.
    // Ora: annulla solo uno scorrimento deciso e orizzontale (140 dp), il genitore non puo intercettare, e un
    // ACTION_CANCEL dopo il primo secondo blocca la registrazione invece di buttarla.
    val density = context.resources.displayMetrics.density
    val cancelDistance = density * 140
    val lockDistance = density * 64
    val disallow = remember { androidx.compose.ui.input.pointer.RequestDisallowInterceptTouchEvent() }
    Icon(Icons.Default.Mic, hint, Modifier.size(48.dp).pointerInteropFilter(disallow) { event ->
        if (!locked) when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                disallow(true)
                if (context.checkSelfPermission(mic) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    permission.launch(mic)
                } else try {
                    val take = Recording(File.createTempFile("voice", ".ogg", context.cacheDir))
                    active = take
                    model.recordingVoice.value = true
                    take.x = event.rawX
                    take.y = event.rawY
                    GlobalActionsScope.launch(recorderDispatcher) {
                        try {
                            MediaRecorder().also { take.recorder = it }.apply {
                                setAudioSource(MediaRecorder.AudioSource.MIC)
                                setOutputFormat(MediaRecorder.OutputFormat.OGG)
                                setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
                                setAudioChannels(1)
                                setAudioSamplingRate(48000)
                                setAudioEncodingBitRate(32000)
                                setOutputFile(take.file)
                                prepare()
                                start()
                            }
                            take.start = elapsedRealtime()
                        } catch (failure: Exception) {
                            withContext(Dispatchers.Main) {
                                if (active === take) finish(false)
                                toast(error)
                            }
                        }
                    }
                } catch (failure: Exception) {
                    finish(false)
                    toast(error)
                }
            }
            MotionEvent.ACTION_MOVE -> active?.let {
                val left = it.x - event.rawX
                val up = it.y - event.rawY
                if (left > cancelDistance && left > 2 * kotlin.math.abs(up)) {
                    android.util.Log.i("NowMeVoice", "cancelled: slide to the left")
                    finish(false)
                } else if (up > lockDistance && up > kotlin.math.abs(left)) locked = true
            }
            MotionEvent.ACTION_UP -> finish(true)
            MotionEvent.ACTION_CANCEL -> active?.let {
                if (it.start != 0L && elapsedRealtime() - it.start >= 1000) {
                    android.util.Log.i("NowMeVoice", "System ACTION_CANCEL: recording locked, not discarded")
                    locked = true
                } else finish(false)
            }
        }
        true
    }.padding(12.dp))
    active?.let { take ->
        var seconds by remember(take) { mutableStateOf(0L) }
        var level by remember(take) { mutableStateOf(0f) }
        LaunchedEffect(take) {
            while (active === take) {
                val sample = withContext(recorderDispatcher) {
                    runCatching { take.recorder?.maxAmplitude ?: 0 }.getOrDefault(0) / 32768f
                }
                if (active !== take || take.start == 0L) break
                take.samples.add(sample)
                level = sample
                seconds = (elapsedRealtime() - take.start) / 1000
                kotlinx.coroutines.delay(100)
            }
        }
        // 28/12 (Giacomo 75537): riquadro di misura fissa e livello in uno spazio fisso, cosi i tasti non si muovono
        // col volume; da bloccato, invio grande nell'angolo in basso a destra (dove era il pollice), annulla piccolo a sinistra
        val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
        LaunchedEffect(locked) {
            if (locked) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        }
        Popup(
            alignment = androidx.compose.ui.Alignment.BottomEnd,
            onDismissRequest = { finish(false) },
            properties = androidx.compose.ui.window.PopupProperties(dismissOnClickOutside = false),
        ) {
            Surface(tonalElevation = 8.dp, shape = MaterialTheme.shapes.large) {
                Column(Modifier.width(300.dp).padding(16.dp)) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("● ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}", Modifier.width(72.dp))
                        LinearProgressIndicator(
                            progress = { (level * 1.5f).coerceIn(0f, 1f) },
                            modifier = Modifier.weight(1f).height(8.dp),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    if (locked) Row(Modifier.fillMaxWidth().height(80.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        TextButton({ finish(false) }) { Text(androidx.compose.ui.res.stringResource(android.R.string.cancel)) }
                        Spacer(Modifier.weight(1f))
                        FilledIconButton({ finish(true) }, Modifier.size(80.dp)) {
                            Icon(Icons.AutoMirrored.Default.Send, stringResource(Res.string.action_send), Modifier.size(40.dp))
                        }
                    } else Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = androidx.compose.ui.Alignment.CenterStart) {
                        Text(hint)
                    }
                }
            }
        }
    }
}
