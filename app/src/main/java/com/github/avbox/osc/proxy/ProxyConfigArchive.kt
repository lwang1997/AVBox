package com.github.avbox.osc.proxy

import com.github.avbox.osc.util.AppLog
import java.io.File

/**
 * 代理配置的「可搬运」视图：把 `filesDir/proxy` 下决定"代理长什么样"的文件摊成
 * 「相对路径 -> 文本」，供本地备份（SyncBackup）与设置同步（SyncManager）复用。
 *
 * 收：`state.json`（开关 / 订阅列表 / 当前分组与节点 / 直连表）、
 * `profiles` 与 `providers` 两个目录下的 yaml（订阅原文、已拉取的 provider 缓存）。
 * 不收：
 *  - `config.yaml` —— 每次启动按本机端口与控制端口密钥重新渲染的产物，搬过去就是错的
 *  - `rules` 目录下的 mrs 规则集 —— 随 App 打包，[ProxyStore.ensureRuleAssets] 会按需补齐
 *  - `logs/`、`core.pid`、`*.tmp` —— 运行态
 */
internal object ProxyConfigArchive {

    const val FILE_STATE = "state.json"

    private const val DIR_PROFILES = "profiles"
    private const val DIR_PROVIDERS = "providers"

    /** 单文件上限：订阅 yaml 正常几十 KB ~ 几 MB，超这个量级的多半是误把别的文件带进来。 */
    private const val MAX_FILE_BYTES = 8L * 1024 * 1024

    fun read(root: File): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        readOne(root, FILE_STATE)?.let { out[FILE_STATE] = it }
        listOf(DIR_PROFILES, DIR_PROVIDERS).forEach { dirName ->
            File(root, dirName).listFiles().orEmpty().forEach { file ->
                if (!file.isFile || !file.name.endsWith(".yaml", ignoreCase = true)) return@forEach
                readOne(root, "$dirName/${file.name}")?.let { out["$dirName/${file.name}"] = it }
            }
        }
        return out
    }

    /**
     * 整体替换：先清空本地 `profiles` / `providers`，再逐条写入，`state.json` 放最后 ——
     * 中途失败也不会留下"state 指向不存在的订阅"。
     *
     * 只有真的带来订阅/缓存文件时才清空目录：只含 `state.json` 的快照（旧格式或裁剪过的备份）
     * 只恢复开关与选择，不动本地订阅。
     *
     * @return 写入成功的文件数；0 表示没有可恢复内容
     */
    fun write(root: File, files: Map<String, String>): Int {
        val stateText = files[FILE_STATE]
        val payload = files.filterKeys { it != FILE_STATE && isAllowed(it) }
        if (stateText == null && payload.isEmpty()) return 0
        if (payload.isNotEmpty()) {
            File(root, DIR_PROFILES).listFiles()?.forEach { it.delete() }
            File(root, DIR_PROVIDERS).listFiles()?.forEach { it.delete() }
        }
        var written = 0
        payload.forEach { (rel, text) -> if (writeOne(root, rel, text)) written++ }
        if (stateText != null && writeOne(root, FILE_STATE, stateText)) written++
        return written
    }

    private fun isAllowed(relative: String): Boolean =
        (relative.startsWith("$DIR_PROFILES/") || relative.startsWith("$DIR_PROVIDERS/")) &&
            relative.endsWith(".yaml", ignoreCase = true) &&
            relative.count { it == '/' } == 1

    private fun readOne(root: File, relative: String): String? {
        val file = File(root, relative)
        if (!file.isFile || file.length() !in 1..MAX_FILE_BYTES) return null
        return try {
            file.readText()
        } catch (th: Throwable) {
            AppLog.e("ProxyConfigArchive", th)
            null
        }
    }

    private fun writeOne(root: File, relative: String, text: String): Boolean {
        return try {
            val target = File(root, relative)
            // 快照可能来自远端 WebDAV 或用户挑的 zip，禁掉越出 proxy 目录的路径
            if (!target.canonicalPath.startsWith(root.canonicalPath + File.separator)) {
                AppLog.d("ProxyConfigArchive", "skip illegal path $relative")
                return false
            }
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.writeText(text)
            // 先 rename（POSIX/Android 上是原子覆盖），失败才退回原地写。
            // 不要先删目标：会留出"文件不存在"的窗口，并发读 state.json 会读到空/半截。
            if (!tmp.renameTo(target)) {
                target.writeText(text)
                tmp.delete()
            }
            true
        } catch (th: Throwable) {
            AppLog.e("ProxyConfigArchive", th)
            false
        }
    }
}
