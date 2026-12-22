package com.github.avbox.desktop.data

import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 桌面端云同步配置（KV 持久化）。
 *
 * 与手机端 `SyncConfig` 分开存键。键统一带 `desktop_sync_` 前缀，[DesktopBackup] 会跳过，
 * 避免把 WebDAV 密码写进本地备份包。
 *
 * 远端有三类文件（整包备份已移除，本地 zip 备份走 [DesktopBackup]，不上云）：
 *  - `avbox-sync-data.json`：与手机端同一份合并快照，支持双向 LWW 同步；
 *  - `avbox-desktop-sync-settings.json`：PC ↔ PC 设置白名单，与手机端设置文件隔离；
 *  - `avbox-cookie-backup.txt`：`TVBox/` Cookie 目录备份，与手机端共用同一份。
 */
object DesktopSyncConfig {

    private const val K_URL = "desktop_sync_url"
    private const val K_USER = "desktop_sync_user"
    private const val K_PASSWORD = "desktop_sync_password"
    private const val K_AUTO = "desktop_sync_auto"
    private const val K_LAST_AT = "desktop_sync_last_at"
    private const val K_LAST_RESULT = "desktop_sync_last_result"
    private const val K_ENCRYPT = "desktop_sync_encrypt"
    private const val K_DEVICE = "desktop_sync_device"

    const val DEFAULT_DIR = "AVBox"
    const val REMOTE_DATA_FILE = "avbox-sync-data.json"
    const val REMOTE_SETTINGS_FILE = "avbox-desktop-sync-settings.json"
    const val REMOTE_COOKIE_FILE = "avbox-cookie-backup.txt"

    /** 与手机端 SyncConfig 一致：输入框只显示根地址，AVBox 尾段在请求时自动补。 */
    const val DEFAULT_URL = "https://dav.jianguoyun.com/dav/"

    var url: String
        get() = stripSubDir(KV.get(K_URL, "").trim().ifBlank { DEFAULT_URL })
        set(value) { KV.put(K_URL, value.trim()) }

    /** 去掉末段 /AVBox（仅一层，用于展示；normalize 会按需补回）。 */
    private fun stripSubDir(raw: String): String {
        val v = raw.trim().trimEnd('/')
        if (!v.substringAfterLast('/').equals(DEFAULT_DIR, ignoreCase = true)) return v
        val stripped = v.substringBeforeLast('/')
        return if (stripped.isBlank()) v else stripped
    }

    var user: String
        get() = KV.get(K_USER, "").trim()
        set(value) { KV.put(K_USER, value.trim()) }

    var password: String
        get() = KV.get(K_PASSWORD, "")
        set(value) { KV.put(K_PASSWORD, value) }

    /**
     * 同步快照的加密密码（可选）。留空时写 GZIP 明文，与手机端「未设置加密密码」一致；
     * 两端设置同一密码才能互相解开。
     */
    var encryptPassword: String
        get() = KV.get(K_ENCRYPT, "")
        set(value) { KV.put(K_ENCRYPT, value) }

    /** 启动时自动做一次双向合并同步（安全的 LWW 合并，不会整体覆盖本机）。 */
    var autoEnabled: Boolean
        get() = KV.get(K_AUTO, false)
        set(value) { KV.put(K_AUTO, value) }

    var lastSyncAt: Long
        get() = KV.get(K_LAST_AT, 0L)
        set(value) { KV.put(K_LAST_AT, value) }

    var lastResult: String
        get() = KV.get(K_LAST_RESULT, "")
        set(value) { KV.put(K_LAST_RESULT, value) }

    /** URL 与账号密码都填了才算可同步；目录留空会自动补默认值。 */
    val configured: Boolean
        get() = url.isNotBlank() && user.isNotBlank() && password.isNotBlank()

    /**
     * 实际请求根地址：与手机端 SyncConfig.normalize 完全同语义 ——
     * 坚果云裸域名补 /dav，末段非 AVBox 追加 /AVBox，已是 AVBox 则原样保留。
     */
    fun effectiveBase(): String {
        val v = url.trim().trimEnd('/')
        if (v.isEmpty()) return normalize(DEFAULT_URL)
        val rooted = if (
            v.equals("https://dav.jianguoyun.com", ignoreCase = true) ||
            v.equals("https://dav.jianguoyun.com/dav", ignoreCase = true)
        ) {
            "https://dav.jianguoyun.com/dav"
        } else v
        return if (rooted.substringAfterLast('/').equals(DEFAULT_DIR, ignoreCase = true)) {
            rooted
        } else {
            "$rooted/$DEFAULT_DIR"
        }
    }

    private fun normalize(raw: String): String = raw.trim().trimEnd('/').let { v ->
        if (v.substringAfterLast('/').equals(DEFAULT_DIR, ignoreCase = true)) v else "$v/$DEFAULT_DIR"
    }

    fun recordResult(message: String) {
        lastSyncAt = System.currentTimeMillis()
        lastResult = message
    }

    /** 设备 id：用于同步信封标识来源，首次使用时生成并固定。 */
    fun deviceId(): String {
        val existing = KV.get(K_DEVICE, "")
        if (existing.isNotBlank()) return existing
        val created = java.util.UUID.randomUUID().toString()
        KV.put(K_DEVICE, created)
        return created
    }

    fun formatLastSync(): String =
        if (lastSyncAt <= 0L) "从未同步"
        else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(lastSyncAt))
}

/**
 * 双向同步的内容白名单（与手机端「同步项」四个开关同语义，默认全开）。
 * 只影响 `avbox-sync-data.json` 的合并内容，不影响本地 zip 备份与设置/Cookie 手动同步。
 */
object DesktopSyncSettings {

    private const val K_HISTORY = "desktop_sync_item_history"
    private const val K_COLLECT = "desktop_sync_item_collect"
    private const val K_FOLLOW = "desktop_sync_item_follow"
    private const val K_PROGRESS = "desktop_sync_item_progress"

    var history: Boolean
        get() = KV.get(K_HISTORY, true)
        set(value) { KV.put(K_HISTORY, value) }

    var collect: Boolean
        get() = KV.get(K_COLLECT, true)
        set(value) { KV.put(K_COLLECT, value) }

    var follow: Boolean
        get() = KV.get(K_FOLLOW, true)
        set(value) { KV.put(K_FOLLOW, value) }

    var progress: Boolean
        get() = KV.get(K_PROGRESS, true)
        set(value) { KV.put(K_PROGRESS, value) }
}

/**
 * 桌面端云同步编排：观看数据双向合并，外加设置/Cookie 的手动上传与恢复。
 *
 * 只有 GET/PUT + MKCOL 三件事（与手机端 `WebDavClient` 的最小实现一致），
 * HTTP 客户端复用 [HttpClients.defaultClient]（含 DoH 与代理策略）。
 */
object DesktopSyncManager {

    sealed class Outcome {
        abstract val message: String
        data class Success(override val message: String) : Outcome()
        data class Failed(override val message: String) : Outcome()
    }

    private val mutex = Mutex()
    private val gson = com.google.gson.Gson()

    val configured: Boolean get() = DesktopSyncConfig.configured

    /** 连通性测试：确保目录存在后 PROPFIND 根目录；任何异常都按失败处理。 */
    suspend fun testConnection(): Boolean = withContext(Dispatchers.IO) {
        if (!DesktopSyncConfig.configured) return@withContext false
        runCatching { client().test() }
            .onFailure { AppLog.e("echo-desktop sync test failed: ${it.message}") }
            .getOrDefault(false)
    }

    /**
     * 双向合并同步（与手机端同一份 `avbox-sync-data.json`）：
     * 导出本地 → 拉取云端 → LWW 合并 → 写回本地 → 上传合并结果。
     * 远端不存在时按本机数据初始化；解密失败直接中止，绝不当成空数据覆盖。
     */
    suspend fun syncData(dataDir: File, versionName: String): Outcome = mutex.withLock {
        if (!DesktopSyncConfig.configured) return@withLock Outcome.Failed("请先填写服务器地址、账号和密码")
        withContext(Dispatchers.IO) {
            try {
                val client = client()
                val local = DesktopSyncSnapshot.export(dataDir).filteredForSync()
                val rawRemote = client.getText(DesktopSyncConfig.REMOTE_DATA_FILE)
                val remoteEnvelope = rawRemote?.let { raw ->
                    val json = DesktopSyncCrypto.open(raw, DesktopSyncConfig.encryptPassword)
                    gson.fromJson(json, DesktopSyncEnvelope::class.java)
                        ?: throw IllegalArgumentException("云端同步文件无法解析")
                }
                if (remoteEnvelope != null && remoteEnvelope.schema > 1) {
                    throw IllegalArgumentException("云端数据由更新版本写入，请先升级桌面端")
                }
                // 远端保留全量：合并时按开关裁剪，上传时用全量回填被禁用项，避免关开关清空云端
                val remote = remoteEnvelope?.data
                val now = System.currentTimeMillis()
                val merged = if (remote == null) {
                    local
                } else {
                    DesktopSyncMerger.merge(
                        local,
                        remote.filteredForSync(),
                        now,
                        syncHistory = DesktopSyncSettings.history,
                        syncCollect = DesktopSyncSettings.collect,
                        syncFollow = DesktopSyncSettings.follow,
                        syncProgress = DesktopSyncSettings.progress,
                    )
                }
                DesktopSyncSnapshot.apply(
                    dataDir,
                    merged,
                    syncHistory = DesktopSyncSettings.history,
                    syncCollect = DesktopSyncSettings.collect,
                    syncFollow = DesktopSyncSettings.follow,
                    syncProgress = DesktopSyncSettings.progress,
                )

                // 上传时保留远端被本机关闭的同步项（与手机端 SyncManager 同语义）
                val upload = uploadWithRemoteFallback(merged, remote)
                val uploadJson = gson.toJson(upload)
                val changed = remote == null || gson.toJson(remote) != uploadJson
                if (changed) {
                    val envelope = DesktopSyncEnvelope(
                        schema = 1,
                        deviceId = DesktopSyncConfig.deviceId(),
                        exportedAt = now,
                        appVersion = versionName,
                        data = upload,
                    )
                    val sealed = DesktopSyncCrypto.seal(
                        gson.toJson(envelope),
                        DesktopSyncConfig.encryptPassword,
                    )
                    client.putText(DesktopSyncConfig.REMOTE_DATA_FILE, sealed)
                }
                val message = when {
                    remote == null -> "云端为空，已上传本机数据"
                    changed -> "已完成双向合并"
                    else -> "两端数据已是最新"
                }
                DesktopSyncConfig.recordResult(message)
                AppLog.i(
                    "echo-desktop sync data ok history=${merged.history.size} " +
                        "collect=${merged.collect.size} follow=${merged.follow.size} " +
                        "progress=${merged.progress.size} uploaded=$changed",
                )
                Outcome.Success(message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val message = e.message ?: "同步失败"
                DesktopSyncConfig.recordResult("同步失败：" + message)
                AppLog.e("echo-desktop sync data failed: $message")
                Outcome.Failed(message)
            }
        }
    }

    /**
     * 手动上传设置（PC ↔ PC）：白名单偏好写入独立的远端文件，与 app 的设置同步隔离。
     * 语义是「本地覆盖远端」，空值不回填（本机没设的键就不上传）。
     */
    suspend fun uploadSettings(): Outcome = mutex.withLock {
        if (!DesktopSyncConfig.configured) return@withLock Outcome.Failed("请先填写服务器地址、账号和密码")
        withContext(Dispatchers.IO) {
            try {
                val envelope = DesktopSyncSettingsEnvelope(
                    deviceId = DesktopSyncConfig.deviceId(),
                    exportedAt = System.currentTimeMillis(),
                    values = DesktopSyncSettingsWhitelist.snapshot(),
                )
                val sealed = DesktopSyncCrypto.seal(gson.toJson(envelope), DesktopSyncConfig.encryptPassword)
                client().putText(DesktopSyncConfig.REMOTE_SETTINGS_FILE, sealed)
                val message = "设置已上传（${envelope.values.size} 项）"
                DesktopSyncConfig.recordResult(message)
                AppLog.i("echo-desktop sync settings upload ok keys=${envelope.values.size}")
                Outcome.Success(message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val message = e.message ?: "上传设置失败"
                DesktopSyncConfig.recordResult("上传设置失败：$message")
                AppLog.e("echo-desktop sync settings upload failed: $message")
                Outcome.Failed(message)
            }
        }
    }

    /** 手动下载设置（PC ↔ PC）：远端覆盖本地白名单偏好。 */
    suspend fun downloadSettings(): Outcome = mutex.withLock {
        if (!DesktopSyncConfig.configured) return@withLock Outcome.Failed("请先填写服务器地址、账号和密码")
        withContext(Dispatchers.IO) {
            try {
                val raw = client().getText(DesktopSyncConfig.REMOTE_SETTINGS_FILE)
                    ?: return@withContext Outcome.Failed("云端还没有设置文件，请先上传一次")
                val json = DesktopSyncCrypto.open(raw, DesktopSyncConfig.encryptPassword)
                val envelope = gson.fromJson(json, DesktopSyncSettingsEnvelope::class.java)
                    ?: return@withContext Outcome.Failed("云端设置文件无法解析")
                DesktopSyncSettingsWhitelist.apply(envelope.values)
                val message = "设置已恢复（${envelope.values.size} 项）"
                DesktopSyncConfig.recordResult(message)
                AppLog.i("echo-desktop sync settings download ok keys=${envelope.values.size}")
                Outcome.Success(message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val message = e.message ?: "下载设置失败"
                DesktopSyncConfig.recordResult("下载设置失败：$message")
                AppLog.e("echo-desktop sync settings download failed: $message")
                Outcome.Failed(message)
            }
        }
    }

    /** 手动上传 TVBox Cookie 备份（app ↔ PC 同一份文件）。 */
    suspend fun uploadCookies(): Outcome = mutex.withLock {
        if (!DesktopSyncConfig.configured) return@withLock Outcome.Failed("请先填写服务器地址、账号和密码")
        withContext(Dispatchers.IO) {
            try {
                val zip = DesktopTvBoxCookieArchive.exportZip()
                    ?: return@withContext Outcome.Failed("TVBox 目录为空，没有可备份的 Cookie")
                val payload = java.util.Base64.getEncoder().encodeToString(zip)
                client().putText(DesktopSyncConfig.REMOTE_COOKIE_FILE, DesktopSyncCrypto.seal(payload, DesktopSyncConfig.encryptPassword))
                val message = "Cookie 已上传"
                DesktopSyncConfig.recordResult(message)
                AppLog.i("echo-desktop sync cookies upload ok bytes=${zip.size}")
                Outcome.Success(message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val message = e.message ?: "上传 Cookie 失败"
                DesktopSyncConfig.recordResult("上传 Cookie 失败：$message")
                AppLog.e("echo-desktop sync cookies upload failed: $message")
                Outcome.Failed(message)
            }
        }
    }

    /** 手动恢复 TVBox Cookie 备份（覆盖同名文件，不动 spider.jar）。 */
    suspend fun downloadCookies(): Outcome = mutex.withLock {
        if (!DesktopSyncConfig.configured) return@withLock Outcome.Failed("请先填写服务器地址、账号和密码")
        withContext(Dispatchers.IO) {
            try {
                val raw = client().getText(DesktopSyncConfig.REMOTE_COOKIE_FILE)
                    ?: return@withContext Outcome.Failed("云端还没有 Cookie 备份，请先上传一次")
                val payload = DesktopSyncCrypto.open(raw, DesktopSyncConfig.encryptPassword)
                val zip = java.util.Base64.getDecoder().decode(payload)
                val written = DesktopTvBoxCookieArchive.importZip(zip)
                if (written == 0) return@withContext Outcome.Failed("Cookie 备份为空")
                val message = "Cookie 已恢复（$written 个文件）"
                DesktopSyncConfig.recordResult(message)
                AppLog.i("echo-desktop sync cookies download ok files=$written")
                Outcome.Success(message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val message = e.message ?: "恢复 Cookie 失败"
                DesktopSyncConfig.recordResult("恢复 Cookie 失败：$message")
                AppLog.e("echo-desktop sync cookies download failed: $message")
                Outcome.Failed(message)
            }
        }
    }

    /** 启动时自动双向同步（仅在开关打开且配置完整时执行）。 */
    suspend fun autoSyncOnStart(dataDir: File, versionName: String) {
        if (!DesktopSyncConfig.autoEnabled || !DesktopSyncConfig.configured) return
        syncData(dataDir, versionName)
    }

    /**
     * 退出/隐藏到托盘时补一次同步，把本机最后的观看进度推上去。
     * 只在开关打开且配置完整时执行，10s 超时保护，失败只记日志不阻塞退出。
     */
    suspend fun syncOnExit(dataDir: File, versionName: String) {
        if (!DesktopSyncConfig.autoEnabled || !DesktopSyncConfig.configured) return
        try {
            kotlinx.coroutines.withTimeout(10_000L) {
                syncData(dataDir, versionName)
            }
        } catch (e: Throwable) {
            AppLog.e("echo-desktop sync on exit skipped: ${e.message}")
        }
    }

    private fun client(): DesktopWebDavClient = DesktopWebDavClient(
        baseUrl = DesktopSyncConfig.effectiveBase(),
        user = DesktopSyncConfig.user,
        password = DesktopSyncConfig.password,
    )

}

/**
 * 上传时用远端全量数据回填被本机关闭的同步项：
 * 关闭某开关只应停止「本机 → 云端」的写入，不能把云端已有数据清空。
 * 纯函数，便于单测覆盖（与手机端 SyncManager.syncData 的 upload 回填同语义）。
 */
internal fun uploadWithRemoteFallback(
    merged: DesktopSyncData,
    remote: DesktopSyncData?,
): DesktopSyncData {
    if (remote == null) return merged
    return merged.copy(
        history = if (DesktopSyncSettings.history) merged.history else remote.history,
        collect = if (DesktopSyncSettings.collect) merged.collect else remote.collect,
        follow = if (DesktopSyncSettings.follow) merged.follow else remote.follow,
        progress = if (DesktopSyncSettings.progress) merged.progress else remote.progress,
        percent = if (DesktopSyncSettings.progress) merged.percent else remote.percent,
        totals = if (DesktopSyncSettings.progress) merged.totals else remote.totals,
        watched = if (DesktopSyncSettings.follow) merged.watched else remote.watched,
        tracks = if (DesktopSyncSettings.progress) merged.tracks else remote.tracks,
    )
}

/**
 * 按「同步项」白名单裁剪：未勾选的类别不参与合并、不上传、不写回本机。
 * `percent` / `totals` 属于播放进度（与手机端 `SyncConfig.filterEnabled` 一致），
 * 不能挂在「观看历史」开关下，否则关历史会连带把云端的进度百分比清空。
 */
internal fun DesktopSyncData.filteredForSync(): DesktopSyncData {
    val historyEnabled = DesktopSyncSettings.history
    val collectEnabled = DesktopSyncSettings.collect
    val followEnabled = DesktopSyncSettings.follow
    val progressEnabled = DesktopSyncSettings.progress
    return copy(
        history = if (historyEnabled) history else emptyList(),
        percent = if (progressEnabled) percent else emptyMap(),
        totals = if (progressEnabled) totals else emptyMap(),
        collect = if (collectEnabled) collect else emptyList(),
        follow = if (followEnabled) follow else emptyList(),
        watched = if (followEnabled) watched else emptyMap(),
        progress = if (progressEnabled) progress else emptyList(),
        tracks = if (progressEnabled) tracks else emptyMap(),
    )
}

/**
 * 最小 WebDAV 客户端：GET / PUT / MKCOL / PROPFIND，Basic 认证。
 *
 * 与手机端实现保持同一语义：逐级 MKCOL 建目录（坚果云根目录禁写），
 * 405 视为目录已存在；GET 404 返回 null 表示远端还没有备份。
 */
private class DesktopWebDavClient(
    private val baseUrl: String,
    user: String,
    password: String,
) {

    private val client: OkHttpClient by lazy {
        val base = HttpClients.defaultClient ?: OkHttpClient()
        base.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val authHeader: String by lazy { Credentials.basic(user, password) }

    private var directoryReady = false

    private fun urlOf(fileName: String): String = baseUrl.trimEnd('/') + "/" + fileName

    /** 逐级 MKCOL；全部层级成功（或已存在）才置位，失败留给后续 PUT/GET 报错。 */
    private fun ensureDirectory() {
        if (directoryReady) return
        val base = baseUrl.trim().trimEnd('/')
        val schemeIdx = base.indexOf("://")
        if (schemeIdx < 0) return
        val pathStart = base.indexOf('/', schemeIdx + 3).let { if (it < 0) base.length else it }
        val root = base.substring(0, pathStart)
        val segments = base.substring(pathStart).split('/').filter { it.isNotEmpty() }
        var prefix = root
        var allOk = true
        for (segment in segments) {
            prefix = "$prefix/$segment"
            if (!mkcol("$prefix/")) {
                allOk = false
                break
            }
        }
        directoryReady = allOk
        if (!allOk) AppLog.e("DesktopWebDav ensureDirectory incomplete: $base")
    }

    private fun mkcol(dirUrl: String): Boolean {
        val request = Request.Builder()
            .url(dirUrl)
            .header("Authorization", authHeader)
            .method("MKCOL", "".toRequestBody(null))
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                when {
                    response.isSuccessful || response.code == 405 -> true
                    else -> {
                        AppLog.e("DesktopWebDav MKCOL $dirUrl failed: HTTP ${response.code}")
                        false
                    }
                }
            }
        } catch (e: IOException) {
            AppLog.e("DesktopWebDav MKCOL io failed: ${e.message}")
            false
        }
    }

    fun test(): Boolean {
        ensureDirectory()
        val request = Request.Builder()
            .url(if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/")
            .header("Authorization", authHeader)
            .header("Depth", "0")
            .method("PROPFIND", "".toRequestBody(null))
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                AppLog.e("DesktopWebDav test failed: HTTP ${response.code}")
            }
            response.isSuccessful
        }
    }

    fun putBytes(fileName: String, bytes: ByteArray) {
        ensureDirectory()
        val request = Request.Builder()
            .url(urlOf(fileName))
            .header("Authorization", authHeader)
            .put(bytes.toRequestBody("application/zip".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("上传失败：HTTP ${response.code}")
            }
        }
    }

    fun putText(fileName: String, text: String) {
        ensureDirectory()
        val request = Request.Builder()
            .url(urlOf(fileName))
            .header("Authorization", authHeader)
            .put(text.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("上传失败：HTTP ${response.code}")
            }
        }
    }

    fun getText(fileName: String): String? =
        getBytes(fileName)?.toString(Charsets.UTF_8)

    fun getBytes(fileName: String): ByteArray? {
        val request = Request.Builder()
            .url(urlOf(fileName))
            .header("Authorization", authHeader)
            .get()
            .build()
        return client.newCall(request).execute().use { response ->
            when {
                response.code == 404 -> null
                response.isSuccessful -> response.body.bytes()
                else -> throw IOException("下载失败：HTTP ${response.code}")
            }
        }
    }
}
