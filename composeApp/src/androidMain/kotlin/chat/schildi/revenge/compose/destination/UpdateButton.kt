package chat.schildi.revenge.compose.destination

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import chat.schildi.revenge.actions.fileProviderAuthority
import chat.schildi.revenge.compose.R
import chat.schildi.revenge.glue.platformVersionName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal actual fun UpdateButton() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var update by remember { mutableStateOf<AppUpdate?>(null) }
    var message by remember { mutableStateOf<Int?>(null) }
    var percent by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun runTask(task: suspend () -> Unit) {
        busy = true
        message = null
        scope.launch {
            try {
                task()
            } catch (e: CancellationException) {
                throw e
            } catch (_: InvalidChecksum) {
                message = R.string.update_hash
            } catch (_: Exception) {
                message = R.string.update_error
            } finally {
                busy = false
                percent = null
            }
        }
    }

    fun install() {
        val release = update ?: return
        runTask {
            percent = 0
            val apk = withContext(Dispatchers.IO) {
                release.download(context.cacheDir) { percent = it }
            }
            // Android checks the signature only against an installed app with the same package name.
            val apkPackage = context.packageManager.getPackageArchiveInfo(apk.path, 0)?.packageName
            if (apkPackage != context.packageName) {
                apk.delete()
                throw InvalidChecksum()
            }
            val uri = FileProvider.getUriForFile(context, context.fileProviderAuthority, apk)
            context.startActivity(Intent(Intent.ACTION_INSTALL_PACKAGE, uri).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
            open = false
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.packageManager.canRequestPackageInstalls()) install()
        else message = R.string.update_permission
    }
    val title = stringResource(R.string.update_check)
    TextButton(onClick = {
        open = true
        update = null
        runTask {
            update = withContext(Dispatchers.IO) { findUpdate(platformVersionName) }
            if (update == null) message = R.string.update_current
            else if (update?.hash == null) message = R.string.update_hash
        }
    }) { Text(title) }

    if (open) {
        val release = update
        val status = message
        AlertDialog(
            onDismissRequest = { if (!busy) open = false },
            title = { Text(release?.let { "NowMe ${it.version}" } ?: title) },
            text = {
                when {
                    status != null -> Text(stringResource(status))
                    percent != null -> Text("$percent%")
                    busy -> CircularProgressIndicator()
                    release != null -> Text(release.notes)
                }
            },
            confirmButton = {
                if (!busy && release?.hash != null && status == null) {
                    TextButton(onClick = {
                        if (context.packageManager.canRequestPackageInstalls()) {
                            install()
                        } else {
                            runTask {
                                permission.launch(Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:${context.packageName}"),
                                ))
                            }
                        }
                    }) { Text(stringResource(R.string.update_install)) }
                }
            },
            dismissButton = {
                if (!busy) {
                    TextButton(onClick = { open = false }) { Text(stringResource(android.R.string.ok)) }
                }
            },
        )
    }
}
