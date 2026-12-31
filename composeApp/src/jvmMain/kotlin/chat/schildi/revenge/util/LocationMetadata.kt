package chat.schildi.revenge.util

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.zip.CRC32

/**
 * NowMe: finds where a photo or video was taken in its metadata, and blanks it in place.
 * Nothing else changes: same size, pixels, orientation and date.
 * Photos: EXIF GPS block and XMP GPS fields (JPEG, PNG, WebP, HEIC). Videos: MP4 and MOV location boxes.
 */
object LocationMetadata {
    /** Photos and videos that may be sent as plain files. */
    val EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "avif", "tif", "tiff", "dng", "mp4", "m4v", "mov", "3gp")
    private const val MAX_IMAGE = 1L * 1024 * 1024 * 1024
    private const val DAY_MILLIS = 24L * 60 * 60 * 1000

    /** Bytes to write at an offset. */
    class Patch(val offset: Long, val bytes: ByteArray)

    /** A copy of [file] without its location, or null when it has none. */
    fun copyWithoutLocation(file: File, directory: File): File? {
        val patches = find(file)
        if (patches.isEmpty()) return null
        // Left behind if the app was closed during an upload
        directory.parentFile?.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - DAY_MILLIS }
            ?.forEach { it.deleteRecursively() }
        try {
            directory.mkdirs()
            val copy = file.copyTo(File(directory, file.name), overwrite = true)
            RandomAccessFile(copy, "rw").use { output ->
                patches.forEach {
                    output.seek(it.offset)
                    output.write(it.bytes)
                }
            }
            return copy
        } catch (error: Exception) {
            directory.deleteRecursively()
            throw error
        }
    }

    fun find(file: File): List<Patch> = RandomAccessFile(file, "r").use { input ->
        if (input.length() == 0L) return@use emptyList()
        val movie = movieHeader(input)
        val (offset, size) = movie ?: (0L to minOf(input.length(), MAX_IMAGE))
        // Mapped, so large files take no heap
        val data = Bytes(input.channel.map(FileChannel.MapMode.READ_ONLY, offset, size))
        if (movie != null) scrubMovie(data) else scrubImage(data)
        data.patches(offset)
    }

    /** File content with changes on top: the file itself may be read-only. */
    internal class Bytes(val buffer: ByteBuffer) {
        private val changes = java.util.TreeMap<Int, Byte>()
        private var lastChange = -1
        val size = buffer.limit()
        operator fun get(index: Int): Byte = if (index > lastChange) buffer.get(index) else changes[index] ?: buffer.get(index)
        fun isAt(index: Int, text: String) = index >= 0 && index + text.length <= size &&
            text.indices.all { get(index + it) == text[it].code.toByte() }
        fun set(index: Int, value: Byte) {
            if (get(index) == value) return
            changes[index] = value
            lastChange = maxOf(lastChange, index)
        }
        fun fill(value: Byte, from: Int, to: Int) { for (index in from until to) set(index, value) }
        fun changedIn(from: Int, to: Int) = changes.ceilingKey(from)?.let { it < to } == true
        fun patches(offset: Long): List<Patch> {
            val ranges = mutableListOf<IntRange>()
            changes.keys.forEach { index ->
                val last = ranges.lastOrNull()
                if (last?.last == index - 1) ranges[ranges.lastIndex] = last.first..index else ranges.add(index..index)
            }
            return ranges.map { range -> Patch(offset + range.first, ByteArray(range.count()) { get(range.first + it) }) }
        }
    }

    internal fun scrubImage(data: ByteArray): Boolean {
        val patches = Bytes(ByteBuffer.wrap(data)).also(::scrubImage).patches(0)
        patches.forEach { it.bytes.copyInto(data, it.offset.toInt()) }
        return patches.isNotEmpty()
    }

    private fun scrubImage(data: Bytes) {
        for (index in 0..data.size - 8) when (data[index].toInt()) {
            'I'.code -> if (data.isAt(index, "II\u002a\u0000")) scrubTiff(data, index, ByteOrder.LITTLE_ENDIAN)
            'M'.code -> if (data.isAt(index, "MM\u0000\u002a")) scrubTiff(data, index, ByteOrder.BIG_ENDIAN)
            'G'.code -> if (data.isAt(index, "GPS")) scrubXmp(data, index)
            // The video inside a motion photo
            0xa9.toByte().toInt(), 'l'.code -> scrubLocationBox(data, index)
        }
        if (data.changedIn(0, data.size)) fixPngChecksums(data)
    }

    /** Empties the GPS directory of the EXIF block starting at [base]. Anything that does not look like one is left alone. */
    private fun scrubTiff(data: Bytes, base: Int, order: ByteOrder) {
        val buffer = data.buffer.duplicate().order(order)
        fun short(index: Int) = buffer.getShort(index).toInt() and 0xffff
        fun int(index: Int) = buffer.getInt(index).toLong() and 0xffffffffL
        fun fits(offset: Long, size: Long) = offset >= 8 && size >= 0 && base + offset + size <= data.size
        fun entries(offset: Long, max: Int): Int? {
            if (!fits(offset, 2)) return null
            return short(base + offset.toInt()).takeIf { it in 1..max && fits(offset, 2 + 12L * it) }
        }
        val main = int(base + 4)
        val mainCount = entries(main, 512) ?: return
        repeat(mainCount) { position ->
            val entry = base + main.toInt() + 2 + 12 * position
            if (short(entry) != 0x8825) return@repeat
            val gps = int(entry + 8)
            val count = entries(gps, 128) ?: return@repeat
            val start = base + gps.toInt()
            // Tags are sorted, and the known ones go up to 0x1f
            if (short(start + 2) > 0x1f) return@repeat
            repeat(count) {
                val tag = start + 2 + 12 * it
                val size = (SIZES[short(tag + 2)] ?: 0) * int(tag + 4)
                val value = int(tag + 8)
                if (size > 4 && fits(value, size)) data.fill(0, base + value.toInt(), base + (value + size).toInt())
                data.fill(0, tag, tag + 12)
            }
            data.fill(0, start, start + 2)
        }
    }

    /** exif:GPSLatitude="45,1.2N" or <exif:GPSLatitude>45,1.2N</exif:GPSLatitude> */
    private fun scrubXmp(data: Bytes, start: Int) {
        fun char(index: Int) = if (index in 0 until data.size) (data[index].toInt() and 0xff).toChar() else '\u0000'
        fun skipSpaces(from: Int): Int {
            var index = from
            while (index - from < 16 && char(index) in " \t\r\n") index++
            return index
        }
        if (char(start - 1) != ':') return
        var index = start
        while (index - start < 40 && (char(index) in 'a'..'z' || char(index) in 'A'..'Z' || char(index) in '0'..'9')) index++
        index = skipSpaces(index)
        val end = when (char(index)) {
            '=' -> {
                index = skipSpaces(index + 1)
                char(index).takeIf { it == '"' || it == '\'' } ?: return
            }
            '>' -> '<'
            else -> return
        }
        var value = index + 1
        while (value < data.size && value - index <= 128 && char(value) != end) data.set(value++, ' '.code.toByte())
    }

    /** A box named [index] in an MP4 or MOV file that holds a location: players skip boxes of type "free". */
    private fun scrubLocationBox(data: Bytes, index: Int) {
        if (index < 4 || LOCATION_BOXES.none { data.isAt(index, it) }) return
        val size = data.buffer.getInt(index - 4)
        if (size !in 9..4096 || index - 4 + size > data.size) return
        "free".forEachIndexed { position, char -> data.set(index + position, char.code.toByte()) }
        data.fill(0, index + 4, index - 4 + size)
    }

    private fun fixPngChecksums(data: Bytes) {
        if (data.size < 8 || PNG.indices.any { data[it] != PNG[it] }) return
        val part = ByteArray(8192)
        var chunk = 8
        while (chunk + 12 <= data.size) {
            val size = data.buffer.getInt(chunk)
            if (size < 0 || size > data.size - chunk - 12) return
            val end = chunk + 8 + size
            if (data.changedIn(chunk, end)) {
                val crc = CRC32()
                var index = chunk + 4
                while (index < end) {
                    val length = minOf(part.size, end - index)
                    repeat(length) { part[it] = data[index + it] }
                    crc.update(part, 0, length)
                    index += length
                }
                repeat(4) { data.set(end + it, (crc.value shr (24 - 8 * it)).toByte()) }
            }
            chunk += size + 12
        }
    }

    /** Offset and size of the `moov` box, or null when this is not an MP4 or MOV file. */
    private fun movieHeader(input: RandomAccessFile): Pair<Long, Long>? {
        var offset = 0L
        val length = input.length()
        val header = ByteArray(16)
        repeat(1000) {
            if (offset + 8 > length) return null
            input.seek(offset)
            input.readFully(header, 0, minOf(16, length - offset).toInt())
            val buffer = ByteBuffer.wrap(header)
            val type = String(header, 4, 4, Charsets.ISO_8859_1)
            if (offset == 0L && type !in MOVIE_START) return null
            val size = when (val short = buffer.getInt(0).toLong() and 0xffffffffL) {
                0L -> length - offset
                1L -> if (length - offset < 16) return null else buffer.getLong(8)
                else -> short
            }
            if (size < 8 || size > length - offset) return null
            if (type == "moov") return (offset to size).takeIf { size <= Int.MAX_VALUE }
            offset += size
        }
        return null
    }

    private fun scrubMovie(data: Bytes) {
        for (index in 4..data.size - 4) when (data[index].toInt()) {
            0xa9.toByte().toInt(), 'l'.code -> scrubLocationBox(data, index)
            // Apple's metadata list keeps the same text as a plain value
            '+'.code, '-'.code -> {
                val text = String(CharArray(minOf(64, data.size - index)) { (data[index + it].toInt() and 0xff).toChar() })
                val match = ISO_6709.find(text)?.takeIf { it.range.first == 0 } ?: continue
                match.range.forEach { if (text[it] in '0'..'9') data.set(index + it, '0'.code.toByte()) }
            }
        }
    }

    /** Bytes for each EXIF value type */
    private val SIZES = mapOf(1 to 1, 2 to 1, 3 to 2, 4 to 4, 5 to 8, 6 to 1, 7 to 1, 8 to 2, 9 to 4, 10 to 8, 11 to 4, 12 to 8, 13 to 4, 129 to 1)
    private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
    private val MOVIE_START = setOf("ftyp", "moov", "mdat", "wide", "free", "skip")
    private val LOCATION_BOXES = setOf("\u00a9xyz", "loci")
    private val ISO_6709 = Regex("""^[+-]\d{2,6}\.\d+[+-]\d{3,7}\.\d+([+-]\d+(\.\d+)?)?/""")
}
