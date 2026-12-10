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
    private var lastBadReport = 0L

    private val parser = ImageFrameParser(
        { frame -> ImageStore.put(frame) },
        { bad ->
            ImageStore.bad()
            /* 每秒最多打一条：给出本机算的 CRC 和收到的 CRC。
             * 两者互为字节翻转说明是字节序/范围问题，完全不同说明是链路丢字节。 */
            val now = System.currentTimeMillis()
            if (now - lastBadReport >= 1000) {
                lastBadReport = now
                val line = "\r\n[img bad] seq=${bad.seq} len=${bad.len} " +
                    "calc=${"%08X".format(bad.calc)} got=${"%08X".format(bad.sent)}\r\n"
                _text.tryEmit(line.toByteArray())
            }
        }
    )

    fun start(connection: ConnectionManager) {
        if (started) return
        started = true
        scope.launch {
            connection.incoming.collect { data ->
                val rest = parser.feed(data)
                if (rest.isNotEmpty()) _text.tryEmit(rest)
            }
        }
    }
}
