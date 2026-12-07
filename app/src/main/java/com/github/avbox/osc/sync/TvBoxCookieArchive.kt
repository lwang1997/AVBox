package com.github.avbox.osc.sync

import android.os.Environment
import com.github.avbox.osc.util.AppLog
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * TVBox Cookie 目录的「可搬运」视图：把外部存储 `TVBox/`（即
 * `/storage/emulated/0/TVBox/`）下的 cookie / 令牌文件打成 zip，
 * 供多端同步手动备份与恢复（见 [SyncManager.uploadCookies] 与 [SyncManager.downloadSettings]）。
 *
 * 收：目录下全部文件（含 `.aliyun` / `.free_thunder` 这类隐藏令牌文件），子目录一并递归。
 * 不收：`spider.jar` —— 爬虫包约 2MB 且随源分发，各端自己维护，不进备份。
 * 恢复：只覆盖 zip 里出现的文件，**不清空目录** —— 本机的 spider.jar 与备份之外的文件保持原样。
 */
internal object TvBoxCookieArchive {

    private const val DIR_NAME = "TVBox"
    private const val EXCLUDE_NAME = "spider.jar"

    /** 单文件上限：cookie / 令牌文件都是 KB 级，超这个量级多半是误把别的文件放进来了。 */
    private const val MAX_FILE_BYTES = 8L * 1024 * 1024

    private fun rootDir(): File = File(Environment.getExternalStorageDirectory(), DIR_NAME)

    /** 打包整个目录；目录不存在或一个可备份文件都没有时返回 null。 */
    fun exportZip(): ByteArray? {
        val root = rootDir()
        if (!root.isDirectory) return null
        val files = ArrayList<File>()
        collect(root, files)
        if (files.isEmpty()) return null
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zip ->
            for (file in files) {
                val data = try {
                    file.readBytes()
                } catch (th: Throwable) {
                    AppLog.e("TvBoxCookieArchive", th)
                    continue
                }
                val relative = file.relativeTo(root).invariantSeparatorsPath
                zip.putNextEntry(ZipEntry(relative))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    /**
     * 恢复：逐条写入 zip 内的文件（覆盖同名），跳过 `spider.jar` 与越出目录的路径。
     *
     * @return 实际写入的文件数；0 表示 zip 里没有可恢复内容
     */
    fun importZip(bytes: ByteArray): Int {
        val root = rootDir()
        val rootPath = root.canonicalPath + File.separator
        var written = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val name = entry.name
                    val target = File(root, name)
                    val excluded = name.substringAfterLast('/').equals(EXCLUDE_NAME, ignoreCase = true)
                    // 快照可能来自远端 WebDAV，禁掉 `../` 越出 TVBox 目录的路径
                    if (!excluded && target.canonicalPath.startsWith(rootPath)) {
                        try {
                            target.parentFile?.mkdirs()
                            target.outputStream().use { out -> zip.copyTo(out) }
                            written++
                        } catch (th: Throwable) {
                            AppLog.e("TvBoxCookieArchive", th)
                        }
                    } else {
                        AppLog.d("TvBoxCookieArchive", "skip entry $name")
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return written
    }

    private fun collect(dir: File, out: MutableList<File>) {
        dir.listFiles()?.forEach { file ->
            when {
                file.isDirectory -> collect(file, out)
                !file.isFile -> Unit
                file.name.equals(EXCLUDE_NAME, ignoreCase = true) -> Unit
                file.length() > MAX_FILE_BYTES -> Unit
                else -> out.add(file)
            }
        }
    }
}
