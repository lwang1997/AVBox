package com.github.avbox.osc.proxy

/**
 * 顶层选择器名。规则固定 MATCH 到它，切换分组只是让它改指另一个成员
 * （PUT /proxies/AVBOX），内核不用重启，正在播的视频不会断。
 */
// T1：MihomoConfigBuilder / ProxyController 在 :app 侧跨模块引用 → public
const val TOP_GROUP = "AVBOX"

/**
 * 内置的持久自动选择分组：url-test 组，内核按 interval 自己测速切到最快的节点。
 * 放在配置层而不是 UI 层拼名字，是为了让 EngineApi.proxies() 原样带回给分组列表。
 */
const val AUTO_GROUP = "自动选择"

/** 订阅/单条链接的来源类型。 */
enum class ProfileKind {
    CLASH,
    LINKS,
}

data class SubscriptionUserInfo(
    val upload: Long = 0L,
    val download: Long = 0L,
    val total: Long = 0L,
    val expire: Long = 0L,
) {
    val used: Long get() = upload + download

    val hasTraffic: Boolean get() = total > 0L

    val hasExpire: Boolean get() = expire > 0L
}

data class ProxyProfile(
    val id: String,
    val name: String,
    val kind: ProfileKind,
    val sourceUrl: String?,
    val fileName: String,
    val updatedAt: Long,
    val userInfo: SubscriptionUserInfo? = null,
    val nodeCount: Int = 0,
)

data class ProxySettings(
    val enabled: Boolean = false,
    val domesticDirect: Boolean = true,
    val activeProfileId: String? = null,
    val group: String? = null,
    val node: String? = null,
    val directDomains: List<String> = emptyList(),
    /** 直连 IP/CIDR：命中这些地址的流量不经过节点。Gson 反序列化旧 state.json 时可能为 null，读取处 orEmpty。 */
    val directIps: List<String> = emptyList(),
    /** 强制走代理的域名：优先于直连与国内直连，命中即交给顶层选择器。旧配置可能为 null，读取处 orEmpty。 */
    val proxyDomains: List<String> = emptyList(),
    /** 强制走代理的 IP/CIDR，口径同上。 */
    val proxyIps: List<String> = emptyList(),
    /** 订阅自动更新间隔（小时），0 = 关闭。 */
    val autoUpdateHours: Int = 0,
)

sealed interface ProxyState {
    data object Disabled : ProxyState

    data object Starting : ProxyState

    data class Running(val port: Int) : ProxyState

    data object Stopping : ProxyState

    /** reason 是技术原因（错误码或异常信息），由 UI 翻译成可读文案。 */
    data class Failed(val reason: String) : ProxyState
}

data class ProxyGroup(
    val name: String,
    val type: String,
    val now: String?,
    val nodes: List<String>,
) {
    val selectable: Boolean
        get() = type.equals("Selector", ignoreCase = true) ||
            type.equals("Select", ignoreCase = true)
}

data class BuiltConfig(
    val yaml: String,
    val groups: List<ProxyGroup>,
    val selectedGroup: String,
    val proxyCount: Int,
)
