package com.github.avbox.osc.proxy

import android.content.Context
import com.github.avbox.osc.util.AppLog
import com.google.gson.Gson
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

internal data class PersistedProxyState(
    val settings: ProxySettings = ProxySettings(),
    val profiles: List<ProxyProfile> = emptyList(),
)

/**
 * 代理数据都放在 filesDir/proxy 下：
 * - state.json：开关、当前订阅、分组/节点
 * - profiles/xxx.yaml：订阅原始配置或由分享链接生成的配置
 * - providers/xxx.yaml：预取的 proxy-providers
 * - rules/xxx.mrs：内置的国内直连规则集
 * 这些文件不进 WebDAV 同步，也不进设置备份。
 */
internal class ProxyStore(context: Context) {

    private val appContext = context.applicationContext
    private val gson = Gson()

    val root: File = File(appContext.filesDir, "proxy")
    val profilesDir: File = File(root, "profiles")
    val providersDir: File = File(root, "providers")
    val rulesDir: File = File(root, "rules")
    val logsDir: File = File(root, "logs")
    val configFile: File = File(root, "config.yaml")
    val pidFile: File = File(root, "core.pid")
    val logFile: File = File(logsDir, "core.log")
    private val stateFile: File = File(root, "state.json")

    fun ensureDirs() {
        listOf(root, profilesDir, providersDir, rulesDir, logsDir).forEach { dir ->
            if (!dir.isDirectory && !dir.mkdirs()) {
                AppLog.d("ProxyStore", "cannot create ${dir.absolutePath}")
            }
        }
    }

    /** 内置规则集随 App 打包，运行时复制到 home（mihomo 的 rule-provider 只允许读 home 内路径）。 */
    @Synchronized
    fun ensureRuleAssets() {
        ensureDirs()
        try {
            val names = appContext.assets.list("proxy/rules").orEmpty()
            for (name in names) {
                val target = File(rulesDir, name)
                val assetSize = assetSize("proxy/rules/$name")
                if (target.isFile && target.length() == assetSize) continue
                appContext.assets.open("proxy/rules/$name").use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
            }
        } catch (th: Throwable) {
            AppLog.e("ProxyStore", th)
        }
        try {
            val notice = File(root, "NOTICE.txt")
            if (!notice.isFile) {
                appContext.assets.open("proxy/NOTICE.txt").use { input ->
                    FileOutputStream(notice).use { output -> input.copyTo(output) }
                }
            }
        } catch (th: Throwable) {
            AppLog.e("ProxyStore", th)
        }
    }

    private fun assetSize(path: String): Long {
        return try {
            appContext.assets.openFd(path).use { it.length }
        } catch (th: Throwable) {
            -1L
        }
    }

    fun load(): PersistedProxyState {
        return try {
            if (!stateFile.isFile) return PersistedProxyState()
            val text = stateFile.readText()
            gson.fromJson(text, PersistedProxyState::class.java) ?: PersistedProxyState()
        } catch (th: Throwable) {
            AppLog.e("ProxyStore", th)
            PersistedProxyState()
        }
    }

    @Synchronized
    fun save(state: PersistedProxyState) {
        ensureDirs()
        try {
            val tmp = File(root, "state.json.tmp")
            tmp.writeText(gson.toJson(state))
            if (stateFile.exists() && !stateFile.delete()) {
                stateFile.writeText(gson.toJson(state))
            } else if (!tmp.renameTo(stateFile)) {
                stateFile.writeText(gson.toJson(state))
            }
            tmp.delete()
        } catch (th: Throwable) {
            AppLog.e("ProxyStore", th)
        }
    }

    fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(16)

    fun profileFile(profile: ProxyProfile): File = File(root, profile.fileName)

    fun readProfile(profile: ProxyProfile): String? {
        return try {
            val file = profileFile(profile)
            if (file.isFile) file.readText() else null
        } catch (th: Throwable) {
            AppLog.e("ProxyStore", th)
            null
        }
    }

    fun writeProfile(id: String, text: String): String {
        ensureDirs()
        val relative = "profiles/$id.yaml"
        val file = File(root, relative)
        writeAtomically(file, text)
        return relative
    }

    fun deleteProfile(profile: ProxyProfile) {
        try {
            profileFile(profile).delete()
        } catch (th: Throwable) {
            AppLog.e("ProxyStore", th)
        }
    }

    fun providerFileName(name: String): String {
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(48).ifEmpty { "provider" }
        return "providers/$safe.yaml"
    }

    fun providerFile(name: String): File = File(root, providerFileName(name))

    fun writeProvider(name: String, text: String): String {
        ensureDirs()
        val relative = providerFileName(name)
        writeAtomically(File(root, relative), text)
        return relative
    }

    fun clearProviders() {
        try {
            providersDir.listFiles()?.forEach { it.delete() }
        } catch (th: Throwable) {
            AppLog.e("ProxyStore", th)
        }
    }

    fun writeConfig(text: String) {
        ensureDirs()
        writeAtomically(configFile, text)
    }

    private fun writeAtomically(file: File, text: String) {
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(text)
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                file.writeText(text)
                tmp.delete()
            }
        } catch (th: Throwable) {
            AppLog.e("ProxyStore", th)
        }
    }

    fun logTail(maxLines: Int): String {
        return try {
            if (!logFile.isFile) return ""
            val lines = logFile.readLines()
            lines.takeLast(maxLines).joinToString("\n")
        } catch (th: Throwable) {
            AppLog.e("ProxyStore", th)
            ""
        }
    }
}
