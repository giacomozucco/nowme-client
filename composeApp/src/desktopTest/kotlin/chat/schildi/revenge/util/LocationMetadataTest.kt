package chat.schildi.revenge.util

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import kotlin.test.*

class LocationMetadataTest {
    /** Orientation 6, then a GPS directory with a latitude reference and a latitude. */
    private fun tiff(order: ByteOrder): ByteArray = ByteBuffer.allocate(98).order(order).apply {
        put(if (order == ByteOrder.LITTLE_ENDIAN) "II".toByteArray() else "MM".toByteArray())
        putShort(42).putInt(8)
        putShort(2)
        putShort(0x0112).putShort(3).putInt(1).putShort(6).putShort(0)
        putShort(0x8825.toShort()).putShort(4).putInt(1).putInt(38)
        putInt(0)
        putShort(2)
        putShort(1).putShort(2).putInt(2).put("N\u0000\u0000\u0000".toByteArray())
        putShort(2).putShort(5).putInt(3).putInt(68)
        putInt(0)
        putInt(46).putInt(1).putInt(1).putInt(1).putInt(30).putInt(1)
        put("tail!!".toByteArray())
    }.array()

    @Test fun removesGpsAndKeepsOrientation() {
        listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN).forEach { order ->
            val prefix = byteArrayOf(-1, -40, -1, -31, 0, 106) + "Exif\u0000\u0000".toByteArray()
            val image = prefix + tiff(order)
            val before = image.copyOf()
            assertTrue(LocationMetadata.scrubImage(image))
            val gps = prefix.size + 38
            assertTrue(image.copyOfRange(gps, gps + 54).all { it == 0.toByte() })
            assertContentEquals(before.copyOf(gps), image.copyOf(gps))
            assertEquals("tail!!", String(image, image.size - 6, 6))
            assertFalse(LocationMetadata.scrubImage(image))
        }
    }

    @Test fun removesXmpFieldsOnly() {
        val image = """<x exif:GPSLatitude="45,58.1N" exif:GPSAltitude = '270/1' tiff:Make="Pixel"><exif:GPSLongitude>8,57.2E</exif:GPSLongitude>""".toByteArray()
        assertTrue(LocationMetadata.scrubImage(image))
        val text = String(image)
        assertFalse("45,58" in text || "270" in text || "8,57" in text)
        assertTrue("tiff:Make=\"Pixel\"" in text)
    }

    @Test fun removesNewerExifTextTypes() {
        val image = tiff(ByteOrder.LITTLE_ENDIAN)
        image[42] = 129.toByte()
        assertTrue(LocationMetadata.scrubImage(image))
        assertTrue(image.copyOfRange(38, 92).all { it == 0.toByte() })
    }

    @Test fun fixesPngChecksum() {
        val exif = tiff(ByteOrder.BIG_ENDIAN)
        fun crc(bytes: ByteArray) = CRC32().apply { update(bytes) }.value.toInt()
        val body = "eXIf".toByteArray() + exif
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) +
            ByteBuffer.allocate(8 + body.size).putInt(exif.size).put(body).putInt(crc(body)).array()
        assertTrue(LocationMetadata.scrubImage(png))
        assertEquals(crc(png.copyOfRange(12, png.size - 4)), ByteBuffer.wrap(png).getInt(png.size - 4))
    }

    @Test fun removesVideoLocationInACopy() {
        fun box(type: String, content: ByteArray) = ByteBuffer.allocate(8 + content.size).putInt(8 + content.size)
            .put(type.toByteArray(Charsets.ISO_8859_1)).put(content).array()
        val place = "+45.9500+008.9500+270.000/"
        val video = box("ftyp", "mp42".toByteArray()) + box("mdat", place.toByteArray()) +
            box("moov", box("udta", box("\u00a9xyz", byteArrayOf(0, 26, 0, 0) + place.toByteArray())) + box("meta", place.toByteArray()))
        val folder = kotlin.io.path.createTempDirectory("location").toFile()
        try {
            val original = File(folder, "clip.mp4").apply { writeBytes(video); setReadOnly() }
            val copy = assertNotNull(LocationMetadata.copyWithoutLocation(original, File(folder, "clean")))
            assertContentEquals(video, original.readBytes())
            val clean = copy.readBytes()
            assertEquals("clip.mp4", copy.name)
            assertEquals(video.size, clean.size)
            val text = String(clean, Charsets.ISO_8859_1)
            // Video data is never touched, even when it looks like a location
            assertEquals(text.indexOf("+45.95"), text.lastIndexOf("+45.95"))
            assertTrue("free" in text && "\u00a9xyz" !in text)
            assertNull(LocationMetadata.copyWithoutLocation(copy, File(folder, "again")))
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun leavesOtherFilesAlone() {
        val random = kotlin.random.Random(1).nextBytes(200_000)
        val before = random.copyOf()
        LocationMetadata.scrubImage(random)
        assertContentEquals(before, random)
    }
}
