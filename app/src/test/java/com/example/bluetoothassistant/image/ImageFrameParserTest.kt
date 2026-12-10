package com.example.bluetoothassistant.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

/** 用固件 image_tx.c 的编码规则造帧，验证解析器能认出来。 */
class ImageFrameParserTest {

    private fun buildFrame(w: Int, h: Int, seq: Int, corrupt: Boolean = false): ByteArray {
        val payload = ByteArray(w * h / 2) { i -> (((i * 7) % 16 shl 4) or ((i * 3) % 16)).toByte() }
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xAA.toByte(), 0x55, 0x49, 0x4D))
        out.write(1)                              // fmt gray4
        out.write(w and 0xFF); out.write(w shr 8)
        out.write(h and 0xFF); out.write(h shr 8)
        out.write(seq and 0xFF); out.write(seq shr 8)
        out.write(payload.size and 0xFF); out.write(payload.size shr 8)
        out.write(payload)
        val crc = CRC32().apply { update(out.toByteArray()) }.value
        val tail = byteArrayOf(
            (crc and 0xFF).toByte(), ((crc shr 8) and 0xFF).toByte(),
            ((crc shr 16) and 0xFF).toByte(), ((crc shr 24) and 0xFF).toByte()
        )
        val frame = out.toByteArray() + tail
        if (corrupt) frame[frame.size / 2] = (frame[frame.size / 2].toInt() xor 0x5A).toByte()
        return frame
    }

    @Test
    fun decodesAWholeFrame() {
        var got: ImageFrameParser.ImageFrame? = null
        val p = ImageFrameParser({ got = it })
        val rest = p.feed(buildFrame(94, 60, 7))
        assertNotNull("整帧应被解析出来", got)
        assertEquals(94, got!!.width)
        assertEquals(60, got.height)
        assertEquals(7, got.seq)
        assertEquals("图像帧的字节不应回流到文本", 0, rest.size)
    }

    @Test
    fun decodesWhenSplitIntoChunks() {
        var count = 0
        val p = ImageFrameParser({ count++ })
        val frame = buildFrame(94, 60, 9)
        var i = 0
        while (i < frame.size) {
            val n = minOf(20, frame.size - i)
            p.feed(frame.copyOfRange(i, i + n))
            i += n
        }
        assertEquals("分块喂入也应拼出完整帧", 1, count)
    }

    @Test
    fun badCrcIsReportedAndPassedThrough() {
        var bad = 0
        var good = 0
        val p = ImageFrameParser({ good++ }, { bad++ })
        val rest = p.feed(buildFrame(94, 60, 3, corrupt = true))
        assertEquals(0, good)
        assertTrue("坏帧应上报", bad >= 1)
        assertTrue("坏帧内容按普通字节放行", rest.isNotEmpty())
    }
}
