package com.example.bluetoothassistant.image

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 最近一张图像与接收统计，供图像页显示（进程内，只保留最新一张） */
object ImageStore {
    private val _latest = MutableStateFlow<ImageFrameParser.ImageFrame?>(null)
    val latest: StateFlow<ImageFrameParser.ImageFrame?> = _latest.asStateFlow()

    /** 成功解析的帧数 / CRC 校验失败的帧数：坏了说明链路丢字节，不是格式问题 */
    private val _stats = MutableStateFlow(0 to 0)
    val stats: StateFlow<Pair<Int, Int>> = _stats.asStateFlow()

    private var good = 0
    private var bad = 0

    fun put(frame: ImageFrameParser.ImageFrame) {
        good++
        _stats.value = good to bad
        _latest.value = frame
    }

    fun bad() {
        bad++
        _stats.value = good to bad
    }
}
