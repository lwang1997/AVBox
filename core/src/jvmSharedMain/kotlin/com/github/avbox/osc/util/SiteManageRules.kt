package com.github.avbox.osc.util

import com.github.avbox.osc.bean.SourceBean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 订阅源站点管理（排序 / 隐藏 / 密码保护）。
 *
 * 所有状态都**按订阅源（`api_url`）分别保存**，换订阅互不影响；密码本身是一把全局密码。
 * 这是应用层的「用户偏好」，不复写配置解析出来的 [SourceBean.hide]
 * （配置自身隐藏与用户隐藏叠加生效）。
 *
 * 密码保护只做本地可达性过滤，不是加密：受保护站点默认完全不进列表，
 * 抽屉输入框校验密码通过后，本次会话（默认 10 分钟）内才显示。
 */
object SiteManageRules {

    private const val ORDER_PREFIX = "site_manage_order:"
    private const val HIDDEN_PREFIX = "site_manage_hidden:"
    private const val PROTECTED_PREFIX = "site_manage_protected:"
    private const val PASSWORD_KEY = "site_manage_password"

    /** 解锁有效期：到点自动重新隐藏，靠时间戳判断，不跑定时器。 */
    private const val UNLOCK_WINDOW_MS = 10L * 60 * 1000

    /** 会话内解锁状态（进程级，不落盘）。 */
    private var unlocked = false
    private var unlockedAtMs = 0L

    private val versionState = MutableStateFlow(0)

    /** 任何管理项变化都会 +1，宿主据此重算站点列表。 */
    val version: StateFlow<Int> = versionState.asStateFlow()

    private fun root(apiUrl: String): String = apiUrl.trim()

    private fun orderKey(apiUrl: String): String = ORDER_PREFIX + root(apiUrl)

    private fun hiddenKey(apiUrl: String): String = HIDDEN_PREFIX + root(apiUrl)

    private fun protectedKey(apiUrl: String): String = PROTECTED_PREFIX + root(apiUrl)

    // ------------------------------------------------------------------
    // 读
    // ------------------------------------------------------------------

    /** 保存的站点顺序（站点 key）；未调整过时为空。 */
    fun order(apiUrl: String): List<String> =
        runCatching { KV.get(orderKey(apiUrl), ArrayList<String>()) }.getOrDefault(ArrayList())

    fun hidden(apiUrl: String): Set<String> =
        runCatching { KV.get(hiddenKey(apiUrl), ArrayList<String>()) }.getOrDefault(ArrayList()).toSet()

    fun protected(apiUrl: String): Set<String> =
        runCatching { KV.get(protectedKey(apiUrl), ArrayList<String>()) }.getOrDefault(ArrayList()).toSet()

    fun password(): String = runCatching { KV.get(PASSWORD_KEY, "") }.getOrDefault("")

    fun hasPassword(): Boolean = password().isNotEmpty()

    /** 当前会话是否处于解锁态（超过有效期自动失效）。 */
    fun isUnlocked(): Boolean {
        if (!unlocked) return false
        if (System.currentTimeMillis() - unlockedAtMs > UNLOCK_WINDOW_MS) {
            unlocked = false
            return false
        }
        return true
    }

    // ------------------------------------------------------------------
    // 写
    // ------------------------------------------------------------------

    fun setOrder(apiUrl: String, keys: List<String>) {
        KV.put(orderKey(apiUrl), ArrayList(keys))
        bump()
    }

    fun setHidden(apiUrl: String, key: String, hidden: Boolean) {
        val target = key.trim()
        if (target.isEmpty()) return
        val next = hidden(apiUrl).toMutableSet()
        if (hidden) next.add(target) else next.remove(target)
        KV.put(hiddenKey(apiUrl), ArrayList(next))
        bump()
    }

    fun setProtected(apiUrl: String, key: String, protected: Boolean) {
        val target = key.trim()
        if (target.isEmpty()) return
        val next = protected(apiUrl).toMutableSet()
        if (protected) next.add(target) else next.remove(target)
        KV.put(protectedKey(apiUrl), ArrayList(next))
        bump()
    }

    /** 设置/清空全局密码；清空会同时回到锁定态。 */
    fun setPassword(pwd: String) {
        val normalized = pwd.trim()
        if (normalized.isEmpty()) {
            KV.delete(PASSWORD_KEY)
            unlocked = false
        } else {
            KV.put(PASSWORD_KEY, normalized)
        }
        bump()
    }

    /** 校验密码；通过则进入解锁态。未设置密码或密码错误返回 false。 */
    fun verifyPassword(input: String): Boolean {
        val expected = password()
        if (expected.isEmpty()) return false
        if (input.trim() != expected) return false
        unlocked = true
        unlockedAtMs = System.currentTimeMillis()
        bump()
        return true
    }

    /** 手动锁定，受保护站点立即重新隐藏。 */
    fun lock() {
        unlocked = false
        bump()
    }

    // ------------------------------------------------------------------
    // 组装
    // ------------------------------------------------------------------

    /**
     * 只按保存的顺序排序（不过滤），供「站点管理」面板展示全部站点。
     * 未记录顺序的新站点按原相对顺序追加在末尾。
     */
    fun ordered(sources: List<SourceBean>, apiUrl: String): List<SourceBean> {
        val order = order(apiUrl)
        if (order.isEmpty()) return sources
        val index = order.withIndex().associate { it.value to it.index }
        return sources.sortedBy { index[it.key.orEmpty()] ?: Int.MAX_VALUE }
    }

    /**
     * 首页源抽屉 / 搜索站点用的展示列表：
     * 先剔除用户隐藏与未解锁的受保护站点，再按保存顺序排序。
     */
    fun apply(sources: List<SourceBean>, apiUrl: String): List<SourceBean> {
        val hidden = hidden(apiUrl)
        val protected = protected(apiUrl)
        // 没有密码时保护名单不生效：否则清空密码后受保护站点会永久不可见、也解不开
        val showProtected = !hasPassword() || isUnlocked()
        val visible = sources.filter { bean ->
            val key = bean.key.orEmpty()
            key !in hidden && (key !in protected || showProtected)
        }
        return ordered(visible, apiUrl)
    }

    /** 某个站点当前是否「不可见」：被隐藏，或受密码保护且处于锁定态。 */
    fun isSiteHidden(apiUrl: String, siteKey: String?): Boolean {
        val key = siteKey?.trim().orEmpty()
        if (key.isEmpty()) return false
        if (key in hidden(apiUrl)) return true
        return hasPassword() && key in protected(apiUrl) && !isUnlocked()
    }

    private fun bump() {
        versionState.value = versionState.value + 1
    }
}
