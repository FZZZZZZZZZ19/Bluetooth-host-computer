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
        const val SCALE = 4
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

    /** 4 位灰度动态范围小、原尺寸也小：先拉满对比度，再 4 倍双线性放大，最后锐化边缘。 */
    private fun toBitmap(frame: ImageFrameParser.ImageFrame): Bitmap {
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
            val g = (((frame.gray[i].toInt() and 0xff) - lo) * 255 / span).coerceIn(0, 255)
            small[i] = Color.rgb(g, g, g)
        }
        val src = Bitmap.createBitmap(small, w, h, Bitmap.Config.ARGB_8888)
        val sw = w * SCALE
        val sh = h * SCALE
        val big = Bitmap.createScaledBitmap(src, sw, sh, true)
        src.recycle()

        /* 3x3 锐化（unsharp 近似）：中心 5，四邻 -1 */
        val inPx = IntArray(sw * sh)
        big.getPixels(inPx, 0, sw, 0, 0, sw, sh)
        big.recycle()
        val outPx = inPx.copyOf()
        for (y in 1 until sh - 1) {
            val row = y * sw
            for (x in 1 until sw - 1) {
                val c = inPx[row + x] and 0xff
                val sum = 5 * c -
                    (inPx[row - sw + x] and 0xff) - (inPx[row + sw + x] and 0xff) -
                    (inPx[row + x - 1] and 0xff) - (inPx[row + x + 1] and 0xff)
                val g = sum.coerceIn(0, 255)
                outPx[row + x] = Color.rgb(g, g, g)
            }
        }
        return Bitmap.createBitmap(outPx, sw, sh, Bitmap.Config.ARGB_8888)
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
