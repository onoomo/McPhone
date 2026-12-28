package com.mcserverdroid.runtime

import android.content.Context
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 按需下载并安装 Termux OpenJDK 25 (aarch64，bionic 链接，全部 ELF 已 16KB 对齐)。
 *
 * 选择 bionic JRE 而非 glibc JRE 的原因：无需额外 glibc rootfs，App APK 保持小体积；
 * 配合 proot 的路径绑定即可满足 JRE 内硬编码的 /data/data/com.termux/files/usr 路径。
 */
object JreInstaller {
    private const val JRE_VERSION = "25.0.5.1"
    private const val DEB_NAME = "openjdk-25_${JRE_VERSION}_aarch64.deb"
    private const val DEB_SIZE = 116_679_404L
    private const val TAR_PREFIX = "./data/data/com.termux/files/usr/"

    private val MIRRORS = listOf(
        "https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main/pool/main/o/openjdk-25/$DEB_NAME",
        "https://packages.termux.dev/apt/termux-main/pool/main/o/openjdk-25/$DEB_NAME",
    )

    fun usrDir(context: Context): File =
        File(com.mcserverdroid.system.StorageRouter.runtimeDir(context), "usr")

    fun jreDir(context: Context): File =
        File(usrDir(context), "lib/jvm/java-25-openjdk")

    private fun marker(context: Context): File = File(jreDir(context), ".installed-$JRE_VERSION")

    fun isInstalled(context: Context): Boolean =
        marker(context).isFile && File(jreDir(context), "bin/java").isFile

    fun ensureInstalled(context: Context, onProgress: (String) -> Unit) {
        if (isInstalled(context)) {
            onProgress("JRE 25 已安装：$JRE_VERSION")
            return
        }
        val deb = File(com.mcserverdroid.system.StorageRouter.cacheDir(context), DEB_NAME)
        if (!deb.isFile || deb.length() != DEB_SIZE) {
            download(deb, onProgress)
        }
        onProgress("解包 OpenJDK 25（data.tar.xz）...")
        val usr = usrDir(context)
        makeWritable(usr)
        usr.mkdirs()
        extractDeb(deb, usr, context)
        marker(context).writeText(JRE_VERSION)
        makeReadOnly(usr)
        onProgress("JRE 25 安装完成，已设为只读")
    }

    private fun download(target: File, onProgress: (String) -> Unit) {
        var lastError: IOException? = null
        for (url in MIRRORS) {
            try {
                onProgress("下载 OpenJDK 25（约 111 MB）...")
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.instanceFollowRedirects = true
                conn.connect()
                if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                    throw IOException("HTTP ${conn.responseCode}: $url")
                }
                val expected = conn.contentLengthLong
                FileOutputStream(target).use { out ->
                    BufferedInputStream(conn.inputStream, 64 * 1024).use { input ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        var lastReport = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            total += n
                            if (total - lastReport >= 20L * 1024 * 1024) {
                                lastReport = total
                                val pct = if (expected > 0) (total * 100 / expected) else 0
                                onProgress("下载 OpenJDK 25：$pct%")
                            }
                        }
                    }
                }
                if (target.length() != DEB_SIZE) {
                    target.delete()
                    throw IOException("文件大小不符：${target.length()} != $DEB_SIZE")
                }
                return
            } catch (e: IOException) {
                lastError = e
                target.delete()
            }
        }
        throw lastError ?: IOException("下载失败")
    }

    /** 读取 ar 归档中的 data.tar.xz 成员并解压到 usr 目录。 */
    private fun extractDeb(deb: File, usr: File, context: Context) {
        val tarXz = File(com.mcserverdroid.system.StorageRouter.cacheDir(context), "data.tar.xz")
        try {
            FileOutputStream(tarXz).use { out ->
                deb.inputStream().use { input ->
                    val magic = ByteArray(8)
                    readExactly(input, magic)
                    if (magic.copyOf(8).toString(Charsets.US_ASCII) != "!<arch>\n") {
                        throw IOException("不是有效的 ar 归档")
                    }
                    while (true) {
                        val header = ByteArray(60)
                        if (!readExactlyOrEof(input, header)) break
                        // Termux 生成的 deb 使用 BSD 风格 ar 成员名（尾部带 '/'）
                        val name = String(header, 0, 16, Charsets.US_ASCII).trim().trimEnd('/')
                        val size = String(header, 48, 10, Charsets.US_ASCII).trim().toLong()
                        if (name == "data.tar.xz") {
                            copyN(input, out, size)
                            break
                        }
                        skipN(input, size + (size % 2))
                    }
                }
            }
            tarXz.inputStream().use { fis ->
                XZCompressorInputStream(fis).use { xz ->
                    TarArchiveInputStream(xz).use { tar ->
                        while (true) {
                            val entry = tar.nextTarEntry ?: break
                            if (!entry.isFile) continue
                            // 只取 usr 下的文件，丢弃控制文件等
                            val relative = entry.name.removePrefix(TAR_PREFIX)
                            if (relative == entry.name || relative.startsWith("../")) continue
                            val dest = File(usr, relative).canonicalFile
                            if (!dest.path.startsWith(usr.canonicalPath + File.separator)) {
                                throw IOException("非法归档路径：${entry.name}")
                            }
                            dest.parentFile?.mkdirs()
                            FileOutputStream(dest).use { out -> tar.copyTo(out) }
                        }
                    }
                }
            }
        } finally {
            tarXz.delete()
        }
    }

    private fun readExactly(input: InputStream, buf: ByteArray) {
        if (!readExactlyOrEof(input, buf)) throw IOException("归档意外结束")
    }

    private fun readExactlyOrEof(input: InputStream, buf: ByteArray): Boolean {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n < 0) return false
            off += n
        }
        return true
    }

    private fun copyN(input: InputStream, out: FileOutputStream, count: Long) {
        var remaining = count
        val buf = ByteArray(64 * 1024)
        while (remaining > 0) {
            val n = input.read(buf, 0, minOf(remaining, buf.size.toLong()).toInt())
            if (n < 0) throw IOException("归档意外结束")
            out.write(buf, 0, n)
            remaining -= n
        }
    }

    private fun skipN(input: InputStream, count: Long) {
        var remaining = count
        val buf = ByteArray(64 * 1024)
        while (remaining > 0) {
            val n = input.read(buf, 0, minOf(remaining, buf.size.toLong()).toInt())
            if (n < 0) throw IOException("归档意外结束")
            remaining -= n
        }
    }

    /** Android 17 要求动态加载的原生文件只读（DCL）。 */
    fun makeReadOnly(dir: File) {
        dir.walkBottomUp().forEach { it.setReadOnly() }
    }

    private fun makeWritable(dir: File) {
        dir.walkTopDown().forEach {
            it.setWritable(true)
            it.setExecutable(true, false)
        }
    }
}
