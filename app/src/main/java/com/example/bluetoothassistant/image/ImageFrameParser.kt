package com.example.bluetoothassistant.image

import java.util.zip.CRC32

/**
 * 解析下位机的图传帧（HC-06 / UART3）。
 *
 * 帧格式（小端）：
 *   AA 55 49 4D | fmt u8 (1 = gray4) | w u16 | h u16 | seq u16 | len u16 | payload | crc32 u32
 * payload：逐行，每字节两个像素，高 4 位为左像素，0 黑 .. 15 白。
 * crc32 为标准 CRC-32（zlib），覆盖帧头（含魔术字）与 payload。
 *
 * 字节流里可能夹着普通文本（如 VOFA 数据），不属于图像帧的字节会原样返回给调用方。
 */
class ImageFrameParser(private val onImage: (ImageFrame) -> Unit,
                       private val onBadFrame: (BadFrame) -> Unit = {}) {

    /** 一张解码后的灰度图（每像素 0..255） */
    class ImageFrame(val seq: Int, val width: Int, val height: Int, val gray: ByteArray)

    /** CRC 不匹配的帧：带上本机算出的和收到的校验值，便于判断是丢字节还是格式问题 */
    class BadFrame(val seq: Int, val len: Int, val calc: Long, val sent: Long)

    private var buf = ByteArray(0)

    /**
     * 喂入一段字节，返回其中不属于图像帧的字节（按原始顺序拼接）。
     * 完整且 CRC 正确的图像帧通过 [onImage] 回调交出。
     */
    fun feed(data: ByteArray): ByteArray {
        buf += data
        val passthrough = java.io.ByteArrayOutputStream()
        var pos = 0
        while (true) {
            val i = indexOfMagic(buf, pos)
            if (i < 0) {
                // 没有魔术字：只保留末尾可能是魔术字开头的字节（被切开的魔术字），其余都是普通字节
                val keep = maxOf(buf.size - partialMagicLength(buf), pos)
                passthrough.write(buf, pos, keep - pos)
                pos = keep
                break
            }
            passthrough.write(buf, pos, i - pos)
            if (buf.size < i + HEADER) { pos = i; break }
            val fmt = buf[i + 4].toInt() and 0xff
            val w = u16(buf, i + 5)
            val h = u16(buf, i + 7)
            val seq = u16(buf, i + 9)
            val len = u16(buf, i + 11)
            if (fmt != GRAY4 || w == 0 || h == 0 || w > MAX_DIM || h > MAX_DIM || len * 2 != w * h) {
                passthrough.write(buf[i].toInt())
                pos = i + 1
                continue
            }
            val total = HEADER + len + 4
            if (buf.size < i + total) { pos = i; break }
            val crc = CRC32().apply { update(buf, i, HEADER + len) }.value
            val sent = (buf[i + total - 4].toLong() and 0xff) or
                ((buf[i + total - 3].toLong() and 0xff) shl 8) or
                ((buf[i + total - 2].toLong() and 0xff) shl 16) or
                ((buf[i + total - 1].toLong() and 0xff) shl 24)
            if (crc == sent) {
                onImage(ImageFrame(seq, w, h, unpack(buf, i + HEADER, w, h)))
                pos = i + total
            } else {
                // 校验失败：帧到了但内容坏了（通常是链路丢字节），计数后按普通字节放行
                onBadFrame(BadFrame(seq, len, crc, sent))
                passthrough.write(buf[i].toInt())
                pos = i + 1
            }
        }
        buf = if (pos < buf.size) buf.copyOfRange(pos, buf.size) else ByteArray(0)
        return passthrough.toByteArray()
    }

    private fun unpack(src: ByteArray, off: Int, w: Int, h: Int): ByteArray {
        val out = ByteArray(w * h)
        var k = 0
        for (p in 0 until (w * h) / 2) {
            val b = src[off + p].toInt() and 0xff
            out[k++] = ((b ushr 4) * 17).toByte()
            out[k++] = ((b and 15) * 17).toByte()
        }
        return out
    }

    /** 末尾若干字节与魔术字开头吻合（可能是被切开的魔术字），返回需要保留的长度（0..3） */
    private fun partialMagicLength(b: ByteArray): Int {
        for (n in 3 downTo 1) {
            if (b.size < n) continue
            var ok = true
            for (k in 0 until n) if (b[b.size - n + k] != MAGIC[k]) { ok = false; break }
            if (ok) return n
        }
        return 0
    }

    private fun indexOfMagic(b: ByteArray, from: Int): Int {
        var i = from
        while (i + 4 <= b.size) {
            if (b[i] == MAGIC[0] && b[i + 1] == MAGIC[1] && b[i + 2] == MAGIC[2] && b[i + 3] == MAGIC[3]) return i
            i++
        }
        return -1
    }

    private fun u16(b: ByteArray, i: Int): Int = (b[i].toInt() and 0xff) or ((b[i + 1].toInt() and 0xff) shl 8)

    companion object {
        private val MAGIC = byteArrayOf(0xAA.toByte(), 0x55, 0x49, 0x4D)
        private const val HEADER = 13
        private const val GRAY4 = 1
        private const val MAX_DIM = 1024
    }
}
