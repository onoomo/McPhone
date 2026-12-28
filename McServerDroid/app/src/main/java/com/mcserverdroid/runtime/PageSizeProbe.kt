package com.mcserverdroid.runtime

/**
 * 通过 native sysconf(_SC_PAGESIZE) 读取内核实际内存页大小。
 * 4KB 设备上返回 4096，16KB 设备上返回 16384。
 * 该库同时作为 16KB 对齐构建链路（NDK r28c + 未压缩 .so + zipalign -P 16）的验证载体。
 */
object PageSizeProbe {
    init {
        System.loadLibrary("page_probe")
    }

    external fun nativePageSize(): Int

    val pageSize: Int
        get() = nativePageSize()

    val is16KbPageSize: Boolean
        get() = pageSize == 16384
}
