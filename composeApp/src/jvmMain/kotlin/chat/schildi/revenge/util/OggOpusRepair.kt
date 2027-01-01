package chat.schildi.revenge.util

import java.io.File

/**
 * Android's recorder starts counting the time of an Ogg Opus file at 0 instead of at the end of the first packet, and does
 * not mark the last page. RFC 7845 forbids a first page shorter than its own audio: lenient players ignore it, strict ones
 * (WhatsApp) refuse the whole voice message. Returns the repaired bytes, or null when there is nothing to repair.
 */
internal fun repairOggOpus(source: ByteArray): ByteArray? {
    val data = source.copyOf()
    val pages = mutableListOf<IntRange>()
    var at = 0
    while (at < data.size) {
        if (at + 27 > data.size || String(data, at, 4, Charsets.ISO_8859_1) != "OggS") return null
        val segments = data[at + 26].toInt() and 0xff
        if (at + 27 + segments > data.size) return null
        val end = at + 27 + segments + (0 until segments).sumOf { data[at + 27 + it].toInt() and 0xff }
        if (end > data.size) return null
        pages.add(at until end)
        at = end
    }
    // Two header pages (OpusHead, OpusTags), then the audio
    if (pages.size < 3) return null
    val head = pages[0].first + 27 + (data[pages[0].first + 26].toInt() and 0xff)
    if (head + 8 > data.size || String(data, head, 8, Charsets.ISO_8859_1) != "OpusHead") return null
    val first = pages[2].first
    val samples = packetSamples(data, first) ?: return null
    val shift = samples - granule(data, first)
    if (shift <= 0) return null
    for ((index, page) in pages.withIndex()) {
        val start = page.first
        // -1: no packet ends on this page
        if (index >= 2 && granule(data, start) != -1L) setGranule(data, start, granule(data, start) + shift)
        if (index == pages.lastIndex) data[start + 5] = (data[start + 5].toInt() or 4).toByte()
        setChecksum(data, page)
    }
    return data
}

internal fun repairOggOpus(file: File) {
    repairOggOpus(file.readBytes())?.let(file::writeBytes)
}

/** Length at 48 kHz of the packets that end on the page. */
private fun packetSamples(data: ByteArray, page: Int): Long? {
    val segments = data[page + 26].toInt() and 0xff
    var position = page + 27 + segments
    var packet = position
    var total = 0L
    for (index in 0 until segments) {
        val size = data[page + 27 + index].toInt() and 0xff
        position += size
        if (size == 255) continue
        if (position > packet) {
            val toc = data[packet].toInt() and 0xff
            val config = toc shr 3
            val frame = when {
                config < 12 -> longArrayOf(480, 960, 1920, 2880)[config and 3]
                config < 16 -> longArrayOf(480, 960)[config and 1]
                else -> longArrayOf(120, 240, 480, 960)[config and 3]
            }
            val frames = when (toc and 3) {
                0 -> 1
                1, 2 -> 2
                else -> if (packet + 1 < position) data[packet + 1].toInt() and 0x3f else return null
            }
            total += frame * frames
        }
        packet = position
    }
    return total
}

private fun granule(data: ByteArray, page: Int) =
    (7 downTo 0).fold(0L) { value, index -> (value shl 8) or (data[page + 6 + index].toLong() and 0xff) }

private fun setGranule(data: ByteArray, page: Int, value: Long) {
    for (index in 0..7) data[page + 6 + index] = (value shr (8 * index)).toByte()
}

private val crcTable = IntArray(256) { index ->
    (0 until 8).fold(index shl 24) { value, _ -> if (value < 0) (value shl 1) xor 0x04c11db7 else value shl 1 }
}

private fun setChecksum(data: ByteArray, page: IntRange) {
    for (index in 22..25) data[page.first + index] = 0
    var crc = 0
    for (index in page) crc = (crc shl 8) xor crcTable[((crc ushr 24) xor data[index].toInt()) and 0xff]
    for (index in 0..3) data[page.first + 22 + index] = (crc shr (8 * index)).toByte()
}
