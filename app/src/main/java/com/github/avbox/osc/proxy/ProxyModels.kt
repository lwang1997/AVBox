package com.github.avbox.osc.proxy

/**
 * 顶层选择器名。规则固定 MATCH 到它，切换分组只是让它改指另一个成员
 * （PUT /proxies/AVBOX），内核不用重启，正在播的视频不会断。
 */
internal const val TOP_GROUP = "AVBOX"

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

internal data class BuiltConfig(
    val yaml: String,
    val groups: List<ProxyGroup>,
    val selectedGroup: String,
    val proxyCount: Int,
)
