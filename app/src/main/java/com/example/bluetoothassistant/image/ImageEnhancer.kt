package com.example.bluetoothassistant.image

import android.graphics.Bitmap
import android.graphics.Color

/** 4 位灰度小图的显示增强：拉满对比度、4 倍双线性放大、一次 3x3 锐化。图传页和遥控页共用。 */
object ImageEnhancer {
    private const val SCALE = 4

    /** enhance = false 时只放大，不拉对比度也不锐化，方便看原始画面 */
    fun toBitmap(frame: ImageFrameParser.ImageFrame, enhance: Boolean = true): Bitmap {
        val w = frame.width
        val h = frame.height
        var lo = 255
        var hi = 0
        for (b in frame.gray) {
            val g = b.toInt() and 0xff
            if (g < lo) lo = g
            if (g > hi) hi = g
        }
        val span = (hi - lo).coerceAtLeast(1)
        val small = IntArray(w * h)
        for (i in small.indices) {
            val raw = frame.gray[i].toInt() and 0xff
            val g = if (enhance) (((raw - lo) * 255) / span).coerceIn(0, 255) else raw
            small[i] = Color.rgb(g, g, g)
        }
        val src = Bitmap.createBitmap(small, w, h, Bitmap.Config.ARGB_8888)
        val sw = w * SCALE
        val sh = h * SCALE
        val big = Bitmap.createScaledBitmap(src, sw, sh, true)
        src.recycle()
        if (!enhance) return big

        val inPx = IntArray(sw * sh)
        big.getPixels(inPx, 0, sw, 0, 0, sw, sh)
        big.recycle()
        val outPx = inPx.copyOf()
        for (y in 1 until sh - 1) {
            val row = y * sw
            for (x in 1 until sw - 1) {
                val c = inPx[row + x] and 0xff
                val sum = 5 * c - (inPx[row - sw + x] and 0xff) - (inPx[row + sw + x] and 0xff) -
                    (inPx[row + x - 1] and 0xff) - (inPx[row + x + 1] and 0xff)
                val g = sum.coerceIn(0, 255)
                outPx[row + x] = Color.rgb(g, g, g)
            }
        }
        return Bitmap.createBitmap(outPx, sw, sh, Bitmap.Config.ARGB_8888)
    }
}
