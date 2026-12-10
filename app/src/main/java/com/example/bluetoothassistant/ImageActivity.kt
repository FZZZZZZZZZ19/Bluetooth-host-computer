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
import com.example.bluetoothassistant.image.ImageEnhancer
import com.example.bluetoothassistant.image.ImageStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 蓝牙图传页：显示最近一张图像（每像素 4 位灰度放大显示），可保存为 PNG。
 */
class ImageActivity : BaseActivity() {

    private lateinit var binding: ActivityImageBinding
    private var current: ImageFrameParser.ImageFrame? = null
    private var good = 0
    private var bad = 0
    private var decodeJob: Job? = null
    /** true = 锐化+对比度，false = 原图直接放大 */
    private var enhanced = true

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

        binding.btnMode.setOnClickListener {
            enhanced = !enhanced
            updateModeLabel()
            current?.let { showAsync(it) }
        }
        updateModeLabel()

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
                    showAsync(frame)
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

    private fun toBitmap(frame: ImageFrameParser.ImageFrame): Bitmap = ImageEnhancer.toBitmap(frame, enhanced)

    private fun updateModeLabel() {
        binding.btnMode.text = getString(if (enhanced) R.string.image_sharp_on else R.string.image_sharp_off)
    }

    /** 解码与锐化放到后台线程，主线程只负责设置图片。 */
    private fun showAsync(frame: ImageFrameParser.ImageFrame) {
        decodeJob?.cancel()
        decodeJob = lifecycleScope.launch {
            val bmp = withContext(Dispatchers.Default) { ImageEnhancer.toBitmap(frame, enhanced) }
            if (isActive) binding.imageView.setImageBitmap(bmp)
        }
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
                showAsync(frame)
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
