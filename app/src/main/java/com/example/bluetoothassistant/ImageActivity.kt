package com.example.bluetoothassistant

import android.graphics.Bitmap
import android.graphics.Color
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.os.Bundle
import android.view.MenuItem
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.example.bluetoothassistant.base.BaseActivity
import com.example.bluetoothassistant.databinding.ActivityImageBinding
import com.example.bluetoothassistant.image.ImageFrameParser
import com.example.bluetoothassistant.image.ImageStore
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 蓝牙图传页：显示最近一张图像（每像素 4 位灰度放大显示），可保存为 PNG。
 */
class ImageActivity : BaseActivity() {

    private lateinit var binding: ActivityImageBinding
    private var current: ImageFrameParser.ImageFrame? = null
    private var good = 0
    private var bad = 0

    private companion object {
        const val SCALE = 6          /* 放大倍数 */
        const val SHARPEN_PASSES = 2 /* 锐化遍数 */
    }

    private val savePngLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
            val frame = current ?: return@registerForActivityResult
            uri ?: return@registerForActivityResult
            runCatching {
                contentResolver.openOutputStream(uri)?.use { out ->
                    toBitmap(frame).compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityImageBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        lifecycleScope.launch {
            ImageStore.stats.collect { (g, b) ->
                good = g
                bad = b
                if (current == null) binding.imageInfo.text = "等待图像…  帧 $g · 坏帧 $b"
            }
        }

        binding.btnHistory.setOnClickListener { showHistory() }

        binding.btnSavePng.setOnClickListener {
            val frame = current ?: return@setOnClickListener
            savePngLauncher.launch("picture_%05d.png".format(frame.seq))
        }

        lifecycleScope.launch {
            ImageStore.latest.collectLatest { frame ->
                current = frame
                if (frame == null) {
                    binding.imageInfo.text = getString(com.example.bluetoothassistant.R.string.image_waiting)
                    binding.imageView.setImageDrawable(null)
                    binding.btnSavePng.isEnabled = false
                } else {
                    binding.imageInfo.text = getString(
                        com.example.bluetoothassistant.R.string.image_info, frame.seq, frame.width, frame.height
                    ) + "  帧 $good · 坏帧 $bad"
                    binding.imageView.setImageBitmap(toBitmap(frame))
                    binding.btnSavePng.isEnabled = true
                }
            }
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    /**
     * 画质处理链：中值去噪 -> 对比度拉满 -> 6 倍双线性放大 -> 两遍 3x3 锐化。
     * 源图只有 4 位灰度，先去噪再锐化，否则噪点会被一起放大。
     */
    private fun toBitmap(frame: ImageFrameParser.ImageFrame): Bitmap {
        val w = frame.width
        val h = frame.height
        val raw = IntArray(w * h) { frame.gray[it].toInt() and 0xff }
        val clean = median3x3(raw, w, h)

        var lo = 255
        var hi = 0
        for (v in clean) {
            if (v < lo) lo = v
            if (v > hi) hi = v
        }
        val span = (hi - lo).coerceAtLeast(1)
        val grey = IntArray(w * h)
        for (i in grey.indices) {
            val g = (((clean[i] - lo) * 255) / span).coerceIn(0, 255)
            grey[i] = Color.rgb(g, g, g)
        }

        val src = Bitmap.createBitmap(grey, w, h, Bitmap.Config.ARGB_8888)
        val sw = w * SCALE
        val sh = h * SCALE
        val big = Bitmap.createScaledBitmap(src, sw, sh, true)
        src.recycle()

        var px = IntArray(sw * sh)
        big.getPixels(px, 0, sw, 0, 0, sw, sh)
        big.recycle()
        repeat(SHARPEN_PASSES) { px = sharpen3x3(px, sw, sh) }
        return Bitmap.createBitmap(px, sw, sh, Bitmap.Config.ARGB_8888)
    }

    /** 3x3 中值滤波：去掉 4 位量化带来的孤立噪点，边缘保留得比均值滤波好。 */
    private fun median3x3(src: IntArray, w: Int, h: Int): IntArray {
        val out = IntArray(src.size)
        val win = IntArray(9)
        for (y in 0 until h) for (x in 0 until w) {
            var n = 0
            for (dy in -1..1) for (dx in -1..1) {
                val yy = (y + dy).coerceIn(0, h - 1)
                val xx = (x + dx).coerceIn(0, w - 1)
                win[n++] = src[yy * w + xx]
            }
            /* 9 个数插入排序取中值 */
            for (a in 1 until 9) {
                val v = win[a]
                var b = a - 1
                while (b >= 0 && win[b] > v) {
                    win[b + 1] = win[b]
                    b--
                }
                win[b + 1] = v
            }
            out[y * w + x] = win[4]
        }
        return out
    }

    /** 3x3 锐化：中心 5、四邻 -1。跑两遍能明显提亮边缘，代价是更容易出硬边。 */
    private fun sharpen3x3(src: IntArray, w: Int, h: Int): IntArray {
        val out = src.copyOf()
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val c = src[row + x] and 0xff
                val sum = 5 * c - (src[row - w + x] and 0xff) - (src[row + w + x] and 0xff) -
                    (src[row + x - 1] and 0xff) - (src[row + x + 1] and 0xff)
                val g = sum.coerceIn(0, 255)
                out[row + x] = Color.rgb(g, g, g)
            }
        }
        return out
    }

    /** 历史列表：选一张显示 */
    private fun showHistory() {
        val list = ImageStore.history.value
        if (list.isEmpty()) return
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        val labels = list.mapIndexed { i, e ->
            "#%d  %s  (序号 %d)".format(i + 1, fmt.format(Date(e.at)), e.frame.seq)
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.image_history))
            .setItems(labels) { _, which ->
                val frame = list[which].frame
                current = frame
                binding.imageView.setImageBitmap(toBitmap(frame))
                binding.btnSavePng.isEnabled = true
                binding.imageInfo.text = getString(
                    com.example.bluetoothassistant.R.string.image_info,
                    frame.seq, frame.width, frame.height
                ) + "  帧 $good · 坏帧 $bad"
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
