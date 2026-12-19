package com.github.avbox.desktop.data

import android.os.Environment
import com.github.avbox.osc.util.AppLog
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * TVBox Cookie 目录的「可搬运」视图（桌面端实现，与手机端 `TvBoxCookieArchive` 同契约）。
 *
 * 两端凭证目录都是 `~/AVBox/TVBox`，远端文件名也相同（`avbox-cookie-backup.txt`），
 * 因此 app 上传的 Cookie 桌面端能下载，反之亦然。
 *
 * 收：`TVBox/` 下全部文件（含隐藏令牌文件），子目录递归；不收 `spider.jar`（随源分发，各端自己维护）。
 * 恢复：只覆盖 zip 里出现的文件，不清空目录，本机 `spider.jar` 与其它文件保持原样。
 */
internal object DesktopTvBoxCookieArchive {

    private const val DIR_NAME = "TVBox"
    private const val EXCLUDE_NAME = "spider.jar"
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
                    AppLog.e("DesktopTvBoxCookieArchive", th)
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

    /** 恢复：逐条写入 zip 内的文件（覆盖同名），跳过 `spider.jar` 与越出目录的路径。 */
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
                    if (!excluded && target.canonicalPath.startsWith(rootPath)) {
                        try {
                            target.parentFile?.mkdirs()
                            target.outputStream().use { out -> zip.copyTo(out) }
                            written++
                        } catch (th: Throwable) {
                            AppLog.e("DesktopTvBoxCookieArchive", th)
                        }
                    } else {
                        AppLog.d("DesktopTvBoxCookieArchive", "skip entry $name")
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
