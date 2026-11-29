@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.github.avbox.osc.ui.page

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.LogViewActivity
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.TopBarActionBox

private const val PREVIEW_LIMIT = 200 * 1024

@Composable
fun SourceDebugScreen(
    onNavigateBack: () -> Unit,
    vm: SourceDebugViewModel = viewModel(),
) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    var form by remember { mutableStateOf(DebugFormValues()) }
    var temp by remember { mutableStateOf(DebugTempValues()) }
    var resultTab by remember { mutableIntStateOf(0) }
    var sourceExpanded by remember { mutableStateOf(false) }
    var actionExpanded by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val updated = vm.importTempFile(context, uri, temp.kind)
            if (updated != null) {
                temp = updated.copy(paste = false, code = "")
            } else {
                Toast.makeText(context, R.string.debug_temp_import_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val actionNames = listOf("LOAD", "HOME", "HOME_VIDEO", "CATEGORY", "SEARCH", "DETAIL", "PLAY", "ACTION")
    val actionLabels = listOf(
        stringResource(R.string.debug_action_load),
        stringResource(R.string.debug_action_home),
        stringResource(R.string.debug_action_home_video),
        stringResource(R.string.debug_action_category),
        stringResource(R.string.debug_action_search),
        stringResource(R.string.debug_action_detail),
        stringResource(R.string.debug_action_play),
        stringResource(R.string.debug_action_action),
    )
    val tabLabels = listOf(
        stringResource(R.string.debug_tab_raw),
        stringResource(R.string.debug_tab_parsed),
        stringResource(R.string.debug_tab_log),
        stringResource(R.string.debug_tab_steps),
    )
    // 临时源置顶，避免订阅多时沉在下拉底部难以选中。
    val sourceLabels = listOf(stringResource(R.string.debug_temp_source)) + state.sourceNames
    val selectedLabel = sourceLabels.getOrNull(state.selectedIndex).orEmpty()
    val isTemp = state.selectedIndex == 0
    val kindJs = stringResource(R.string.debug_temp_kind_js)
    val kindPy = stringResource(R.string.debug_temp_kind_py)
    val kindJar = stringResource(R.string.debug_temp_kind_jar)

    AppTopBarScaffold(
        titleContent = {
            Text(
                text = stringResource(R.string.debug_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = {
            TopBarActionBox(
                R.drawable.ic_arrow_left,
                stringResource(R.string.common_back),
                onClick = onNavigateBack,
            )
        },
    ) { topPadding, bottomPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = topPadding)
                .padding(bottom = bottomPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ---------- 选源 ----------
            SettingsGroup(title = stringResource(R.string.debug_section_source)) {
                SettingsCard(position = SettingsCardPosition.SINGLE) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box {
                            OutlinedButton(
                                onClick = { sourceExpanded = true },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = selectedLabel.ifBlank { stringResource(R.string.debug_source) },
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                            }
                            DropdownMenu(
                                expanded = sourceExpanded,
                                onDismissRequest = { sourceExpanded = false },
                            ) {
                                sourceLabels.forEachIndexed { index, label ->
                                    DropdownMenuItem(
                                        text = { Text(label) },
                                        onClick = { vm.select(index); sourceExpanded = false },
                                    )
                                }
                            }
                        }
                        // 独立入口：订阅很多时也不用去下拉里找临时源。
                        TextButton(onClick = { vm.select(0); sourceExpanded = false }) {
                            Text(stringResource(R.string.debug_temp_open))
                        }
                        TextButton(onClick = { vm.reloadSources(); temp = DebugTempValues() }) {
                            Text(stringResource(R.string.debug_reload_sources))
                        }
                    }
                }
            }

            if (isTemp) {
                SettingsGroup(title = stringResource(R.string.debug_temp_hint)) {
                    SettingsCard(position = SettingsCardPosition.SINGLE) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.debug_temp_type),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = temp.kind == "JS",
                                    onClick = { temp = temp.copy(kind = "JS") },
                                    label = { Text(kindJs) },
                                )
                                FilterChip(
                                    selected = temp.kind == "PY",
                                    onClick = { temp = temp.copy(kind = "PY") },
                                    label = { Text(kindPy) },
                                )
                                FilterChip(
                                    selected = temp.kind == "JAR",
                                    onClick = { temp = temp.copy(kind = "JAR") },
                                    label = { Text(kindJar) },
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { filePicker.launch(arrayOf("*/*")) },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(stringResource(R.string.debug_temp_pick_file))
                                }
                                if (temp.kind != "JAR") {
                                    OutlinedButton(
                                        onClick = {
                                            val next = !temp.paste
                                            temp = temp.copy(
                                                paste = next,
                                                api = if (next) "" else temp.api,
                                                name = if (next) "" else temp.name,
                                                importedLabel = if (next) "" else temp.importedLabel,
                                            )
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text(
                                            stringResource(
                                                if (temp.paste) R.string.debug_temp_paste_off
                                                else R.string.debug_temp_paste,
                                            ),
                                        )
                                    }
                                }
                            }
                            Text(
                                text = stringResource(R.string.debug_temp_file_tip),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (temp.importedLabel.isNotBlank()) {
                                Text(
                                    text = stringResource(R.string.debug_temp_imported, temp.importedLabel),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            if (temp.paste && temp.kind != "JAR") {
                                OutlinedTextField(
                                    value = temp.code,
                                    onValueChange = { temp = temp.copy(code = it) },
                                    label = { Text(stringResource(R.string.debug_temp_code)) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 160.dp, max = 320.dp),
                                    minLines = 6,
                                )
                            }

                            val apiHint = when (temp.kind) {
                                "PY" -> stringResource(R.string.debug_temp_hint_py)
                                "JAR" -> stringResource(R.string.debug_temp_hint_jar)
                                else -> stringResource(R.string.debug_temp_hint_js)
                            }
                            TextButton(onClick = { advanced = !advanced }) {
                                Text(
                                    stringResource(
                                        if (advanced) R.string.debug_temp_less else R.string.debug_temp_more,
                                    ),
                                )
                            }
                            if (advanced) {
                                DebugField(stringResource(R.string.debug_field_api), temp.api, apiHint) {
                                    temp = temp.copy(api = it)
                                }
                                if (temp.kind == "JAR") {
                                    DebugField(stringResource(R.string.debug_field_jar), temp.jar) {
                                        temp = temp.copy(jar = it)
                                    }
                                }
                                DebugField(stringResource(R.string.debug_field_ext), temp.ext) {
                                    temp = temp.copy(ext = it)
                                }
                                DebugField(stringResource(R.string.debug_field_config_url), temp.configUrl) {
                                    temp = temp.copy(configUrl = it)
                                }
                            }
                            Button(onClick = { vm.applyTemp(context, temp) }, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.debug_apply_temp))
                            }
                        }
                    }
                }
            }

            // ---------- 配置展示 ----------
            val cfg = state.config
            if (cfg != null) {
                SettingsGroup(title = stringResource(R.string.debug_section_config)) {
                    SettingsCard(position = SettingsCardPosition.SINGLE) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            DebugInfo(stringResource(R.string.debug_engine), cfg.engine)
                            DebugInfo(stringResource(R.string.debug_timeout), "${cfg.timeoutSeconds}s")
                            DebugInfo(stringResource(R.string.debug_field_api), cfg.fixedApi)
                            DebugInfo(stringResource(R.string.debug_field_ext), cfg.fixedExt)
                            DebugInfo(stringResource(R.string.debug_field_jar), cfg.fixedJar)
                            if (cfg.rawApi != cfg.fixedApi || cfg.rawExt != cfg.fixedExt || cfg.rawJar != cfg.fixedJar) {
                                DebugInfo(stringResource(R.string.debug_raw_config), "${cfg.rawApi} | ${cfg.rawExt} | ${cfg.rawJar}")
                            }
                            DebugInfo(
                                stringResource(R.string.debug_drpy_query),
                                stringResource(
                                    if (cfg.drpyQueryProtected) R.string.debug_drpy_yes else R.string.debug_drpy_no,
                                ),
                            )
                        }
                    }
                }
            }

            // ---------- 动作与参数 ----------
            SettingsGroup(title = stringResource(R.string.debug_section_action)) {
                SettingsCard(position = SettingsCardPosition.SINGLE) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box {
                            OutlinedButton(
                                onClick = { actionExpanded = true },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = actionLabels[actionNames.indexOf(form.actionName).coerceAtLeast(0)],
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                            }
                            DropdownMenu(
                                expanded = actionExpanded,
                                onDismissRequest = { actionExpanded = false },
                            ) {
                                actionLabels.forEachIndexed { index, label ->
                                    DropdownMenuItem(
                                        text = { Text(label) },
                                        onClick = {
                                            form = form.copy(actionName = actionNames[index])
                                            actionExpanded = false
                                        },
                                    )
                                }
                            }
                        }

                        DebugField(stringResource(R.string.debug_timeout), form.timeoutText) {
                            form = form.copy(timeoutText = it)
                        }
                        when (form.actionName) {
                            "HOME", "CATEGORY" -> DebugCheck(stringResource(R.string.debug_field_filter), form.filter) {
                                form = form.copy(filter = it)
                            }
                        }
                        if (form.actionName == "CATEGORY") {
                            DebugField(stringResource(R.string.debug_field_tid), form.tid) { form = form.copy(tid = it) }
                            DebugField(stringResource(R.string.debug_field_pg), form.pg) { form = form.copy(pg = it) }
                            DebugField(stringResource(R.string.debug_field_extend), form.extend) { form = form.copy(extend = it) }
                        }
                        if (form.actionName == "SEARCH") {
                            DebugField(stringResource(R.string.debug_field_key), form.key) { form = form.copy(key = it) }
                            DebugCheck(stringResource(R.string.debug_field_quick), form.quick) {
                                form = form.copy(quick = it)
                            }
                            DebugField(stringResource(R.string.debug_field_pg), form.pg) { form = form.copy(pg = it) }
                        }
                        if (form.actionName == "DETAIL") {
                            DebugField(stringResource(R.string.debug_field_ids), form.ids) { form = form.copy(ids = it) }
                        }
                        if (form.actionName == "PLAY") {
                            DebugField(stringResource(R.string.debug_field_flag), form.flag) { form = form.copy(flag = it) }
                            DebugField(stringResource(R.string.debug_field_id), form.id) { form = form.copy(id = it) }
                            DebugField(stringResource(R.string.debug_field_vip_flags), form.vipFlags) {
                                form = form.copy(vipFlags = it)
                            }
                        }
                        if (form.actionName == "ACTION") {
                            DebugField(stringResource(R.string.debug_field_action_arg), form.actionArg) {
                                form = form.copy(actionArg = it)
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { vm.run(form) },
                                enabled = !state.running && state.selectedIndex >= 0,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(stringResource(R.string.debug_run))
                            }
                            if (state.running) {
                                OutlinedButton(onClick = { vm.cancel() }, modifier = Modifier.weight(1f)) {
                                    Text(stringResource(R.string.debug_cancel))
                                }
                            }
                        }
                    }
                }
            }

            // ---------- 结果 ----------
            val result = state.current
            SettingsGroup(title = stringResource(R.string.debug_section_result)) {
                SettingsCard(position = SettingsCardPosition.SINGLE) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (result == null) {
                            Text(
                                text = stringResource(R.string.debug_empty_result),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            DebugInfo(
                                stringResource(R.string.debug_status),
                                stringResource(if (result.ok) R.string.debug_status_ok else R.string.debug_status_fail) +
                                    " · " + result.engine + " · " +
                                    result.steps.sumOf { it.elapsedMs } + "ms",
                            )
                            if (!result.error.isNullOrBlank()) {
                                Text(
                                    text = result.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            TabRow(selectedTabIndex = resultTab) {
                                tabLabels.forEachIndexed { index, label ->
                                    Tab(
                                        selected = resultTab == index,
                                        onClick = { resultTab = index },
                                        text = { Text(label) },
                                    )
                                }
                            }
                            val full = when (resultTab) {
                                0 -> result.raw.orEmpty()
                                1 -> result.parsedSummary.orEmpty()
                                2 -> result.logExcerpt.orEmpty()
                                else -> result.steps.joinToString("\n") { "${it.name} ${it.elapsedMs}ms ${it.detail}" }
                            }
                            val preview = if (full.length > PREVIEW_LIMIT) {
                                full.take(PREVIEW_LIMIT) + "\n" + stringResource(R.string.debug_truncated)
                            } else {
                                full
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 120.dp, max = 360.dp)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                Text(
                                    text = preview.ifBlank { stringResource(R.string.debug_empty_result) },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                    ),
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { vm.copyRaw(context) }) {
                                    Text(stringResource(R.string.debug_copy_raw))
                                }
                                TextButton(onClick = { vm.exportReport(context) }) {
                                    Text(stringResource(R.string.debug_export))
                                }
                                TextButton(onClick = { LogViewActivity.start(context) }) {
                                    Text(stringResource(R.string.debug_open_log))
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.heightIn(min = 24.dp))
        }
    }
}

@Composable
private fun DebugField(label: String, value: String, placeholder: String = "", onChange: (String) -> Unit) {
    val hint: (@Composable () -> Unit)? = if (placeholder.isBlank()) null else { { Text(placeholder) } }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = hint,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )
}

@Composable
private fun DebugCheck(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Spacer(Modifier.width(4.dp))
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun DebugInfo(label: String, value: String) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value.take(600),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
