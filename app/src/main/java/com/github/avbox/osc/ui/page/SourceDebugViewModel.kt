package com.github.avbox.osc.ui.page

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.avbox.osc.R
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.io.FileUtils
import com.github.avbox.osc.sourcedata.debug.DebugAction
import com.github.avbox.osc.sourcedata.debug.DebugConfigInfo
import com.github.avbox.osc.sourcedata.debug.DebugRequest
import com.github.avbox.osc.sourcedata.debug.DebugResult
import com.github.avbox.osc.sourcedata.debug.DebugUiState
import com.github.avbox.osc.sourcedata.debug.SourceDebugger
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.MD5
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/** 表单只含基础类型，Screen 因此无需 import api/sourcedata。 */
data class DebugFormValues(
    val actionName: String = "HOME",
    val filter: Boolean = false,
    val tid: String = "",
    val pg: String = "1",
    val extend: String = "",
    val key: String = "",
    val quick: Boolean = false,
    val ids: String = "",
    val flag: String = "",
    val id: String = "",
    val vipFlags: String = "",
    val actionArg: String = "",
    val timeoutText: String = "15",
)

/** 临时源表单，仅构造内存 SourceBean；kind 为 JS / PY / JAR。 */
data class DebugTempValues(
    val kind: String = "JS",
    val name: String = "",
    val api: String = "",
    val ext: String = "",
    val jar: String = "",
    val configUrl: String = "",
    /** 粘贴模式：代码在「应用临时源」时落盘。 */
    val paste: Boolean = false,
    val code: String = "",
    /** 本地文件导入后的可读提示，仅用于展示。 */
    val importedLabel: String = "",
)

class SourceDebugViewModel : ViewModel() {

    private val debugger = SourceDebugger()
    private val _state = MutableStateFlow(DebugUiState())
    val state: StateFlow<DebugUiState> = _state.asStateFlow()

    private var sources: List<SourceBean> = emptyList()
    private var selectedBean: SourceBean? = null
    private var tempBean: SourceBean? = null
    private var tempConfigUrl: String = ""
    private var lastRequest: DebugRequest? = null
    private var generation = 0
    private var job: Job? = null

    init {
        reloadSources()
    }

    /** 下拉列表索引：0 临时源（由 Screen 置顶显示），1..n 订阅源，-1 未选。 */
    fun reloadSources() {
        sources = runCatching { ApiConfig.get().switchSourceBeanList() }
            .getOrDefault(emptyList())
            .filter { it.key != "push_agent" }
        _state.update {
            it.copy(
                sourceNames = sources.map { bean -> bean.name.orEmpty().ifBlank { bean.key.orEmpty() } },
                selectedIndex = -1,
                config = null,
                current = null,
                history = emptyList(),
            )
        }
        selectedBean = null
        tempBean = null
    }

    fun select(index: Int) {
        val bean = if (index == 0) tempBean else sources.getOrNull(index - 1)
        selectedBean = bean
        val config = bean?.let { SourceDebugger.describeConfig(it) }
        _state.update { it.copy(selectedIndex = index, config = config, current = null, history = emptyList()) }
        lastRequest = null
    }

    /**
     * 从 SAF Uri 导入本地 js / py / jar。
     * 只写到应用外部私有目录 debug/temp，不改订阅、不写 KV。
     */
    fun importTempFile(context: Context, uri: Uri, kind: String): DebugTempValues? {
        val k = SourceDebugger.normalizeTempKind(kind)
        val data = readUri(context, uri, MAX_TEMP_SIZE) ?: return null
        val display = queryDisplayName(context, uri)
        val digest = MD5.encode(uri.toString()) ?: System.currentTimeMillis().toString()
        val file = File(tempDir(), SourceDebugger.tempFileName(k, digest))
        if (!writeFile(file, data)) return null
        val base = DebugTempValues(
            kind = k,
            name = display?.substringBeforeLast('.')?.ifBlank { null } ?: SourceDebugger.tempDefaultName(k),
            importedLabel = display ?: file.name,
        )
        return if (k == "JAR") {
            base.copy(api = "csp_", jar = SourceDebugger.tempJarPath(file.absolutePath))
        } else {
            base.copy(api = SourceDebugger.tempApi(k, file.absolutePath, storageRoot()))
        }
    }

    /** 应用临时源：粘贴的代码在此刻落盘；只构造内存 Bean。 */
    fun applyTemp(context: Context, values: DebugTempValues) {
        val k = SourceDebugger.normalizeTempKind(values.kind)
        var api = values.api.trim()
        var jar = values.jar.trim()
        val ext = values.ext.trim()

        if (api.isBlank() && values.code.isNotBlank() && k != "JAR") {
            val digest = MD5.encode(values.code) ?: System.currentTimeMillis().toString()
            val file = File(tempDir(), SourceDebugger.tempFileName(k, digest))
            if (!writeFile(file, values.code.toByteArray(Charsets.UTF_8))) {
                Toast.makeText(context, R.string.debug_temp_code_failed, Toast.LENGTH_SHORT).show()
                return
            }
            api = SourceDebugger.tempApi(k, file.absolutePath, storageRoot())
        }
        // Jar 选了本地文件即视为 csp_，api 无需手填；原先 api == "csp_" 被误判为空。
        if (k == "JAR" && jar.isNotBlank() && api.isBlank()) {
            api = "csp_"
        }
        if (api.isBlank()) {
            Toast.makeText(context, R.string.debug_temp_need_api, Toast.LENGTH_SHORT).show()
            return
        }
        if (k == "JAR" && jar.isBlank()) {
            Toast.makeText(context, R.string.debug_temp_need_jar, Toast.LENGTH_SHORT).show()
            return
        }

        val bean = SourceBean().apply {
            key = SourceDebugger.tempKey(api, ext, jar)
            name = values.name.ifBlank { SourceDebugger.tempDisplayName(k, api) }
            this.api = api
            this.ext = ext
            this.jar = jar
            type = 3
        }
        tempBean = bean
        tempConfigUrl = values.configUrl.trim()
        selectedBean = bean
        val config = SourceDebugger.describeConfig(bean, tempConfigUrl)
        _state.update {
            it.copy(selectedIndex = 0, config = config, current = null, history = emptyList())
        }
        lastRequest = null
    }

    fun run(form: DebugFormValues) {
        val bean = selectedBean ?: return
        val action = runCatching { DebugAction.valueOf(form.actionName) }.getOrNull() ?: return
        val timeoutMs = (form.timeoutText.toLongOrNull() ?: 15L).coerceIn(5L, 60L) * 1000L
        val request = DebugRequest(
            source = bean,
            action = action,
            timeoutMs = timeoutMs,
            filter = form.filter,
            tid = form.tid,
            pg = form.pg,
            extend = form.extend,
            key = form.key,
            quick = form.quick,
            ids = SourceDebugger.parseIds(form.ids),
            flag = form.flag,
            id = form.id,
            vipFlags = SourceDebugger.parseVipFlags(form.vipFlags),
            actionArg = form.actionArg,
            configUrl = if (bean === tempBean) tempConfigUrl else "",
        )
        lastRequest = request

        val gen = ++generation
        job?.cancel()
        debugger.cancel()
        _state.update { it.copy(running = true, current = null) }
        job = viewModelScope.launch {
            val result = debugger.execute(request)
            if (gen == generation) {
                _state.update { st ->
                    st.copy(
                        running = false,
                        current = result,
                        history = (listOf(result) + st.history).take(20),
                    )
                }
            }
        }
    }

    fun cancel() {
        generation++
        job?.cancel()
        job = null
        debugger.cancel()
        _state.update { it.copy(running = false) }
    }

    fun copyRaw(context: Context) {
        val raw = _state.value.current?.raw ?: return
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        manager.setPrimaryClip(ClipData.newPlainText("AVBox Debug", raw))
        Toast.makeText(context, R.string.debug_copied, Toast.LENGTH_SHORT).show()
    }

    fun exportReport(context: Context) {
        val request = lastRequest ?: return
        val result = _state.value.current ?: return
        val report = SourceDebugger.buildReport(request, result)
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "debug")
        if (!dir.exists() && !dir.mkdirs()) {
            Toast.makeText(context, R.string.debug_export_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val file = File(dir, "source-debug-${result.finishedAt}.txt")
        val ok = try {
            file.writeText(report, Charsets.UTF_8)
            true
        } catch (th: Throwable) {
            AppLog.e("SourceDebugViewModel export failed: ${th.message}")
            false
        }
        if (ok) {
            Toast.makeText(
                context,
                context.getString(R.string.debug_saved_to, file.absolutePath),
                Toast.LENGTH_LONG,
            ).show()
            runCatching {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                context.startActivity(
                    Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "text/plain")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
            }
        } else {
            Toast.makeText(context, R.string.debug_export_failed, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCleared() {
        cancel()
        super.onCleared()
    }

    fun historyResult(index: Int): DebugResult? = _state.value.history.getOrNull(index)

    private fun tempDir(): File = File(FileUtils.externalFilesPath(), "debug/temp")

    private fun storageRoot(): String = Environment.getExternalStorageDirectory().absolutePath

    private fun readUri(context: Context, uri: Uri, limit: Long): ByteArray? {
        var stream: java.io.InputStream? = null
        return try {
            stream = context.contentResolver.openInputStream(uri) ?: return null
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            var length = stream.read(chunk)
            while (length != -1) {
                if (buffer.size() + length > limit) return null
                buffer.write(chunk, 0, length)
                length = stream.read(chunk)
            }
            buffer.toByteArray()
        } catch (th: Throwable) {
            AppLog.e("SourceDebug import failed: ${th.message}")
            null
        } finally {
            runCatching { stream?.close() }
        }
    }

    private fun writeFile(file: File, data: ByteArray): Boolean {
        var output: FileOutputStream? = null
        return try {
            file.parentFile?.let { if (!it.exists() && !it.mkdirs()) return false }
            output = FileOutputStream(file)
            output.write(data)
            true
        } catch (th: Throwable) {
            AppLog.e("SourceDebug write failed: ${th.message}")
            false
        } finally {
            runCatching { output?.close() }
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        val cursor = runCatching { context.contentResolver.query(uri, null, null, null, null) }.getOrNull()
            ?: return uri.lastPathSegment
        return try {
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index)?.takeIf { it.isNotBlank() } else uri.lastPathSegment
            } else {
                uri.lastPathSegment
            }
        } catch (th: Throwable) {
            uri.lastPathSegment
        } finally {
            runCatching { cursor.close() }
        }
    }

    companion object {
        private const val MAX_TEMP_SIZE = 8L * 1024 * 1024
    }
}
