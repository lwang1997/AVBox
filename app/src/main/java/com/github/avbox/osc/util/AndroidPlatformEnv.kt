package com.github.avbox.osc.util

import android.content.Context
import android.os.Handler
import android.os.Looper

import com.github.avbox.shared.core.MainThread
import com.github.avbox.shared.core.PlatformEnv

import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * T2：把 Android 的平台能力注入 `:core` / `:source` 的共享门面。
 *
 * - [PlatformEnv]：目录、版本、assets（原 `AppContextHolder` + `App.getInstance()` 的职责）
 * - [MainThread]：主线程投递（原 `Handler(Looper.getMainLooper())`）
 *
 * 必须在 `Application.attachBaseContext` 的最早阶段调用，早于任何共享层代码。
 */
object AndroidPlatformEnv {

    @Volatile
    private var installed = false

    @JvmStatic
    fun install(context: Context) {
        if (installed) return
        installed = true

        val appContext = context.applicationContext ?: context

        val versionName: String = try {
            @Suppress("DEPRECATION")
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: ""
        } catch (e: Exception) {
            ""
        }

        PlatformEnv.install(object : PlatformEnv.Backend {
            override val filesDir: File get() = appContext.filesDir
            override val cacheDir: File get() = appContext.cacheDir
            override val externalFilesDir: File? get() = appContext.getExternalFilesDir(null)
            override val externalCacheDir: File? get() = appContext.externalCacheDir
            override val externalRoot: File? get() = android.os.Environment.getExternalStorageDirectory()
            override val versionName: String get() = versionName
            override val smallestWidthDp: Int
                get() = appContext.resources.configuration.smallestScreenWidthDp
            override val assets: PlatformEnv.Assets = object : PlatformEnv.Assets {
                override fun list(dir: String): Array<String>? = try {
                    appContext.assets.list(dir)
                } catch (e: Exception) {
                    null
                }

                override fun open(name: String): InputStream? = try {
                    appContext.assets.open(name)
                } catch (e: Exception) {
                    null
                }
            }
        })

        MainThread.install(AndroidMainThreadPoster())
    }

    /** Android 主 Looper 的 [MainThread.Poster] 实现，token 用于取消延迟任务。 */
    private class AndroidMainThreadPoster : MainThread.Poster {

        private val handler = Handler(Looper.getMainLooper())
        private val pending = ConcurrentHashMap<Long, Runnable>()
        private val seq = AtomicLong(1L)

        override fun post(block: Runnable) {
            handler.post(block)
        }

        override fun schedule(delayMs: Long, block: Runnable): Long {
            val token = seq.getAndIncrement()
            val wrapped = Runnable {
                pending.remove(token)
                block.run()
            }
            pending[token] = wrapped
            handler.postDelayed(wrapped, if (delayMs < 0L) 0L else delayMs)
            return token
        }

        override fun cancel(token: Long) {
            val runnable = pending.remove(token) ?: return
            handler.removeCallbacks(runnable)
        }

        override fun isMain(): Boolean = Looper.myLooper() === Looper.getMainLooper()
    }
}
