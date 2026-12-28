package chat.schildi.revenge.nowme

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.*

class VoiceTest {
    @Test fun checksumAndLacing() {
        assertEquals(0x89a1897f.toInt(), oggCrc("123456789".toByteArray()))
        val out = ByteArrayOutputStream()
        OggPages(out).write(ByteArray(255), 960)
        assertContentEquals(byteArrayOf(2, -1, 0), out.toByteArray().copyOfRange(26, 29))
    }

    @Test fun tone() {
        val out = ByteArrayOutputStream()
        val encoder = VoiceEncoder(out)
        val samples = ShortArray(48000 + 800) { (16384 * sin(2 * PI * 440 * it / 48000)).toInt().toShort() }
        encoder.append(samples)
        assertEquals(1016L, encoder.durationMs)
        encoder.finish()
        assertEquals(1016L, encoder.durationMs)
        assertTrue(encoder.levels().size in 1..100)
        assertTrue(encoder.levels().all { it in 0.49f..0.51f })

        val data = out.toByteArray()
        var offset = 0
        var seq = 0
        var skip = 0
        while (offset < data.size) {
            val page = ByteBuffer.wrap(data, offset, data.size - offset).slice().order(ByteOrder.LITTLE_ENDIAN)
            assertEquals("OggS", String(data, offset, 4))
            assertEquals(seq, page.getInt(18))
            val n = page.get(26).toInt() and 255
            val body = offset + 27 + n
            val next = body + (0 until n).sumOf { page.get(27 + it).toInt() and 255 }
            val crc = page.getInt(22)
            page.putInt(22, 0)
            assertEquals(crc, oggCrc(data.copyOfRange(offset, next)))
            val last = next == data.size
            assertEquals(if (seq == 0) 2 else if (last) 4 else 0, page.get(5).toInt())
            if (seq == 0) {
                assertEquals("OpusHead", String(data, body, 8))
                skip = page.getShort(27 + n + 10).toInt()
                assertTrue(skip > 0)
            }
            if (seq == 1) assertEquals("OpusTags", String(data, body, 8))
            val granule = when {
                seq < 2 -> 0L
                last -> samples.size.toLong() + skip
                else -> (seq - 1) * 960L
            }
            assertEquals(granule, page.getLong(6))
            offset = next
            seq++
        }
        assertTrue(seq > 2)
    }
}
