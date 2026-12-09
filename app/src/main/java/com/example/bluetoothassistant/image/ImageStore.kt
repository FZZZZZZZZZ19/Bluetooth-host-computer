package com.example.bluetoothassistant.image

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 最近一张图像，供图像页显示（进程内，只保留最新一张） */
object ImageStore {
    private val _latest = MutableStateFlow<ImageFrameParser.ImageFrame?>(null)
    val latest: StateFlow<ImageFrameParser.ImageFrame?> = _latest.asStateFlow()

    fun put(frame: ImageFrameParser.ImageFrame) {
        _latest.value = frame
    }
}
