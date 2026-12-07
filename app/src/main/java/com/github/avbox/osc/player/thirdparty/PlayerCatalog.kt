package com.github.avbox.osc.player.thirdparty

import android.app.Activity
import android.content.Context

import com.github.avbox.osc.R
import com.github.avbox.osc.player.mpv.MpvKernel
import com.github.avbox.osc.util.AppContextHolder
import com.github.avbox.osc.util.LanguageManager

object PlayerCatalog {

    /** 内置 Media3 内核的 play_type（上游语义，保持不变）。 */
    const val MEDIA3 = 2

    /** 远程 TVBox 投屏。 */
    const val TVBOX = 13

    /**
     * libmpv 内核。
     *
     * 它和 Media3 一样属于「内置实现」，只是内核不同，所以放进同一张表：
     * 设置页的「播放内核」与播放页「更多 → 播放器」都直接读这张表，
     * 于是两个既有入口天然就能选到 libmpv，不需要另开「内核实现」分组。
     */
    const val MPV = MpvKernel.PLAY_TYPE

    private var playersExistInfo: HashMap<Int, Boolean>? = null

    @JvmStatic
    fun name(playType: Int): String {
        return when (playType) {
            MPV -> str(R.string.player_mpv)
            TVBOX -> str(R.string.player_nearby_tvbox)
            else -> str(R.string.player_exo)
        }
    }

    /** 该 play_type 是否属于「内置内核」（由本进程自己解码渲染，而非交给外部播放器）。 */
    @JvmStatic
    fun isBuiltinKernel(playType: Int): Boolean = playType == MEDIA3 || playType == MPV

    @JvmStatic
    fun invalidateCache() {
        playersExistInfo = null
    }

    private fun existsMap(): HashMap<Int, Boolean> {
        val cached = playersExistInfo
        if (cached != null) return cached
        val playersExist = HashMap<Int, Boolean>()
        playersExist[MEDIA3] = true
        playersExist[TVBOX] = RemoteTVBox.avalible != null
        // so 缺失（非 arm64 或打包裁剪）时静默不出现，避免选了必然回落
        playersExist[MPV] = MpvKernel.isAvailable()
        playersExistInfo = playersExist
        return playersExist
    }

    @JvmStatic
    fun exists(playType: Int): Boolean {
        val playersExistInfo = existsMap()
        if (playersExistInfo.containsKey(playType)) {
            return playersExistInfo.getValue(playType)
        } else {
            return false
        }
    }

    @JvmStatic
    fun all(): ArrayList<Int> {
        val playersExistInfo = existsMap()
        val existPlayers = ArrayList<Int>()
        for (playerType in playersExistInfo.keys) {
            if (playersExistInfo.getValue(playerType)) {
                existPlayers.add(playerType)
            }
        }
        return existPlayers
    }

    private fun str(resId: Int): String {
        val app: Context? = AppContextHolder.context()
        return if (app == null) "" else LanguageManager.localized(app).getString(resId)
    }
}

object ExternalPlayerLauncher {

    @JvmStatic
    fun launch(
        playerType: Int,
        activity: Activity,
        url: String,
        title: String,
        subtitle: String,
        headers: HashMap<String, String>?,
        progress: Long = 0L,
    ): Boolean {
        var callResult = false
        when (playerType) {
            13 -> {
                callResult = RemoteTVBox.run(activity, url, title, subtitle, headers)
            }
        }
        return callResult
    }
}
