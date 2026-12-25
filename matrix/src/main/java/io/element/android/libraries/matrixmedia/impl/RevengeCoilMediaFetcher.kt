/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrixmedia.impl

import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import io.element.android.libraries.matrix.api.media.MatrixMediaLoader
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrixmedia.api.MediaRequestData
import okio.Buffer
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import timber.log.Timber
import java.io.File
import java.nio.ByteBuffer

internal class RevengeCoilMediaFetcher(
    private val mediaLoader: MatrixMediaLoader,
    private val mediaData: MediaRequestData,
    private val disk: coil3.disk.DiskCache? = null,
) : Fetcher {


    override suspend fun fetch(): FetchResult? {
        val mediaSource = mediaData.source
        if (mediaSource == null) {
            Timber.e("MediaData source is null")
            return null
        }
        val endpoint = if (mediaData.kind is MediaRequestData.Kind.Thumbnail) "thumbnail" else "download"
        val start = System.nanoTime()
        try {
            return when (val kind = mediaData.kind) {
                is MediaRequestData.Kind.Content -> fetchOriginal(mediaSource)
                is MediaRequestData.Kind.Thumbnail -> fetchThumbnail(mediaSource, kind)
                is MediaRequestData.Kind.File -> fetchFile(mediaSource, kind)
            }
        } catch (e: Exception) {
            val reason = generateSequence<Throwable>(e) { it.cause }.take(5).joinToString { cause ->
                val status = Regex("\\b[45][0-9]{2}\\b").find(cause.message.orEmpty())?.value
                val decrypt = cause.message?.contains("decrypt", ignoreCase = true) == true
                "${cause.javaClass.simpleName} http=$status decrypt=$decrypt"
            }
            Timber.d("Media $endpoint failed $reason")
            throw e
        } finally {
            Timber.d("Media $endpoint ms=${(System.nanoTime() - start) / 1_000_000}")
        }
    }

    private suspend fun fetchOriginal(source: MediaSource): FetchResult {
        val file = mediaLoader.downloadMediaFile(source, "application/octet-stream", null, useCache = true).getOrThrow()
        val path = File(file.path())
        Timber.d("Media download bytes=${path.length()} sdkCache=unknown")
        return SourceFetchResult(
            source = ImageSource(file = path.toOkioPath(), fileSystem = FileSystem.SYSTEM, closeable = file),
            mimeType = null,
            dataSource = DataSource.NETWORK,
        )
    }

    private suspend fun fetchFile(mediaSource: MediaSource, kind: MediaRequestData.Kind.File): FetchResult? {
        val expectFile = File(mediaLoader.baseCacheDirectory, kind.fileName)
        if (expectFile.exists() && expectFile.isFile && expectFile.length() > 0) {
            Timber.d("Media disk hit bytes=${expectFile.length()}")
            return SourceFetchResult(
                source = ImageSource(
                    file = expectFile.toOkioPath(),
                    fileSystem = FileSystem.SYSTEM,
                    closeable = null,
                ),
                mimeType = null,
                dataSource = DataSource.DISK,
            )
        }
        return mediaLoader.downloadMediaFile(mediaSource, kind.mimeType, kind.fileName, useCache = false)
            .map { mediaFile ->
                expectFile.parentFile.mkdirs()
                mediaFile.use {
                    it.persist(expectFile.path)
                }
                Timber.d("Media download miss bytes=${expectFile.length()}")
                SourceFetchResult(
                    source = ImageSource(
                        file = expectFile.toOkioPath(),
                        fileSystem = FileSystem.SYSTEM,
                        closeable = null,
                    ),
                    mimeType = null,
                    dataSource = DataSource.NETWORK,
                )
            }
            .getOrThrow()
    }

    private suspend fun fetchThumbnail(mediaSource: MediaSource, kind: MediaRequestData.Kind.Thumbnail): FetchResult? {
        val cache = disk?.takeUnless { mediaSource.json?.contains("\"file\"") == true }
        val key = "thumbnail/${kind.width}/${kind.height}/${mediaSource.safeUrl}"
        cache?.openSnapshot(key)?.let { snapshot ->
            Timber.d("Media thumbnail disk hit bytes=${FileSystem.SYSTEM.metadata(snapshot.data).size}")
            return SourceFetchResult(
                source = ImageSource(file = snapshot.data, fileSystem = FileSystem.SYSTEM, closeable = snapshot),
                mimeType = null,
                dataSource = DataSource.DISK,
            )
        }
        return mediaLoader.loadMediaThumbnail(
            source = mediaSource,
            width = kind.width,
            height = kind.height,
        ).map { byteArray ->
            Timber.d("Media thumbnail bytes=${byteArray.size} sdkCache=unknown")
            if (byteArray.isNotEmpty()) cache?.openEditor(key)?.let { editor ->
                try {
                    FileSystem.SYSTEM.write(editor.data) { write(byteArray) }
                    editor.commit()
                } catch (e: java.io.IOException) {
                    runCatching { editor.abort() }
                    Timber.d("Thumbnail disk write failed")
                }
            }
            byteArray.asSourceResult()
        }.getOrThrow()
    }

    private fun ByteArray.asSourceResult(): SourceFetchResult {
        val byteBuffer = ByteBuffer.wrap(this)
        val bufferedSource = try {
            Buffer().apply { write(byteBuffer) }
        } finally {
            byteBuffer.position(0)
        }
        return SourceFetchResult(
            source = ImageSource(
                source = bufferedSource,
                fileSystem = FileSystem.SYSTEM,
            ),
            mimeType = null,
            dataSource = DataSource.MEMORY
        )
    }
}
