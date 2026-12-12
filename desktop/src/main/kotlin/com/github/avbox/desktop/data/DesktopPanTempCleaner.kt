package com.github.avbox.desktop.data

import android.os.Environment
import com.github.avbox.osc.util.AppLog
import com.google.gson.JsonParser
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * 清理网盘"转存临时目录"里堆积的副本。
 *
 * jar 播放夸克/UC 分享文件时，机制是「先转存一份到自己网盘的 Quarktemp / UCtemp 目录，
 * 再用转存后的 fid 换 download_url」。jar 有一个异步线程（sleep 3s）在播完后删掉本次转存，
 * 但那是 JVM 常驻进程里的线程——桌面自检、崩溃、快速退出时线程来不及跑，副本就留在云盘里；
 * 反复播放同一部剧会把免费空间塞满，下一次转存直接报「云盘容量不足」，表现为「无法播放」。
 *
 * 这里在每次解析网盘地址【之前】主动清空临时目录（把 jar 之前欠下的副本补删掉），
 * 保证转存有空间；删除走官方 file/delete 接口，`action_type=2`（移到回收站，可恢复），
 * 只动 jar 自己的临时目录，不碰用户其它文件。任何失败都只记日志、不影响播放主流程。
 */
object DesktopPanTempCleaner {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .build()
    }

    private val JSON = "application/json; charset=utf-8".toMediaType()

    /**
     * 转存后延迟清理用的单例线程池。用单线程避免并发播放时多个清理互相打架；
     * daemon 线程不阻止 JVM 退出（短命自检进程退出时清理来不及跑也没关系，
     * 下次播放前的同步清理会兜底）。
     */
    private val cleanupPool: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "avbox-pan-temp-cleaner").apply { isDaemon = true }
        }
    }

    /** 清理结果，便于自检与日志。 */
    data class Result(val site: String, val dirFid: String, val deleted: Int, val message: String)

    /** 夸克 / UC 的临时目录参数（与 jar 反编译一致）。 */
    private data class Spec(
        val dirName: String,
        val listUrl: String,
        val createUrl: String,
        val deleteUrl: String,
        val referer: String,
        val ua: String,
        val cookieFile: String,
    )

    private val quark = Spec(
        dirName = "Quarktemp",
        listUrl = "https://drive-pc.quark.cn/1/clouddrive/file/sort?pr=ucpro&fr=pc&uc_param_str=&pdir_fid=0&_page=1&_size=200&_fetch_total=1&_fetch_sub_dirs=0&_sort=file_type:asc,file_name:asc",
        createUrl = "https://drive-pc.quark.cn/1/clouddrive/file?pr=ucpro&fr=pc",
        deleteUrl = "https://drive-pc.quark.cn/1/clouddrive/file/delete?pr=ucpro&fr=pc&uc_param_str=",
        referer = "https://pan.quark.cn/",
        ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) quark-cloud-drive/2.5.20 Chrome/100.0.4896.160 Electron/18.3.5.4-b478491100 Safari/537.36 Channel/pckk_other_ch",
        cookieFile = "quark_cookie.txt",
    )

    private val uc = Spec(
        dirName = "UCtemp",
        listUrl = "https://pc-api.uc.cn/1/clouddrive/file/sort?pr=UCBrowser&fr=pc&pdir_fid=0&_page=1&_size=200&_fetch_total=1&_fetch_sub_dirs=0&_sort=file_type:asc,file_name:asc",
        createUrl = "https://pc-api.uc.cn/1/clouddrive/file?pr=UCBrowser&fr=pc",
        deleteUrl = "https://pc-api.uc.cn/1/clouddrive/file/delete?pr=UCBrowser&fr=pc",
        referer = "https://drive.uc.cn/",
        ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36",
        cookieFile = "uc_cookie.txt",
    )

    private fun specFor(site: String): Spec? = when (site.lowercase()) {
        "quark" -> quark
        "uc" -> uc
        else -> null
    }

    /** 凭证文件路径与 jar 的 `Environment 外部存储/TVBox` 一致。 */
    fun cookieFile(site: String): File? {
        val spec = specFor(site) ?: return null
        return File(File(Environment.getExternalStorageDirectory(), "TVBox"), spec.cookieFile)
    }

    private fun cookieOf(spec: Spec): String {
        val file = File(File(Environment.getExternalStorageDirectory(), "TVBox"), spec.cookieFile)
        if (!file.exists()) return ""
        return runCatching {
            val json = JsonParser.parseString(file.readText(Charsets.UTF_8)).asJsonObject
            json.get("cookie")?.asString.orEmpty()
        }.getOrDefault("")
    }

    private fun headers(spec: Spec, cookie: String): Map<String, String> = mapOf(
        "Cookie" to cookie,
        "Referer" to spec.referer,
        "User-Agent" to spec.ua,
    )

    private fun get(url: String, spec: Spec, cookie: String): String {
        val req = Request.Builder().url(url).header("User-Agent", spec.ua)
            .header("Referer", spec.referer).header("Cookie", cookie).get().build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body.string()
            if (!resp.isSuccessful) throw java.io.IOException("HTTP " + resp.code)
            return body
        }
    }

    private fun post(url: String, spec: Spec, cookie: String, json: String): String {
        val body = json.toRequestBody(JSON)
        val req = Request.Builder().url(url).header("User-Agent", spec.ua)
            .header("Referer", spec.referer).header("Cookie", cookie)
            .header("Content-Type", "application/json; charset=utf-8").post(body).build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body.string()
            if (!resp.isSuccessful) throw java.io.IOException("HTTP " + resp.code)
            return text
        }
    }

    /**
     * 找到临时目录的 fid；不存在则创建（与 jar 行为一致，避免下次转存又新建）。
     * 返回空串表示失败。
     */
    private fun ensureDirFid(spec: Spec, cookie: String): String {
        val root = get(spec.listUrl, spec, cookie)
        val list = JsonParser.parseString(root).asJsonObject
            .getAsJsonObject("data")?.getAsJsonArray("list")
        if (list != null) {
            for (el in list) {
                val obj = el.asJsonObject
                if (spec.dirName == obj.get("file_name")?.asString) {
                    return obj.get("fid")?.asString.orEmpty()
                }
            }
        }
        // 目录不存在：创建它
        val payload = "{\"pdir_fid\":\"0\",\"file_name\":\"" + spec.dirName +
            "\",\"dir_path\":\"\",\"dir_init_lock\":false}"
        val created = post(spec.createUrl, spec, cookie, payload)
        return runCatching {
            JsonParser.parseString(created).asJsonObject
                .getAsJsonObject("data")?.get("fid")?.asString.orEmpty()
        }.getOrDefault("")
    }

    /** 列出临时目录内所有文件的 fid（分页到 200 条，足够覆盖转存副本）。 */
    private fun listFileFids(spec: Spec, cookie: String, dirFid: String): List<String> {
        val url = spec.listUrl.replace("pdir_fid=0", "pdir_fid=$dirFid")
        val text = get(url, spec, cookie)
        val list = JsonParser.parseString(text).asJsonObject
            .getAsJsonObject("data")?.getAsJsonArray("list") ?: return emptyList()
        val out = mutableListOf<String>()
        for (el in list) {
            val obj = el.asJsonObject
            // 只删文件（file_type==1），跳过子目录，保守起见不碰其它内容
            if (obj.get("file_type")?.asInt != 1) continue
            obj.get("fid")?.asString?.let { if (it.isNotBlank()) out.add(it) }
        }
        return out
    }

    /**
     * 拿到直链后调用：延迟一小段时间再清空临时目录，删掉本次刚转存的副本。
     *
     * 为什么不立刻删：jar 内部是「转存 → 拿 download_url → sleep 3s → 删」，留几秒
     * 是为了让播放器把直链握稳。实测即使立刻删，已生成的 CDN 直链仍可 206 下载，
     * 但保守起见这里也延迟几秒。延迟任务在单线程池里串行，不会和下一次播放抢占。
     *
     * 注意：延迟清理会在几秒后删掉临时目录里的【全部】文件。极短时间内若又转存了
     * 另一部剧，其副本也可能被这次延迟清掉——但直链已经拿到、删除不影响播放，
     * 所以安全；下次播放前的同步清理仍会兜底。
     */
    fun cleanAfter(site: String, delayMs: Long = 4_000L) {
        if (specFor(site) == null) return
        cleanupPool.schedule({
            runCatching { clean(site) }
        }, delayMs, TimeUnit.MILLISECONDS)
    }

    /**
     * 清空 [site] 的转存临时目录（把 jar 之前欠下的副本补删掉）。
     * 任何异常都被吞掉只记日志——清理是尽力而为，绝不能挡住播放。
     */
    fun clean(site: String): Result {
        val spec = specFor(site) ?: return Result(site, "", 0, "不支持的站点")
        val cookie = cookieOf(spec)
        if (cookie.isBlank()) return Result(site, "", 0, "没有 Cookie，跳过清理")
        return try {
            val dirFid = ensureDirFid(spec, cookie)
            if (dirFid.isBlank()) return Result(site, "", 0, "找不到或无法创建临时目录")
            val fids = listFileFids(spec, cookie, dirFid)
            if (fids.isEmpty()) {
                AppLog.i("echo-desktop pan temp clean site=" + site + " 临时目录为空，无需清理")
                Result(site, dirFid, 0, "临时目录为空，无需清理")
            } else {
                val body = fids.joinToString(",") { "\"" + it + "\"" }
                val resp = post(spec.deleteUrl, spec, cookie,
                    "{\"action_type\":2,\"filelist\":[$body],\"exclude_fids\":[]}")
                val status = runCatching {
                    JsonParser.parseString(resp).asJsonObject.get("status")?.asString
                }.getOrDefault("")
                val msg = if (status == "200") {
                    "已清理 " + fids.size + " 个转存副本（移到回收站）"
                } else {
                    "删除接口返回 status=$status"
                }
                AppLog.i("echo-desktop pan temp clean site=" + site + " " + msg)
                Result(site, dirFid, if (status == "200") fids.size else 0, msg)
            }
        } catch (t: Throwable) {
            val msg = "清理失败（不影响播放）: " + (t.message ?: t.javaClass.simpleName)
            AppLog.i("echo-desktop pan temp clean site=" + site + " " + msg)
            Result(site, "", 0, msg)
        }
    }
}
