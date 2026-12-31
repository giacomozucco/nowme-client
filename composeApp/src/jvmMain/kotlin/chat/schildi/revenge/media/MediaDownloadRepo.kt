package chat.schildi.revenge.media

import chat.schildi.revenge.UiState
import co.touchlab.kermit.Logger
import io.element.android.libraries.matrix.api.core.ProgressCallback
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.media.MatrixMediaLoader
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.media.toFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

interface MediaDownloadResultListener {
    suspend fun onDownloadResult(result: Result<File>)
}

abstract class KeyedMediaDownloadResultListener(
    val listenerId: Any,
) : MediaDownloadResultListener {
    override fun equals(other: Any?): Boolean = (other as? KeyedMediaDownloadResultListener)?.listenerId == listenerId
    override fun hashCode() = listenerId.hashCode()
}

data class ScopedMediaKey(
    val sessionId: SessionId,
    val url: String,
)

private data class JobInfo(
    val listeners: List<MediaDownloadResultListener>,
)

object MediaDownloadRepo {
    private val log = Logger.withTag("MediaDownloadRepo")

    private val percentages = MutableStateFlow(emptyMap<ScopedMediaKey, Int>())
    internal val downloadPercentages = percentages.asStateFlow()

    private val jobQueueLock = Mutex()

    private val jobs = ConcurrentHashMap<ScopedMediaKey, JobInfo>()

    /**
     * If another listener with [actionKey] is already registered, will exit early and not be added again.
     * The callback function may still be called early if the file already exists or download will not be successful,
     * so if you add the same listener multiple times, you may still get multiple callback invocations.
     */
    suspend fun requestAttachmentDownload(
        sessionId: SessionId,
        roomId: RoomId,
        sourceTimestamp: Long,
        mediaSource: MediaSource,
        mimeType: String?,
        filename: String?,
        actionKey: Any,
        onResult: suspend (Result<File>) -> Unit,
    ) = requestAttachmentDownload(
        sessionId = sessionId,
        roomId = roomId,
        sourceTimestamp = sourceTimestamp,
        mediaSource = mediaSource,
        mimeType = mimeType,
        filename = filename,
        listener = object : KeyedMediaDownloadResultListener(actionKey) {
            override suspend fun onDownloadResult(result: Result<File>) = onResult(result)

        }
    )

    suspend fun requestAttachmentDownload(
        sessionId: SessionId,
        roomId: RoomId?,
        sourceTimestamp: Long,
        mediaSource: MediaSource,
        mimeType: String?,
        filename: String?,
        mediaLoader: MatrixMediaLoader? = UiState.currentClientFor(sessionId)?.matrixMediaLoader,
    ): Result<File> {
        val resultState = MutableStateFlow<Result<File>?>(null)
        requestAttachmentDownload(
            sessionId = sessionId,
            roomId = roomId,
            sourceTimestamp = sourceTimestamp,
            mediaSource = mediaSource,
            mimeType = mimeType,
            filename = filename,
            mediaLoader = mediaLoader,
            listener = object : MediaDownloadResultListener {
                override suspend fun onDownloadResult(result: Result<File>) = resultState.emit(result)

            }
        )
        return resultState.filterNotNull().first()
    }

    suspend fun requestAttachmentDownload(
        sessionId: SessionId,
        roomId: RoomId?,
        sourceTimestamp: Long,
        mediaSource: MediaSource,
        mimeType: String?,
        filename: String?,
        mediaLoader: MatrixMediaLoader? = UiState.currentClientFor(sessionId)?.matrixMediaLoader,
        listener: MediaDownloadResultListener,
    ) = withContext(Dispatchers.IO) {
        val file = MediaPersistencePaths.getPersistentAttachmentFile(
            sessionId,
            roomId,
            sourceTimestamp,
            mediaSource.safeUrl,
            filename,
        )
        val key = ScopedMediaKey(sessionId, mediaSource.safeUrl)
        val immediate = jobQueueLock.withLock {
            // A fallback copy may already have created the destination.
            val jobInfo = jobs[key]
            if (jobInfo == null) {
                if (file.exists()) return@withLock Result.success(file)
                if (mediaLoader == null) return@withLock Result.failure<File>(IOException("Client not ready"))
                jobs[key] = JobInfo(
                    listeners = listOf(listener),
                )
                kickDownload(key, mediaLoader, mediaSource, mimeType, filename, file)
            } else {
                jobs[key] = jobInfo.copy(
                    listeners = (jobInfo.listeners + listener).distinct(),
                )
            }
            null
        }
        if (immediate != null) listener.onDownloadResult(immediate)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun CoroutineScope.kickDownload(
        key: ScopedMediaKey,
        mediaLoader: MatrixMediaLoader,
        mediaSource: MediaSource,
        mimeType: String?,
        filename: String?,
        outFile: File,
    ) {
        // Always enter the cleanup block, even if the initiating view disappears before dispatch.
        launch(Dispatchers.IO, start = CoroutineStart.ATOMIC) {
            var result: Result<File>
            var listeners: List<MediaDownloadResultListener>
            try {
                val downloadResult = mediaLoader.downloadMediaFile(
                    source = mediaSource,
                    mimeType = mimeType,
                    filename = filename,
                    progressCallback = object : ProgressCallback {
                        override fun onProgress(current: Long, total: Long) {
                            if (current <= 0 || total <= 0) return
                            val percent = (100.0 * current / total).toInt().coerceIn(0, 100)
                            if (percentages.value[key] != percent) {
                                percentages.update { it + (key to percent) }
                            }
                        }
                    },
                    useCache = mimeType == null || mimeType.startsWith("image/"),
                )
                result = if (downloadResult.isFailure) {
                    Result.failure(downloadResult.exceptionOrNull()!!)
                } else {
                    var exception = IOException("Failed to persist download")
                    try {
                        val download = downloadResult.getOrNull()!!
                        val persistSuccess = download.use {
                            // Try persisting via Rust SDK, which just renames the file - won't work across filesystems
                            if (it.persist(outFile.absolutePath)) {
                                true
                            } else {
                                log.e("Failed to persist file in-place, resorting to copy")
                                try {
                                    // NowMe: only expose complete copies to the cache.
                                    val temp = File.createTempFile("media-", ".part", outFile.parentFile)
                                    try {
                                        temp.outputStream().use { output -> Files.copy(it.toFile().toPath(), output) }
                                        Files.move(temp.toPath(), outFile.toPath())
                                    } finally {
                                        temp.delete()
                                    }
                                    true
                                } catch (e: IOException) {
                                    exception = e
                                    false
                                }
                            }
                        }
                        if (persistSuccess) {
                            Result.success(outFile)
                        } else {
                            Result.failure(exception)
                        }
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
            } catch (e: Exception) {
                result = Result.failure(e)
            } finally {
                listeners = withContext(NonCancellable) {
                    jobQueueLock.withLock {
                        percentages.update { it - key }
                        jobs.remove(key)?.listeners.orEmpty()
                    }
                }
            }
            listeners.forEach {
                it.onDownloadResult(result)
            }
        }
    }
}
