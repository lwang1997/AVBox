package com.github.avbox.osc.ui.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast

import androidx.activity.result.contract.ActivityResultContracts

import com.github.avbox.osc.R
import com.github.avbox.osc.bean.DownloadStatus
import com.github.avbox.osc.bean.DownloadTask
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.download.DownloadManager
import com.github.avbox.osc.download.DownloadStorage
import com.github.avbox.osc.player.PageHost
import com.github.avbox.osc.player.PlaybackSession
import com.github.avbox.osc.ui.base.BaseActivity
import com.github.avbox.osc.ui.player.PlayContainer
import com.github.avbox.osc.ui.theme.enableTransparentEdgeToEdge
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.PermissionHelper
import com.github.avbox.osc.util.SpiderStorageNotice

/**
 * 下载任务的 App 内播放页。
 *
 * 只做三件事：把已发布到 MediaStore / 文件系统的本地地址包成一个「本地源」的
 * [VodInfo] 会话、挂上播放容器、退出时停播并落进度。
 * 源解析（spider / sniff）在 [com.github.avbox.osc.player.PlaybackStarter] 里被本地分支短路，
 * 不经过任何网络请求。
 */
class LocalPlayActivity : BaseActivity(), PageHost {

    companion object {

        /** 本地播放的独立源标识：进度、播放键都按它隔离，不进在线内容的历史。 */
        private const val LOCAL_SOURCE_KEY = "__local_download__"

        private const val LOCAL_PLAY_FLAG = "local"

        private const val EXTRA_TASK_ID = "local_play_task_id"

        fun start(context: Context, taskId: String) {
            val intent = Intent(context, LocalPlayActivity::class.java)
                .putExtra(EXTRA_TASK_ID, taskId)
            context.startActivity(intent)
        }
    }

    private var container: PlayContainer? = null

    private var rootView: FrameLayout? = null

    private var task: DownloadTask? = null

    private var playbackStarted = false

    private val localSubtitlePicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) container?.onLocalSubtitlePicked(uri)
    }

    override fun shouldRefreshAutoSize(): Boolean = true

    /**
     * 不自作主张隐藏系统栏：这个页面没有播放器自带的返回按钮，
     * 一旦把导航栏藏死，用户只能靠上滑唤出，容易以为页面卡住。
     * 全屏与否交给控制条里的全屏键，返回键始终有效。
     */
    override fun hideSysBar() = Unit

    private fun selectedTask(): DownloadTask? {
        val id = intent.getStringExtra(EXTRA_TASK_ID).orEmpty()
        if (id.isEmpty()) return null
        return DownloadManager.tasks.value.firstOrNull { it.id == id }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableTransparentEdgeToEdge()
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val current = selectedTask()
        task = current
        if (current == null || current.status != DownloadStatus.COMPLETED ||
            DownloadStorage.playableUri(current) == null
        ) {
            Toast.makeText(this, getString(R.string.download_play_unavailable), Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        rootView = FrameLayout(this).apply { setBackgroundColor(android.graphics.Color.BLACK) }
        setContentView(rootView)
    }

    override fun init() {
        // 播放容器要等页面可见再挂（见 onResume），BaseActivity 在这里留空即可。
    }

    private fun ensureContainer() {
        if (container != null) return
        val root = rootView ?: return
        val player = PlayContainer(this)
        player.pageHostRef = this
        // 整页就是播放器，不需要详情页那种「小窗预览」的排版与字号。
        player.setPreviewMode(false)
        root.addView(
            player,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        container = player
    }

    private fun startPlayback() {
        if (playbackStarted) return
        val current = task ?: return
        val player = container ?: return
        val uri = DownloadStorage.playableUri(current) ?: return
        playbackStarted = true
        val session = buildSession(current, uri)
        AppLog.i("echo-local-play-activity: task=" + current.id + " uri=" + uri)
        player.cancelCastWait()
        player.endCastPrepare()
        player.clearCastAbort()
        player.setData(session)
    }

    private fun buildSession(current: DownloadTask, uri: String): PlaybackSession {
        val title = current.vodName?.takeIf { it.isNotBlank() }
            ?: current.fileName.substringBeforeLast('.')
        val episode = current.episodeName?.takeIf { it.isNotBlank() }
            ?: current.fileName.substringBeforeLast('.')
        val series = arrayListOf(VodInfo.VodSeries(episode, uri))
        val seriesMap = LinkedHashMap<String?, MutableList<VodInfo.VodSeries>>()
        seriesMap[LOCAL_PLAY_FLAG] = series
        val flags = arrayListOf(VodInfo.VodSeriesFlag(LOCAL_PLAY_FLAG))
        val vod = VodInfo(
            id = current.id,
            name = title,
            pic = "",
            sourceKey = LOCAL_SOURCE_KEY,
            sourceName = "",
            seriesFlags = flags,
            seriesMap = seriesMap,
            playFlag = LOCAL_PLAY_FLAG,
            playIndex = 0,
        )
        return PlaybackSession(vod, LOCAL_SOURCE_KEY, false)
    }

    override fun onResume() {
        super.onResume()
        ensureContainer()
        container?.hostResume()
        startPlayback()
    }

    override fun onPause() {
        if (!isChangingConfigurations) container?.hostPause()
        super.onPause()
    }

    override fun onDestroy() {
        val player = container
        container = null
        if (player != null) {
            player.cancelCastWait()
            player.endCastPrepare()
            // 这个页面没有「退出后继续播」的语义：离开就停，顺手把位置写回进度。
            if (player.hasClaimedPlayback()) player.stopForExitFullscreen()
            player.hostDestroy()
        }
        super.onDestroy()
    }

    override fun context(): Context = this

    override fun isPageAlive(): Boolean = !isFinishing && !isDestroyed

    override fun runOnUi(action: Runnable) {
        if (isPageAlive()) runOnUiThread(action)
    }

    override fun toast(text: CharSequence) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    override fun launchLocalSubtitlePicker() {
        try {
            SpiderStorageNotice.suppress()
            localSubtitlePicker.launch(arrayOf("*/*"))
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.toast_file_picker_unavailable), Toast.LENGTH_SHORT).show()
        }
    }

    override fun requestNotificationPermission() {
        PermissionHelper.requestNotificationIfNeeded(this)
    }

    /** 本地单集播放没有选集页。 */
    override fun showEpisodeSheet() = Unit

    override fun onPlaybackLinesExhausted(): Boolean = false

    /** 页面本身就是全屏，控制条的全屏请求无需再切窗口。 */
    override fun onPlayerFullscreenRequest() = Unit
}
