package com.example.bluetoothassistant.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/** 用固件 image_tx.c 的分块规则造帧，验证解析器能认出、拼好、并对坏块自愈。 */
class ImageFrameParserTest {

    private val w = 94
    private val h = 60
    private val chunk = ImageFrameParser.CHUNK
    private val hdr = ImageFrameParser.HDR

    private fun crc16(b: ByteArray, off: Int, len: Int): Int {
        var crc = 0xFFFF
        for (i in off until off + len) {
            crc = crc xor ((b[i].toInt() and 0xff) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) ((crc shl 1) xor 0x1021) and 0xFFFF else (crc shl 1) and 0xFFFF
            }
        }
        return crc and 0xFFFF
    }

    private fun payload(): ByteArray = ByteArray(w * h / 2) { i -> (((i * 7) % 16 shl 4) or ((i * 3) % 16)).toByte() }

    /** 造整张图的所有块；corruptChunk 指定的块会被改坏 */
    private fun chunks(p: ByteArray, seq: Int, corruptChunk: Int = -1): ByteArray {
        val out = ByteArrayOutputStream()
        val n = (p.size + chunk - 1) / chunk
        for (idx in 0 until n) {
            val off = idx * chunk
            val len = minOf(chunk, p.size - off)
            val head = ByteArrayOutputStream()
            head.write(byteArrayOf(0xAA.toByte(), 0x55, 0x49, 0x4D))
            head.write(1)
            head.write(w and 0xFF); head.write(w shr 8)
            head.write(h and 0xFF); head.write(h shr 8)
            head.write(seq and 0xFF); head.write(seq shr 8)
            head.write(idx); head.write(n); head.write(len)
            head.write(p, off, len)
            val body = head.toByteArray()
            var crc = crc16(body, 4, body.size - 4)
            if (idx == corruptChunk) crc = crc xor 0xFFFF
            out.write(body)
            out.write(crc and 0xFF); out.write((crc shr 8) and 0xFF)
        }
        return out.toByteArray()
    }

    @Test
    fun reassemblesWholePicture() {
        var got: ImageFrameParser.ImageFrame? = null
        val p = ImageFrameParser({ got = it })
        val rest = p.feed(chunks(payload(), 7))
        assertNotNull("整张图应被拼出来", got)
        assertEquals(94, got!!.width)
        assertEquals(60, got.height)
        assertEquals(7, got.seq)
        assertEquals("块不应回流成文本", 0, rest.size)
    }

    @Test
    fun survivesChunkSplitsAcrossPackets() {
        var count = 0
        val p = ImageFrameParser({ count++ })
        val all = chunks(payload(), 3)
        var i = 0
        while (i < all.size) {
            val n = minOf(37, all.size - i)
            p.feed(all.copyOfRange(i, i + n))
            i += n
        }
        assertEquals(1, count)
    }

    @Test
    fun oneBadChunkCostsThatChunkOnly() {
        var good = 0
        val bad = mutableListOf<ImageFrameParser.BadFrame>()
        /* partialTimeoutMs = 0：喂完后再调一次 feed 就立刻把已收到的部分交出去 */
        val p = ImageFrameParser({ good++ }, { bad.add(it) }, partialTimeoutMs = 0)
        p.feed(chunks(payload(), 9, corruptChunk = 5))
        assertTrue("坏块要上报", bad.any { it.index == 5 })
        Thread.sleep(2)
        p.feed(ByteArray(0))
        assertEquals("丢一块不该让整张图消失", 1, good)
    }

    @Test
    fun resyncsAfterGarbage() {
        var good = 0
        val p = ImageFrameParser({ good++ }, { }, partialTimeoutMs = -1)
        /* 前面插一段垃圾字节：解析器应丢掉它，仍能拼出完整图 */
        val junk = ByteArray(20) { 0x11 }
        p.feed(junk + chunks(payload(), 2))
        assertEquals(1, good)
    }

    /** 固件 image_tx.c 真实发出的一块（host 端导出），必须被接受 */
    @Test
    fun acceptsTheFirmwareChunkByteForByte() {
        val hex = "AA55494D015E003C00010000187800000000111111112222222233333333444444445555555566666666777777778888888899999999AAAAAAAABBBBBB0000000111111112222222233333333444444445555555566666666777777778888888899999999AAAAAAAABBBBBBB000000111111112222222233333333444444445555555566666647F3"
        val bytes = ByteArray(hex.length / 2) {
            hex.substring(it * 2, it * 2 + 2).toInt(16).toByte()
        }
        val bad = mutableListOf<ImageFrameParser.BadFrame>()
        var ok = 0
        val p = ImageFrameParser({ ok++ }, { bad.add(it) }, partialTimeoutMs = -1)
        p.feed(bytes)
        assertTrue("固件真实块不应被判坏: ${'$'}{bad.map { it.reason }}", bad.none { it.reason == "crc" })
    }
}
