package com.mcserverdroid.runtime

import android.content.Context
import android.os.Build
import com.mcserverdroid.system.StorageRouter
import java.io.File
import java.io.FileOutputStream

/**
 * P0.2 运行时：无 root 的 proot + Termux bionic OpenJDK 25。
 *
 * 关键约束：
 * - Android 10+ W^X 禁止 execve 应用可写目录中的文件；将 libproot.so 与
 *   libproot_loader.so 随 APK 放进 nativeLibraryDir（apk_data_file，允许 execve），
 *   并通过 PROOT_LOADER 环境变量由 loader 加载 JRE 与服务端二进制。
 * - JRE 内 RUNPATH 硬编码 /data/data/com.termux/files/usr/...，
 *   通过 proot -b 将私有 usr 目录绑定到该路径，无需重链接任何 ELF。
 * - proot 本体依赖 libtalloc.so.2 / libandroid-shmem.so，在 proot 启动前由
 *   宿主 linker 通过 LD_LIBRARY_PATH 从私有目录加载。
 */
class ProotRuntime : RuntimeHost {
    override val id: String = "proot"
    override val displayName: String = "proot 基线（无 root，JRE 25）"

    override fun isAvailable(context: Context): Boolean {
        val isArm64 = Build.SUPPORTED_ABIS.contains("arm64-v8a")
        val libDir = File(context.applicationInfo.nativeLibraryDir)
        val prootOk = File(libDir, "libproot.so").isFile &&
            File(libDir, "libproot_loader.so").isFile
        return isArm64 && prootOk && StorageRouter.dataRoot(context).canWrite()
    }

    override fun prepare(context: Context, onProgress: (String) -> Unit): Result<Unit> =
        runCatching {
            if (!isAvailable(context)) error("nativeLibraryDir 缺少 proot/loader 或设备非 arm64")
            val usrLib = File(JreInstaller.usrDir(context), "lib")
            usrLib.mkdirs()
            extractRuntimeLibs(context, usrLib)
            JreInstaller.ensureInstalled(context, onProgress)
        }

    override fun exec(context: Context, spec: RuntimeSpec): RuntimeResult {
        val libDir = File(context.applicationInfo.nativeLibraryDir)
        val proot = File(libDir, "libproot.so")
        val loader = File(libDir, "libproot_loader.so")
        val usr = JreInstaller.usrDir(context)
        val usrLib = File(usr, "lib")
        val home = File(StorageRouter.runtimeDir(context), "home").also { it.mkdirs() }
        val cache = File(StorageRouter.cacheDir(context), "proot_tmp").also { it.mkdirs() }

        val cmd = buildList {
            add(proot.absolutePath)
            add("--kill-on-exit")
            add("-0")
            add("-b"); add("/system:/system")
            add("-b"); add("/vendor:/vendor")
            add("-b"); add("/dev:/dev")
            add("-b"); add("/proc:/proc")
            add("-b"); add("/sys:/sys")
            if (File("/apex").exists()) {
                add("-b"); add("/apex:/apex")
            }
            if (File("/linkerconfig/ld.config.txt").exists()) {
                add("-b"); add("/linkerconfig/ld.config.txt:/linkerconfig/ld.config.txt")
            }
            add("-b"); add("${usr.absolutePath}:/data/data/com.termux/files/usr")
            add("-b"); add("${home.absolutePath}:/data/data/com.termux/files/home")
            add("-b"); add("${cache.absolutePath}:/tmp")
            add("-e"); add("PROOT_LOADER=${loader.absolutePath}")
            add("-e"); add("LD_LIBRARY_PATH=/data/data/com.termux/files/usr/lib:/data/data/com.termux/files/usr/lib/jvm/java-25-openjdk/lib")
            add("-e"); add("HOME=/data/data/com.termux/files/home")
            add("-e"); add("TMPDIR=/tmp")
            add("--cwd=/data/data/com.termux/files/home")
            addAll(spec.command)
        }

        val pb = ProcessBuilder(cmd).directory(spec.cwd)
        pb.environment()["LD_LIBRARY_PATH"] = usrLib.absolutePath
        pb.environment()["PROOT_LOADER"] = loader.absolutePath
        pb.environment()["PROOT_TMP_DIR"] = cache.absolutePath
        spec.env.forEach { (k, v) -> pb.environment()[k] = v }

        val process = pb.start()
        val stdout = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val stderr = process.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val exitCode = process.waitFor()
        return RuntimeResult(exitCode, stdout, stderr)
    }

    private fun extractRuntimeLibs(context: Context, usrLib: File) {
        val names = listOf("libtalloc.so.2", "libandroid-shmem.so", "libandroid-spawn.so")
        for (name in names) {
            val dest = File(usrLib, name)
            if (dest.isFile && dest.length() > 0) continue
            context.assets.open("runtime/$name").use { input ->
                FileOutputStream(dest).use { out -> input.copyTo(out) }
            }
            dest.setReadOnly()
            dest.setExecutable(true, false)
        }
    }

    companion object {
        const val JAVA_BIN = "/data/data/com.termux/files/usr/lib/jvm/java-25-openjdk/bin/java"
    }
}
