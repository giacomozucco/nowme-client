package chat.schildi.revenge.util.filepicker

import android.content.ContentResolver
import android.net.Uri
import android.app.AlertDialog
import androidx.activity.result.PickVisualMediaRequest
import chat.schildi.revenge.model.MAX_ATTACHMENTS
import chat.schildi.revenge.model.ATTACHMENT_LIMIT_MESSAGE
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import chat.schildi.revenge.RevengeApplication
import chat.schildi.revenge.WindowId
import chat.schildi.revenge.androidWindowManager
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

actual object FilePicker {
    actual suspend fun requestFilePicker(title: String, windowId: WindowId): Result<List<FilePickerResult>> {
        return try {
            val uris = withContext(Dispatchers.Main.immediate) {
                val activity = androidWindowManager.getActivity(windowId)
                    ?: error("The window is not attached to an Android activity")
                activity.filePickerLauncher.requestDocument(title)
            }
            check(uris.size <= MAX_ATTACHMENTS) { ATTACHMENT_LIMIT_MESSAGE }
            val files = mutableListOf<FilePickerResult>()
            try {
                for (uri in uris) files.add(copyUriToCache(uri).getOrThrow())
                Result.success(files)
            } catch (error: Throwable) {
                files.forEach { it.file.parentFile?.deleteRecursively() }
                throw error
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (throwable: Throwable) {
            Result.failure(throwable)
        }
    }

    internal suspend fun copyUriToCache(uri: Uri): Result<FilePickerResult> = withContext(Dispatchers.IO) {
        // Other apps can send any URI: file:// would be read with our own permissions, private files included.
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) {
            return@withContext Result.failure(IllegalArgumentException("Only content URIs can be imported"))
        }
        val application = RevengeApplication.instance
        val resolver = application.contentResolver
        val displayName = resolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameColumn >= 0 && cursor.moveToFirst()) cursor.getString(nameColumn) else null
        }
        val mimeType = resolver.getType(uri)
        val file = ComposerAttachmentCache.createImportFile(mimeType, displayName)

        try {
            val input = resolver.openInputStream(uri)
                ?: error("The selected document could not be opened")
            input.use { source ->
                file.outputStream().use(source::copyTo)
            }
            Result.success(
                FilePickerResult(
                    file = file,
                    mimeType = mimeType,
                    isAppOwned = true,
                )
            )
        } catch (throwable: Throwable) {
            file.parentFile?.deleteRecursively()
            Result.failure(throwable)
        }
    }
}

internal class AndroidFilePickerLauncher(private val activity: ComponentActivity) {
    private var pendingRequest: CancellableContinuation<List<Uri>>? = null
    private val launcher = activity.registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uri ->
        takePendingRequest()?.resume(uri)
    }

    private val media = activity.registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_ATTACHMENTS)
    ) { takePendingRequest()?.resume(it) }

    suspend fun requestDocument(title: String): List<Uri> = suspendCancellableCoroutine { continuation ->
        synchronized(this) {
            check(pendingRequest == null) { "An attachment picker is already open for this window" }
            pendingRequest = continuation
        }
        continuation.invokeOnCancellation {
            synchronized(this) {
                if (pendingRequest === continuation) pendingRequest = null
            }
        }
        fun launch(choice: Int) {
            try {
                if (choice == 0) {
                    media.launch(PickVisualMediaRequest.Builder()
                        .setMediaType(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                        .setOrderedSelection(true)
                        .build())
                } else {
                    launcher.launch("*/*")
                }
            } catch (error: Throwable) {
                takePendingRequest()?.resumeWith(Result.failure(error))
            }
        }
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setItems(arrayOf("Photos and videos", "Files")) { _, choice -> launch(choice) }
            .setOnCancelListener { takePendingRequest()?.resume(emptyList()) }
            .show()
    }

    fun close() {
        takePendingRequest()?.cancel(CancellationException("The attachment picker activity was destroyed"))
    }

    private fun takePendingRequest(): CancellableContinuation<List<Uri>>? = synchronized(this) {
        pendingRequest.also { pendingRequest = null }
    }
}
