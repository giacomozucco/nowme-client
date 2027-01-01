package chat.schildi.revenge.util

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class OggOpusRepairTest {
    private fun page(sequence: Int, time: Long, flags: Int, body: ByteArray): ByteArray {
        val header = ByteArray(28)
        "OggS".forEachIndexed { index, char -> header[index] = char.code.toByte() }
        header[5] = flags.toByte()
        for (index in 0..7) header[6 + index] = (time shr (8 * index)).toByte()
        header[18] = sequence.toByte()
        header[26] = 1
        header[27] = body.size.toByte()
        return header + body
    }

    // 20 ms, one frame
    private val speech = byteArrayOf((1 shl 3).toByte(), 1, 2)

    private fun file(first: Long) = page(0, 0, 2, "OpusHead".toByteArray() + ByteArray(11)) +
        page(1, 0, 0, "OpusTags".toByteArray()) +
        page(2, first, 0, speech) + page(3, first + 960, 0, speech)

    private fun ByteArray.time(page: Int): Long {
        val start = listOf(0, 47, 83, 114)[page]
        return (7 downTo 0).fold(0L) { value, index -> (value shl 8) or (this[start + 6 + index].toLong() and 0xff) }
    }

    @Test fun shiftsTheAudioAndMarksTheEnd() {
        val repaired = assertNotNull(repairOggOpus(file(0)))
        assertEquals(listOf(0L, 0L, 960L, 1920L), (0..3).map { repaired.time(it) })
        assertEquals(4, repaired[114 + 5].toInt())
        assertEquals(file(0).size, repaired.size)
    }

    @Test fun repairedFileNeedsNothingElse() = assertNull(repairOggOpus(assertNotNull(repairOggOpus(file(0)))))

    @Test fun goodFilesAndOtherDataAreLeftAlone() {
        assertNull(repairOggOpus(file(960)))
        assertNull(repairOggOpus(byteArrayOf(1, 2, 3)))
        assertNull(repairOggOpus(file(0).copyOf(100)))
    }

    @Test fun sourceIsNotModified() {
        val source = file(0)
        repairOggOpus(source)
        assertContentEquals(file(0), source)
    }
}
