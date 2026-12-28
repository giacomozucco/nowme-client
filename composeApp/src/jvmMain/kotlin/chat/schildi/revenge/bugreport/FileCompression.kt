/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package chat.schildi.revenge.bugreport

import io.element.android.libraries.androidutils.file.safeDelete
import timber.log.Timber
import java.io.File
import java.util.zip.GZIPOutputStream

/**
 * GZip a file.
 *
 * @param file the input file
 * @return the gzipped file
 */
fun compressFile(file: File): File? {
    Timber.v("## compressFile() : compress ${file.name}")

    val dstFile = File.createTempFile(file.name.take(80).padEnd(3, '_') + "-", ".gz", file.parentFile)



    return try {
        GZIPOutputStream(dstFile.outputStream()).use { gos ->
            file.inputStream().use { input ->
                val source = if (file.extension == "gz") java.util.zip.GZIPInputStream(input) else input
                source.bufferedReader().use { reader ->
                    gos.bufferedWriter().use { writer ->
                        var size = 0L
                        var privateKey = false
                        reader.forEachLine { line ->
                            size += line.length + 1
                            check(size <= RageshakeConfig.MAX_LOG_CONTENT_SIZE)
                            if ("-----BEGIN" in line && "PRIVATE KEY" in line) privateKey = true
                            if (!privateKey) writer.appendLine(redactSecrets(line))
                            if ("-----END" in line && "PRIVATE KEY" in line) privateKey = false
                        }
                    }
                }
            }
        }

        Timber.v("## compressFile() : ${file.length()} compressed to ${dstFile.length()} bytes")
        dstFile
    } catch (e: Exception) {
        dstFile.safeDelete()
        Timber.e(e, "## compressFile() failed")
        null
    }
}

private val credentials = Regex(
    """(?i)(\b(?:access[_-]?token|refresh[_-]?token|id[_-]?token|token|api[_-]?key|private[_-]?key|secret[_-]?key|session[_-]?key|recovery[_-]?key|password|authorization|key)["']?\s*[:=]\s*["']?(?:bearer\s+)?|\bbearer\s+)[^"'&,;\s}]+"""
)
private val matrixToken = Regex("""\bsyt_[\w.-]+""")

internal fun redactSecrets(line: String): String =
    credentials.replace(matrixToken.replace(line, "[redacted]")) { it.groupValues[1] + "[redacted]" }
