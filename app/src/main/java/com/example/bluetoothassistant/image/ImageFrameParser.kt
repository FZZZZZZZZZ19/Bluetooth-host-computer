package com.example.bluetoothassistant.image

/**
 * 解析分块图传（HC-06 / UART3）。
 *
 * 每块自成一体，自带魔术字和 CRC16：
 *   AA 55 49 4D | fmt u8 (1 = gray4) | w u16 | h u16 | seq u16 | idx u8 | n u8 | len u8
 *               | data[len] | crc16 u16
 * crc16 为 CRC-16/CCITT-FALSE（0x1021，初值 0xFFFF），覆盖 fmt..data。
 * data 是 payload 的第 idx*120 字节起的 len 字节；两个像素一字节，高 4 位在前。
 *
 * 这样丢字节只影响当前这一块（120 字节 ≈ 4% 画面），下一块的魔术字就能重新对齐，
 * 不会像整帧 CRC 那样一错就整张报废。
 */
class ImageFrameParser(private val onImage: (ImageFrame) -> Unit,
                       private val onBadFrame: (BadFrame) -> Unit = {},
                       /** 这么久没有新块就把已收到的部分先显示出来（丢块时不至于整张空白） */
                       private val partialTimeoutMs: Long = 800,
                       /** 这一帧缺了哪些块：上层据此向上位机要重传 */
                       private val onMissing: (seq: Int, missing: List<Int>) -> Unit = { _, _ -> }) {

    /** 一张解码后的灰度图（每像素 0..255） */
    class ImageFrame(val seq: Int, val width: Int, val height: Int, val gray: ByteArray)

    /** 一个校验失败的块 */
    class BadFrame(val seq: Int, val index: Int, val reason: String, val calc: Int = 0,
                   val got: Int = 0, val headHex: String = "")

    private var buf = ByteArray(0)

    /* 正在拼的图 */
    private var frameSeq = -1
    private var frameW = 0
    private var frameH = 0
    private var frameN = 0
    private var frameData: ByteArray? = null
    private var frameMask = LongArray(0)
    private var frameGot = 0
    private var lastChunkMs = 0L
    /** 已经交出去的帧号：同一帧迟到的块不再重新拼装，否则会陷入“超时->要重传->超时”的死循环 */
    private var doneSeq = -1
    /** 最近一块的接收统计，供上层打日志 */
    var chunksOk = 0; private set
    var chunksBad = 0; private set

    fun feed(data: ByteArray): ByteArray {
        /* 丢块时整张图永远凑不齐：停了一段时间就把已收到的部分交出去 */
        if (frameSeq >= 0 && frameGot > 0 && partialTimeoutMs >= 0 &&
            System.currentTimeMillis() - lastChunkMs > partialTimeoutMs) {
            if (frameGot < frameN) {
                onBadFrame(BadFrame(frameSeq, -1, "incomplete $frameGot/$frameN"))
                onMissing(frameSeq, missingIndices())
            }
            emit()
            doneSeq = frameSeq
            frameSeq = -1
            frameGot = 0
        }
        buf += data
        val passthrough = java.io.ByteArrayOutputStream()
        var pos = 0
        while (true) {
            val i = indexOfMagic(buf, pos)
            if (i < 0) {
                val keep = maxOf(buf.size - partialMagicLength(buf), pos)
                passthrough.write(buf, pos, keep - pos)
                pos = keep
                break
            }
            passthrough.write(buf, pos, i - pos)
            if (buf.size < i + HDR) { pos = i; break }

            val fmt = buf[i + 4].toInt() and 0xff
            val w = u16(buf, i + 5)
            val h = u16(buf, i + 7)
            val seq = u16(buf, i + 9)
            val idx = buf[i + 11].toInt() and 0xff
            val n = buf[i + 12].toInt() and 0xff
            val len = buf[i + 13].toInt() and 0xff

            if (fmt != GRAY4 || w == 0 || h == 0 || w > MAX_DIM || h > MAX_DIM ||
                idx >= n || n > MAX_CHUNKS || len == 0 || len > CHUNK ||
                idx * CHUNK + len > w * h / 2) {
                passthrough.write(buf[i].toInt() and 0xff)
                pos = i + 1
                continue
            }
            val total = HDR + len + 2
            if (buf.size < i + total) { pos = i; break }

            val calc = crc16(buf, i + 4, HDR - 4 + len)
            val sent = u16(buf, i + HDR + len)
            if (calc == sent) {
                acceptChunk(seq, w, h, n, idx, buf, i + HDR, len)
                pos = i + total
            } else {
                chunksBad++
                val head = (i until minOf(i + 20, buf.size))
                    .joinToString("") { "%02X".format(buf[it].toInt() and 0xff) }
                onBadFrame(BadFrame(seq, idx, "crc", calc, sent, head))
                /* 这块内容不可信，但长度字段仍可参考：从魔术字后继续找下一块 */
                passthrough.write(buf[i].toInt() and 0xff)
                pos = i + 1
            }
        }
        buf = if (pos < buf.size) buf.copyOfRange(pos, buf.size) else ByteArray(0)
        return passthrough.toByteArray()
    }

    private fun acceptChunk(seq: Int, w: Int, h: Int, n: Int, idx: Int, src: ByteArray, off: Int, len: Int) {
        if (seq == doneSeq) return
        if (seq != frameSeq) {
            if (frameSeq >= 0 && frameGot > 0) onBadFrame(BadFrame(frameSeq, -1, "incomplete $frameGot/$frameN"))
            frameSeq = seq
            frameW = w
            frameH = h
            frameN = n
            val bytes = w * h / 2
            if (frameData?.size != bytes) frameData = ByteArray(bytes)
            frameData?.fill(0)
            frameMask = LongArray((n + 63) / 64)
            frameGot = 0
            lastChunkMs = System.currentTimeMillis()
        }
        val slot = idx / 64
        val bit = 1L shl (idx % 64)
        if (slot >= frameMask.size || (frameMask[slot] and bit) != 0L) return
        frameMask[slot] = frameMask[slot] or bit
        frameGot++
        chunksOk++
        lastChunkMs = System.currentTimeMillis()
        frameData?.let { System.arraycopy(src, off, it, idx * CHUNK, len) }
        if (frameGot == frameN) {
            emit()
            doneSeq = frameSeq
            frameSeq = -1
            frameGot = 0
        }
    }

    /** 当前帧还没收到的块号 */
    private fun missingIndices(): List<Int> {
        val out = ArrayList<Int>()
        for (i in 0 until frameN) {
            val slot = i / 64
            val bit = 1L shl (i % 64)
            if (slot >= frameMask.size || (frameMask[slot] and bit) == 0L) out.add(i)
        }
        return out
    }

    private fun emit() {
        val data = frameData ?: return
        val gray = ByteArray(frameW * frameH)
        var k = 0
        for (p in data.indices) {
            val b = data[p].toInt() and 0xff
            if (k < gray.size) gray[k++] = ((b ushr 4) * 17).toByte()
            if (k < gray.size) gray[k++] = ((b and 15) * 17).toByte()
        }
        onImage(ImageFrame(frameSeq, frameW, frameH, gray))
    }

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
        const val HDR = 14
        const val CHUNK = 120
        private const val GRAY4 = 1
        private const val MAX_DIM = 1024
        private const val MAX_CHUNKS = 64
    }
}
