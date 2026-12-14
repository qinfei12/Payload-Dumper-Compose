package com.rcmiku.payload.dumper.compose.utils

/**
 * 保存当前解析用的数据源，供 DumpUtil 在导出分区时随机读取。
 * 每次重新解析时关闭上一个数据源，避免 fd 泄漏。
 */
object RandomAccessFileUtil {

    private var current: SeekableSource? = null

    lateinit var source: SeekableSource
        private set

    fun init(source: SeekableSource) {
        runCatching { current?.close() }
        this.source = source
        this.current = source
    }
}
