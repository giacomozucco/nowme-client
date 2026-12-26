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
    val samples = mutableListOf<Float>()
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
    fun finish(send: Boolean) {
        val take = active ?: return
        active = null
        locked = false
        val released = elapsedRealtime()
        GlobalActionsScope.launch(recorderDispatcher) {
            val duration = released - take.start
            val recorder = take.recorder
            val stopped = runCatching { checkNotNull(recorder).stop() }.isSuccess
            recorder?.release()
            if (send && stopped && duration >= 350) {
                val levels = take.samples.chunked((take.samples.size + 99).coerceAtLeast(100) / 100).map { it.max() }
                withContext(Dispatchers.Main) {
                    model.sendVoice(take.file, duration, levels, draft) { toast(error) }
                }
            } else {
                take.file.delete()
                if (send && take.start != 0L) toast(hint)
            }
        }
    }
    DisposableEffect(model) { onDispose { finish(false) } }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) { finish(false) }
    val mic = android.Manifest.permission.RECORD_AUDIO
    val threshold = context.resources.displayMetrics.density * 64
    Icon(Icons.Default.Mic, hint, Modifier.size(48.dp).pointerInteropFilter { event ->
        if (!locked) when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (context.checkSelfPermission(mic) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    permission.launch(mic)
                } else try {
                    val take = Recording(File.createTempFile("voice", ".ogg", context.cacheDir))
                    active = take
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
                if (event.rawX < it.x - threshold) finish(false)
                else if (event.rawY < it.y - threshold) locked = true
            }
            MotionEvent.ACTION_UP -> finish(true)
            MotionEvent.ACTION_CANCEL -> finish(false)
        }
        true
    }.padding(12.dp))
    active?.let { take ->
        var seconds by remember(take) { mutableStateOf(0L) }
        var bars by remember(take) { mutableStateOf("") }
        LaunchedEffect(take) {
            while (active === take) {
                val level = withContext(recorderDispatcher) {
                    runCatching { take.recorder?.maxAmplitude ?: 0 }.getOrDefault(0) / 32768f
                }
                if (active !== take || take.start == 0L) break
                take.samples.add(level)
                bars = "▮".repeat(1 + (level * 10).toInt())
                seconds = (elapsedRealtime() - take.start) / 1000
                kotlinx.coroutines.delay(100)
            }
        }
        Popup(alignment = androidx.compose.ui.Alignment.BottomEnd, onDismissRequest = { finish(false) }) {
            Surface(tonalElevation = 8.dp) {
                Column(Modifier.padding(12.dp)) {
                    Text("● ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}  $bars")
                    if (locked) Row {
                        TextButton({ finish(false) }) { Text(androidx.compose.ui.res.stringResource(android.R.string.cancel)) }
                        TextButton({ finish(true) }) { Text(stringResource(Res.string.action_send)) }
                    } else Text(hint)
                }
            }
        }
    }
}
