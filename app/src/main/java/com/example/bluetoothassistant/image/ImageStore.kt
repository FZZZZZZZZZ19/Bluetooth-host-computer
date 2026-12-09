package com.example.bluetoothassistant.image

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 最近一张图像、历史列表与接收统计，供图像页显示（进程内，保留最近 20 张） */
object ImageStore {
    /** 一条历史记录：图像 + 收到的时间（毫秒） */
    data class Entry(val frame: ImageFrameParser.ImageFrame, val at: Long)

    private val _latest = MutableStateFlow<ImageFrameParser.ImageFrame?>(null)
    val latest: StateFlow<ImageFrameParser.ImageFrame?> = _latest.asStateFlow()

    private val _history = MutableStateFlow<List<Entry>>(emptyList())
    val history: StateFlow<List<Entry>> = _history.asStateFlow()

    /** 成功解析的帧数 / CRC 校验失败的帧数：坏了说明链路丢字节，不是格式问题 */
    private val _stats = MutableStateFlow(0 to 0)
    val stats: StateFlow<Pair<Int, Int>> = _stats.asStateFlow()

    private val entries = ArrayDeque<Entry>()
    private var good = 0
    private var bad = 0

    private const val MAX_HISTORY = 20

    fun put(frame: ImageFrameParser.ImageFrame) {
        good++
        entries.addLast(Entry(frame, System.currentTimeMillis()))
        while (entries.size > MAX_HISTORY) entries.removeFirst()
        _history.value = entries.toList()
        _stats.value = good to bad
        _latest.value = frame
    }

    fun bad() {
        bad++
        _stats.value = good to bad
    }
}
