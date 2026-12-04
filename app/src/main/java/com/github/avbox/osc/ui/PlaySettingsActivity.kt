package com.github.avbox.osc.ui

import android.content.Context
import android.content.Intent
import com.github.avbox.osc.ui.theme.enableTransparentEdgeToEdge
import androidx.compose.ui.platform.ComposeView
import com.github.avbox.osc.R
import com.github.avbox.osc.download.ExternalDownloader
import com.github.avbox.osc.player.PlaybackService
import com.github.avbox.osc.player.thirdparty.PlayerCatalog
import com.github.avbox.osc.ui.base.BaseActivity
import com.github.avbox.osc.ui.page.PlaySettingsPlatform
import com.github.avbox.osc.ui.page.PlaySettingsScreen
import com.github.avbox.osc.ui.theme.AVBoxTheme

class PlaySettingsActivity : BaseActivity() {

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, PlaySettingsActivity::class.java))
        }
    }

    override fun shouldRefreshAutoSize(): Boolean = true

    override fun hideSysBar() {
    }

    override fun init() {
        enableTransparentEdgeToEdge()
        // 外部下载器装没装只查一次：查装包列表不便宜，别放进 composition。
        val idmInstalled = ExternalDownloader.installedTargets(this).isNotEmpty()
        findViewById<ComposeView>(R.id.compose_view).setContent {
            AVBoxTheme {
                PlaySettingsScreen(
                    onNavigateBack = { finish() },
                    platform = PlaySettingsPlatform(
                        kernelTypes = PlayerCatalog.all(),
                        kernelName = { PlayerCatalog.name(it) },
                        externalDownloaderInstalled = idmInstalled,
                        onKernelPrewarmChanged = { enabled ->
                            PlaybackService.onPrewarmPreferenceChanged(this, enabled)
                        },
                    ),
                )
            }
        }
    }
}
