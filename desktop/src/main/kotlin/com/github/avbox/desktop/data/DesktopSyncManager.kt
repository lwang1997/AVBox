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
 * 远端有两类文件：
 *  - `avbox-sync-data.json`：与手机端同一份合并快照，支持双向 LWW 同步；
 *  - `avbox-desktop-backup.zip`：桌面整包备份，用于整机迁移/覆盖恢复。
 */
object DesktopSyncConfig {

    private const val K_URL = "desktop_sync_url"
    private const val K_DIR = "desktop_sync_dir"
    private const val K_USER = "desktop_sync_user"
    private const val K_PASSWORD = "desktop_sync_password"
    private const val K_AUTO = "desktop_sync_auto"
    private const val K_LAST_AT = "desktop_sync_last_at"
    private const val K_LAST_RESULT = "desktop_sync_last_result"
    private const val K_ENCRYPT = "desktop_sync_encrypt"
    private const val K_DEVICE = "desktop_sync_device"

    const val DEFAULT_DIR = "AVBox"
    const val REMOTE_FILE = "avbox-desktop-backup.zip"
    const val REMOTE_DATA_FILE = "avbox-sync-data.json"

    /** 服务器地址，例如 `https://dav.jianguoyun.com/dav/`（不含应用子目录）。 */
    var url: String
        get() = KV.get(K_URL, "").trim()
        set(value) { KV.put(K_URL, value.trim()) }

    /** 远端目录：相对服务器地址的子目录，由 MKCOL 自动创建。 */
    var remoteDir: String
        get() = KV.get(K_DIR, DEFAULT_DIR).trim().ifBlank { DEFAULT_DIR }
        set(value) { KV.put(K_DIR, value.trim()) }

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

    /** 实际请求根地址：服务器地址 + 远端目录（已含同名末段时不重复追加）。 */
    fun effectiveBase(): String {
        val server = url.trim().trimEnd('/')
        if (server.isEmpty()) return ""
        val dir = remoteDir.trim().trim('/').ifEmpty { DEFAULT_DIR }
        return if (server.substringAfterLast('/').equals(dir, ignoreCase = true)) {
            server
        } else {
            "$server/$dir"
        }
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
 * 只影响 `avbox-sync-data.json` 的合并内容，不影响整包备份。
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
 * 桌面端云同步编排：把 [DesktopBackup] 的备份 zip 上传/下载到 WebDAV。
 *
 * 只有 GET/PUT + MKCOL 三件事（与手机端 `WebDavClient` 的最小实现一致），
 * HTTP 客户端复用 [HttpClients.defaultClient]（含 DoH 与代理策略）。
 */
object DesktopSyncManager {

    sealed class Outcome {
        data class Success(val message: String) : Outcome()
        data class Failed(val message: String) : Outcome()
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

    /** 导出本机备份并上传，远端同名文件直接覆盖。 */
    suspend fun upload(dataDir: File, versionName: String): Outcome = mutex.withLock {
        if (!DesktopSyncConfig.configured) return@withLock Outcome.Failed("请先填写服务器地址、账号和密码")
        withContext(Dispatchers.IO) {
            var temp: File? = null
            try {
                temp = File.createTempFile("avbox-sync-", ".zip", dataDir)
                DesktopBackup.exportTo(dataDir, temp, versionName)
                client().putBytes(DesktopSyncConfig.REMOTE_FILE, temp.readBytes())
                val message = "已上传 " + formatSize(temp.length())
                DesktopSyncConfig.recordResult(message)
                AppLog.i("echo-desktop sync upload ok bytes=${temp.length()}")
                Outcome.Success(message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val message = e.message ?: "上传失败"
                DesktopSyncConfig.recordResult("上传失败：" + message)
                AppLog.e("echo-desktop sync upload failed: $message")
                Outcome.Failed(message)
            } finally {
                runCatching { temp?.delete() }
            }
        }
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
                val remote = remoteEnvelope?.data?.filteredForSync()
                val now = System.currentTimeMillis()
                val merged = if (remote == null) local else DesktopSyncMerger.merge(local, remote, now)
                DesktopSyncSnapshot.apply(dataDir, merged)

                val mergedJson = gson.toJson(merged)
                val changed = remote == null || gson.toJson(remote) != mergedJson
                if (changed) {
                    val envelope = DesktopSyncEnvelope(
                        schema = 1,
                        deviceId = DesktopSyncConfig.deviceId(),
                        exportedAt = now,
                        appVersion = versionName,
                        data = merged,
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

    /** 下载云端备份并整体恢复本机观看数据与设置（覆盖式）。 */
    suspend fun download(dataDir: File): Outcome = mutex.withLock {
        if (!DesktopSyncConfig.configured) return@withLock Outcome.Failed("请先填写服务器地址、账号和密码")
        withContext(Dispatchers.IO) {
            var temp: File? = null
            try {
                val bytes = client().getBytes(DesktopSyncConfig.REMOTE_FILE)
                    ?: run {
                        val message = "云端还没有备份文件，请先上传一次"
                        DesktopSyncConfig.recordResult(message)
                        return@withContext Outcome.Failed(message)
                    }
                temp = File.createTempFile("avbox-sync-", ".zip", dataDir)
                temp.writeBytes(bytes)
                when (val result = DesktopBackup.importFrom(dataDir, temp)) {
                    is DesktopBackup.ImportResult.Success -> {
                        val message = "已从云端恢复（" + formatSize(bytes.size.toLong()) + "）"
                        DesktopSyncConfig.recordResult(message)
                        AppLog.i("echo-desktop sync download ok bytes=${bytes.size}")
                        Outcome.Success(message)
                    }

                    is DesktopBackup.ImportResult.Empty -> {
                        val message = "云端备份为空，未做任何修改"
                        DesktopSyncConfig.recordResult(message)
                        Outcome.Failed(message)
                    }

                    is DesktopBackup.ImportResult.Failed -> {
                        val message = result.message
                        DesktopSyncConfig.recordResult("恢复失败：" + message)
                        Outcome.Failed(message)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val message = e.message ?: "下载失败"
                DesktopSyncConfig.recordResult("下载失败：" + message)
                AppLog.e("echo-desktop sync download failed: $message")
                Outcome.Failed(message)
            } finally {
                runCatching { temp?.delete() }
            }
        }
    }

    /** 启动时自动双向同步（仅在开关打开且配置完整时执行）。 */
    suspend fun autoSyncOnStart(dataDir: File, versionName: String) {
        if (!DesktopSyncConfig.autoEnabled || !DesktopSyncConfig.configured) return
        syncData(dataDir, versionName)
    }

    private fun client(): DesktopWebDavClient = DesktopWebDavClient(
        baseUrl = DesktopSyncConfig.effectiveBase(),
        user = DesktopSyncConfig.user,
        password = DesktopSyncConfig.password,
    )

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
        bytes >= 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

/** 按「同步项」白名单裁剪：未勾选的类别不参与合并、不上传、不写回本机。 */
private fun DesktopSyncData.filteredForSync(): DesktopSyncData {
    val historyEnabled = DesktopSyncSettings.history
    val collectEnabled = DesktopSyncSettings.collect
    val followEnabled = DesktopSyncSettings.follow
    val progressEnabled = DesktopSyncSettings.progress
    return copy(
        history = if (historyEnabled) history else emptyList(),
        percent = if (historyEnabled) percent else emptyMap(),
        totals = if (historyEnabled) totals else emptyMap(),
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
