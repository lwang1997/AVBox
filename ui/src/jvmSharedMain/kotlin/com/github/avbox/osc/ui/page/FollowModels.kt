package com.github.avbox.osc.ui.page

import androidx.compose.runtime.Immutable
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.FollowDays

/**
 * 追剧条目的展示模型。
 *
 * Android 侧由 Room 实体 `VodFollow` 映射而来，桌面侧由 `DesktopConfig` 的追剧列表映射而来；
 * 共享 UI 只认这个类型，不依赖 Room。
 */
@Immutable
data class FollowRowModel(
    val id: Int,
    val vodId: String? = null,
    val sourceKey: String? = null,
    val cid: String? = null,
    val name: String? = null,
    val pic: String? = null,
    val addedTime: Long = 0,
    val updateDays: String = "",
    val updateHour: Int = 21,
    val reminderEnabled: Boolean = true,
    val tmdbInfo: String = "",
)

/** 一条追剧 + 它在本地历史里的对应进度。 */
@Immutable
data class FollowListEntry(
    val follow: FollowRowModel,
    val history: VodInfo?,
    val watchedDays: Set<Int>,
)

/** 重绑站点时可选的源。 */
@Immutable
data class RebindSite(val key: String, val name: String)

/** 追剧卡片「换源」面板的全部状态。 */
@Immutable
data class RebindState(
    val follow: FollowRowModel,
    val sites: List<RebindSite>,
    val siteKey: String? = null,
    val siteName: String? = null,
    /** 用户可改的搜索词，默认取追剧条目保存的片名。 */
    val keyword: String = follow.name?.trim().orEmpty(),
    val searching: Boolean = false,
    val results: List<Movie.Video> = emptyList(),
    /** 实际搜出结果的那个关键词（可能与 [keyword] 不同：改名后仍搜到了同一条）。 */
    val matchedKeyword: String? = null,
    /** 已加载到的页码；0 表示本轮还没成功搜到结果。 */
    val page: Int = 0,
    val hasMore: Boolean = false,
    val loadingMore: Boolean = false,
)

/** 追剧列表的排序 / 筛选 / 已看判定（纯函数，双端一致）。 */
object FollowListRules {

    fun dayCounts(items: List<FollowListEntry>): Map<Int, Int> =
        items.flatMap { entry ->
            FollowDays.decode(entry.follow.updateDays) - entry.watchedDays
        }.groupingBy { it }.eachCount()

    fun visible(items: List<FollowListEntry>, day: Int?): List<FollowListEntry> =
        if (day == null) {
            items.sortedByDescending { it.follow.addedTime }
        } else {
            items.filter { day in FollowDays.decode(it.follow.updateDays) }
                .sortedWith(compareBy({ it.follow.updateHour }, { -it.follow.addedTime }))
        }

    fun isWatched(entry: FollowListEntry, day: Int?): Boolean {
        if (day != null) return day in entry.watchedDays
        val days = FollowDays.decode(entry.follow.updateDays)
        return days.isNotEmpty() && entry.watchedDays.containsAll(days)
    }
}

/**
 * 追剧页的全部交互回调。
 *
 * 共享层不持有 ViewModel；Android 侧由 `FollowingViewModel` 实现，桌面侧由
 * `DesktopLibraryController` 实现，两边复用同一份列表视图。
 */
class FollowingActions(
    val refresh: () -> Unit = {},
    val enterEdit: (Int?) -> Unit = { _ -> },
    val exitEdit: () -> Unit = {},
    val selectDay: (Int?) -> Unit = {},
    val refreshFromPull: () -> Unit = {},
    val toggleSelected: (Int) -> Unit = {},
    val pruneSelection: (Set<Int>) -> Unit = { _ -> },
    val setWatched: (Int, Boolean) -> Unit = { _, _ -> },
    val setReminder: (Int, Boolean) -> Unit = { _, _ -> },
    /** 提醒刚被打开；平台侧可在此检查通知权限并提示。 */
    val onReminderEnabled: (Int) -> Unit = { _ -> },
    val startRebind: (FollowRowModel) -> Unit = {},
    val deleteSelected: () -> Unit = {},
    /** 清空全部追剧；为空时顶栏不显示「清空」按钮（Android 暂未接入）。 */
    val clearAll: (() -> Unit)? = null,
    val dismissRebind: () -> Unit = {},
    val rebindBackToSites: () -> Unit = {},
    val chooseRebindSite: (RebindSite) -> Unit = {},
    val searchRebind: (String) -> Unit = { _ -> },
    val loadMoreRebind: () -> Unit = {},
    val confirmRebind: (Movie.Video) -> Unit = { _ -> },
    /** 打开追剧条目（未在编辑态时）。 */
    val onOpenFollow: (FollowRowModel) -> Unit = { _ -> },
)
