package chat.schildi.revenge.nowme

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.random.Random
import org.concentus.OpusApplication
import org.concentus.OpusEncoder

private fun little(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

internal fun oggCrc(bytes: ByteArray): Int {
    var crc = 0
    for (byte in bytes) {
        crc = crc xor (byte.toInt() shl 24)
        repeat(8) {
            crc = (crc shl 1) xor (if (crc < 0) 0x04c11db7 else 0)
        }
    }
    return crc
}

// One complete packet per page, including a terminating lace for multiples of 255.
internal class OggPages(private val out: OutputStream) {
    private val serial = Random.nextInt()
    private var sequence = 0

    fun write(packet: ByteArray, granule: Long, flags: Int = 0) {
        val segments = packet.size / 255 + 1
        require(segments <= 255)
        val page = little(27 + segments + packet.size)
        page.put("OggS".toByteArray()).put(0).put(flags.toByte())
            .putLong(granule).putInt(serial).putInt(sequence++).putInt(0).put(segments.toByte())
        repeat(segments - 1) { page.put(255.toByte()) }
        page.put((packet.size % 255).toByte()).put(packet)
        page.putInt(22, oggCrc(page.array()))
        out.write(page.array())
    }
}

internal class VoiceEncoder(out: OutputStream) {
    private val codec = OpusEncoder(48000, 1, OpusApplication.OPUS_APPLICATION_VOIP).apply {
        setBitrate(32000)
    }
    private val skip = codec.getLookahead()
    private val pages = OggPages(out)
    private val frame = ShortArray(960)
    private val packet = ByteArray(1275)
    private var used = 0
    private var encoded = 0L
    private val peaks = mutableListOf<Float>()
    private var captured = 0L
    val durationMs get() = captured / 48
    val peak get() = peaks.lastOrNull() ?: 0f
    fun levels() = peaks.chunked(maxOf(1, (peaks.size + 99) / 100)) { it.max() }

    init {
        pages.write(little(19).put("OpusHead".toByteArray()).put(1).put(1)
            .putShort(skip.toShort()).putInt(48000).putShort(0).put(0).array(), 0, 2)
        pages.write(little(21).put("OpusTags".toByteArray()).putInt(5)
            .put("NowMe".toByteArray()).putInt(0).array(), 0)
    }

    fun append(samples: ShortArray, count: Int = samples.size) {
        captured += count
        for (i in 0 until count) {
            frame[used++] = samples[i]
            if (used == frame.size) flushFrame()
        }
    }

    private fun flushFrame(end: Long? = null) {
        if (used > 0) peaks.add(frame.maxOf { abs(it.toInt()) } / 32768f)
        val size = codec.encode(frame, 0, frame.size, packet, 0, packet.size)
        check(size > 0)
        encoded += frame.size
        pages.write(packet.copyOf(size), end ?: encoded, if (end == null) 0 else 4)
        used = 0
    }

    // Drain encoder delay. The EOS granule trims padding from the last frame.
    fun finish() {
        val end = encoded + used + skip
        frame.fill(0, used)
        if (end > encoded + frame.size) {
            flushFrame()
            frame.fill(0)
        }
        flushFrame(end)
    }
}
