package com.github.avbox.desktop.data

import com.github.avbox.shared.core.PlatformEnv
import com.google.gson.JsonParser
import java.io.File

/**
 * jar 配置中心里的「多线程代理模式」（`config.json` 的 `proxyMode`）。
 *
 * 手机端这个开关决定用哪个本地代理引擎：
 *  - `Go多线程`：jar 的 `Init` 会下载并执行 `pvideo-<abi>` 原生可执行文件（只有 Android ABI）；
 *  - `Java多线程`：纯 Java 的代理分支。
 *
 * Windows 上两者都跑不起来（没有对应的原生二进制，也没有 jar 期望的 Android 运行时），
 * 所以桌面端把它们的**语义**映射到自己的拉流并发：`Go多线程` = 高性能（用满 jar 建议的并发），
 * `Java多线程` = 稳定（压到 2 路，避免 CDN 限速抖动）。
 */
object DesktopProxyEngine {

    private const val JAVA = "Java多线程"

    /** jar 的配置文件：`Context.filesDir/Pizazz/config.json`。 */
    private fun configFile(): File = File(PlatformEnv.filesDir, "Pizazz/config.json")

    fun proxyMode(): String = runCatching {
        val file = configFile()
        if (!file.isFile) return@runCatching ""
        val root = JsonParser.parseString(file.readText())
        if (!root.isJsonObject) return@runCatching ""
        root.asJsonObject.get("proxyMode")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
    }.getOrDefault("")

    /**
     * 把 jar 给的建议并发数按当前引擎压到桌面端的上限：
     * `Java多线程`（稳定）最多 2 路，其余（`Go多线程`）最多 4 路。
     */
    fun limitThreads(suggested: Int): Int {
        val value = if (suggested <= 0) 3 else suggested
        return value.coerceIn(1, if (proxyMode() == JAVA) 2 else 4)
    }
}
