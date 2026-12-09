package com.github.avbox.osc.ui.i18n

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * 取带 `%%` 转义的资源文案（资源里写 `%%`、界面只显示一个 `%`）。
 *
 * CMP 的 [stringResource] 内部只按 `%(\d+)\$[ds]` 替换占位符，**不会**像 Android
 * `getString` 那样把 `%%` 还原成一个 `%`：`update_downloading`（`正在下载… %1$d%%`）
 * 直接用 [stringResource] 会渲染成「正在下载… 11%%」。
 * 资源侧仍按 i18n 规范写 `%%`（见 skill/avbox-i18n-spec.md §9），格式化之后在这里补一次还原。
 *
 * 门禁 `.tools/compose_percent_gate.py`：compose 资源里含 `%%` 的 key，
 * 只要被 `stringResource(...)` 直接调用（没走本函数）即 FAIL。
 */
@Composable
fun stringResourceEscaped(resource: StringResource, vararg formatArgs: Any): String =
    stringResource(resource, *formatArgs).replace("%%", "%")
