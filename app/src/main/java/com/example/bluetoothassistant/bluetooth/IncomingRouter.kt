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
    private val parser = ImageFrameParser({ frame -> ImageStore.put(frame) }, { ImageStore.bad() })
    private val _text = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
    val text: SharedFlow<ByteArray> = _text.asSharedFlow()
    private var started = false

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
