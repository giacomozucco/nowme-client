package chat.schildi.revenge.model

import java.io.File
import java.util.Properties

fun nextSpeed(speed: Float) = when (speed) {
    1f -> 1.5f
    1.5f -> 2f
    else -> 1f
}

data class Progress(val position: Long = 0, val duration: Long = 0, val heard: Boolean = false, val finished: Boolean = false)

class Listening(private val file: File, private val limit: Int = 500) {
    private val entries = linkedMapOf<String, Progress>()
    var speed = 1f

    init {
        if (file.exists()) runCatching {
            val data = Properties()
            file.inputStream().use { data.load(it) }
            speed = data.getProperty("speed").toFloat().takeIf { it in listOf(1f, 1.5f, 2f) } ?: 1f
            repeat(limit) { i ->
                val parts = data.getProperty("$i")?.split(',', limit = 5) ?: return@repeat
                entries[parts[4]] = Progress(parts[0].toLong(), parts[1].toLong(), parts[2].toBoolean(), parts[3].toBoolean())
            }
        }
    }

    operator fun get(id: String) = entries[id] ?: Progress()

    operator fun set(id: String, progress: Progress) {
        entries.remove(id)
        entries[id] = progress
        if (entries.size > limit) entries.remove(entries.keys.first())
    }

    fun retain(sessions: List<String>) {
        entries.keys.removeAll { id -> sessions.none { id.startsWith("$it/") } }
    }

    fun save() = snapshot().invoke()

    // Capture on the playback thread, serialize on the single IO writer.
    fun snapshot(): () -> Unit {
        val copy = entries.toList()
        val rate = speed
        return { write(copy, rate) }
    }

    private fun write(copy: List<Pair<String, Progress>>, rate: Float) {
        val data = Properties()
        data["speed"] = rate.toString()
        copy.forEachIndexed { index, (id, p) ->
            data["$index"] = "${p.position},${p.duration},${p.heard},${p.finished},$id"
        }
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.outputStream().use { data.store(it, null) }
            tmp.renameTo(file)
        }
    }
}

fun <T> Iterable<T>.nextUnheard(heard: (T) -> Boolean) = firstOrNull { !heard(it) }
