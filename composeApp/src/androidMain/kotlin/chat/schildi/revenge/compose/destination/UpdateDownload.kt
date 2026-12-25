package chat.schildi.revenge.compose.destination

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import java.io.File
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

private const val releases = "https://api.github.com/repos/giacomozucco/nowme-client/releases"
private val checksum = Regex("""(?im)^[ \t]*APK SHA-256:[ \t]*([a-f0-9]{64})[ \t]*$""")

internal data class AppUpdate(val version: String, val notes: String, val url: String, val size: Long, val hash: String?)
internal class InvalidChecksum : Exception()

private fun versionKey(name: String): Int {
    val (year, month, day, suffix) = requireNotNull(
        Regex("""(\d{2})\.(\d{1,2})\.(\d{1,2})([a-z]?)""").matchEntire(name)
    ).destructured
    return (year.toInt() * 10000 + month.toInt() * 100 + day.toInt()) * 100 +
        (suffix.firstOrNull()?.let { it - 'a' + 1 } ?: 0)
}

private inline fun <T> request(url: String, read: (HttpsURLConnection) -> T): T {
    val connection = URL(url).openConnection() as HttpsURLConnection
    try {
        connection.connectTimeout = 15000
        connection.readTimeout = 30000
        connection.setRequestProperty("User-Agent", "NowMe-Android")
        check(connection.responseCode == 200)
        return read(connection)
    } finally {
        connection.disconnect()
    }
}

internal suspend fun findUpdate(installed: String): AppUpdate? {
    var page = 1
    while (true) {
        currentCoroutineContext().ensureActive()
        val list = request("$releases?per_page=100&page=$page") {
            JSONArray(it.inputStream.bufferedReader().use { reader -> reader.readText() })
        }
        for (i in 0 until list.length()) {
            val release = list.getJSONObject(i)
            val tag = release.getString("tag_name")
            if (release.optBoolean("draft") || !tag.startsWith("nowme-")) continue
            val assets = release.getJSONArray("assets")
            for (j in 0 until assets.length()) {
                val asset = assets.getJSONObject(j)
                if (!asset.getString("name").endsWith("-arm64.apk")) continue
                val version = tag.removePrefix("nowme-")
                if (versionKey(version) <= versionKey(installed)) return null
                val body = release.optString("body", "")
                return AppUpdate(
                    version, checksum.replace(body, "").trim().take(500),
                    asset.getString("browser_download_url"), asset.getLong("size"),
                    checksum.find(body)?.groupValues?.get(1),
                )
            }
        }
        check(list.length() == 100)
        page++
    }
}

internal suspend fun AppUpdate.download(cache: File, progress: (Int) -> Unit): File {
    val expected = hash ?: throw InvalidChecksum()
    require(size > 0)
    val dir = File(cache, "updates").apply { mkdirs() }
    val temp = File.createTempFile("download", ".part", dir)
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        request(url) { connection ->
            connection.inputStream.use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        check(total <= size)
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        progress((total * 100 / size).toInt())
                    }
                }
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (total != size || !actual.equals(expected, ignoreCase = true)) throw InvalidChecksum()
        return File(dir, "$actual.apk").also { check(temp.renameTo(it)) }
    } finally {
        temp.delete()
    }
}
