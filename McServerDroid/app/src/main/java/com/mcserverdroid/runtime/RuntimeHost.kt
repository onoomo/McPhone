package com.mcserverdroid.runtime

import android.content.Context
import java.io.File

/** 统一构造启动命令、工作目录、环境变量与结果，避免散落在 Activity / Service 中。 */
data class RuntimeSpec(
    val command: List<String>,
    val cwd: File,
    val env: Map<String, String> = emptyMap(),
)

data class RuntimeResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
)

/**
 * 运行时抽象：基线为 [ProotRuntime]（无 root），后续可替换为 Shizuku 等增强实现。
 */
interface RuntimeHost {
    val id: String
    val displayName: String

    fun isAvailable(context: Context): Boolean

    /** 解包并校验 rootfs / JRE；动态落地的二进制需设为只读以兼容 Android 17。 */
    fun prepare(context: Context, onProgress: (String) -> Unit): Result<Unit>

    fun exec(context: Context, spec: RuntimeSpec): RuntimeResult
}
