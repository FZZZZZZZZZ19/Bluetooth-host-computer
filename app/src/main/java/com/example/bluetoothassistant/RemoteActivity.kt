package com.example.bluetoothassistant

import android.os.Bundle
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import androidx.lifecycle.lifecycleScope
import com.example.bluetoothassistant.base.BaseActivity
import com.example.bluetoothassistant.bluetooth.ConnectionManager
import com.example.bluetoothassistant.bluetooth.IncomingRouter
import com.example.bluetoothassistant.databinding.ActivityRemoteBinding
import com.example.bluetoothassistant.image.ImageStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 遥控页：上方显示与终端相同的接收文本，下方方向键 + START。
 * 按住方向键期间每 300 ms 重发一次（固件 800 ms 无命令即停），松手发送 S。
 * START 发送 P，让车按主菜单 start 的流程进入巡线。
 */
class RemoteActivity : BaseActivity() {

    private lateinit var binding: ActivityRemoteBinding
    private val connection: ConnectionManager get() = (application as App).connectionManager
    private var repeatJob: Job? = null

    private val logBuilder = StringBuilder()
    private var renderPending = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRemoteBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        bindHold(binding.btnUp, "F")
        bindHold(binding.btnDown, "B")
        bindHold(binding.btnLeft, "L")
        bindHold(binding.btnRight, "R")
        binding.btnStart.setOnClickListener {
            send("P")
            binding.hint.text = getString(R.string.remote_starting)
        }

        /* STOP：遥控和巡线时都能立即停车 */
        binding.btnStop.setOnClickListener {
            repeatJob?.cancel()
            repeatJob = null
            send("X")
            binding.hint.text = getString(R.string.remote_stopped)
        }

        lifecycleScope.launch {
            ImageStore.stats.collect { (ok, bad) ->
                binding.stats.text = getString(R.string.remote_stats, ok, bad)
            }
        }

        lifecycleScope.launch {
            /* 和终端页同一路文本：图像帧已被 IncomingRouter 消费，这里只收到文本与统计行 */
            IncomingRouter.text.collect { data -> appendText(data) }
        }
    }

    /**
     * 追加接收文本并滚到最底部，新数据永远显示在视野里。
     * 数据可能又密又碎，合并 100 ms 内的多次更新只重绘一次。
     */
    private fun appendText(data: ByteArray) {
        logBuilder.append(String(data, Charsets.UTF_8))
        if (logBuilder.length > MAX_LOG_CHARS) {
            logBuilder.delete(0, logBuilder.length - MAX_LOG_CHARS)
        }
        if (!renderPending) {
            renderPending = true
            binding.logView.postDelayed({
                renderPending = false
                binding.logView.text = logBuilder.toString()
                binding.logScroll.fullScroll(View.FOCUS_DOWN)
            }, 100)
        }
    }

    /** 按住持续发，松手发 S。 */
    private fun bindHold(view: View, cmd: String) {
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    repeatJob?.cancel()
                    send(cmd)
                    binding.hint.text = getString(R.string.remote_moving, cmd)
                    repeatJob = lifecycleScope.launch {
                        while (isActive) {
                            delay(300)
                            send(cmd)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    repeatJob?.cancel()
                    repeatJob = null
                    send("S")
                    binding.hint.text = getString(R.string.remote_stopped)
                    true
                }
                else -> false
            }
        }
    }

    /**
     * 命令帧：$ 开头 + 命令字符 + 两位十六进制校验(字符 ^ 0x5A) + CRLF。
     * 固件校验不过就丢弃，避免半截数据被误当成命令。
     */
    private fun send(cmd: String) {
        val c = cmd[0]
        val chk = (c.code xor 0x5A) and 0xFF
        val frame = "$" + c + "%02X".format(chk) + "\r\n"
        connection.send(frame.toByteArray())
    }

    override fun onPause() {
        super.onPause()
        repeatJob?.cancel()
        repeatJob = null
        send("S")   /* 离开页面一定停车 */
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    companion object {
        /** 遥控页只保留最近这些字符，防止长时间运行把内存撑大 */
        private const val MAX_LOG_CHARS = 20_000
    }
}
