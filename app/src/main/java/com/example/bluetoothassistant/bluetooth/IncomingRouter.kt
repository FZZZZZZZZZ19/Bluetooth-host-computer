package com.example.bluetoothassistant.bluetooth

import com.example.bluetoothassistant.image.ImageFrameParser
import com.example.bluetoothassistant.image.ImageStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * 应用级接收路由：一直消费蓝牙数据，把图像帧交给 ImageStore，其余文本转发给终端页。
 *
 * 以前解析器挂在终端页里，从首页直接进「遥控」时终端没运行，数据没人取，遥控页就永远没有画面。
 */
object IncomingRouter {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _text = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
    val text: SharedFlow<ByteArray> = _text.asSharedFlow()
    private var started = false
    private var conn: ConnectionManager? = null
    private var lastBadReport = 0L
    private var lastStatReport = 0L
    private var lastRetrySeq = -1

    private val parser = ImageFrameParser(
        { frame -> ImageStore.put(frame) },
        { bad ->
            ImageStore.bad()
            /* 每秒最多打一条坏块信息，带上两个 CRC 值 */
            val now = System.currentTimeMillis()
            if (now - lastBadReport >= 1000) {
                lastBadReport = now
                val line = "\r\n[img bad] seq=${bad.seq} idx=${bad.index} ${bad.reason} " +
                    "calc=%04X got=%04X\r\n".format(bad.calc, bad.got)
                _text.tryEmit(line.toByteArray())
            }
        },
        onMissing = { seq, missing ->
            /* 点名要缺的块：固件按 'R<seq4><idx2>' 重发一次，丢了也不影响别人 */
            conn?.let { c ->
                if (seq == lastRetrySeq) return@let
                lastRetrySeq = seq
                for (idx in missing.take(MAX_RETRY_PER_FRAME)) {
                    c.send("R%04X%02X\n".format(seq, idx).toByteArray())
                }
            }
        }
    )

    /** 每 2 秒一行统计：好块 / 坏块 / 完整帧，链路质量一眼可见 */
    private fun reportStats() {
        val now = System.currentTimeMillis()
        if (now - lastStatReport < 2000) return
        if (parser.chunksOk == 0 && parser.chunksBad == 0) return
        lastStatReport = now
        val line = "\r\n[img] ok=${parser.chunksOk} bad=${parser.chunksBad} " +
            "frames=${ImageStore.stats.value.first}\r\n"
        _text.tryEmit(line.toByteArray())
    }

    fun start(connection: ConnectionManager) {
        if (started) return
        started = true
        conn = connection
        scope.launch {
            connection.incoming.collect { data ->
                val rest = parser.feed(data)
                if (rest.isNotEmpty()) _text.tryEmit(rest)
                reportStats()
            }
        }
    }

    private const val MAX_RETRY_PER_FRAME = 12
}
