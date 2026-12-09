package com.example.bluetoothassistant

import android.graphics.Bitmap
import android.graphics.Color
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

    private fun toBitmap(frame: ImageFrameParser.ImageFrame): Bitmap {
        val px = IntArray(frame.width * frame.height)
        for (i in px.indices) {
            val g = frame.gray[i].toInt() and 0xff
            px[i] = Color.rgb(g, g, g)
        }
        return Bitmap.createBitmap(px, frame.width, frame.height, Bitmap.Config.ARGB_8888)
    }
}
