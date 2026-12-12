package com.github.avbox.desktop

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.UiBridge
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListAdapter
import android.widget.TextView
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.util.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import java.awt.Desktop
import java.net.URI

/**
 * Compose 侧的 Android UI 宿主。
 *
 * jar 的配置中心（`csp_Config`）弹的是真正的 `AlertDialog` + `View` 树，桌面端的桩
 * （`desktop/src/main/java/android/` 下的 view、widget、app 包）把它原样保留，这里负责：
 *
 *  - 把当前弹着的对话框画成 Compose 对话框（标题 / 列表 / 单选 / 多选 / 自定义 View / 三按钮）；
 *  - 递归渲染 View 树（LinearLayout、RelativeLayout、TextView、EditText、Button、ImageView）；
 *  - 用户操作投递回 jar 自己的 listener（[UiBridge.dispatch] 用后台线程，避免阻塞 UI）。
 *
 * 所以「点某个设置项之后发生什么」完全由 jar 决定：写 config.json、清凭证、扫码登录都一样。
 */
object AndroidUiHost : UiBridge.Host {

    /** 任何控件/对话框状态变化都会 +1，Compose 据此重画。 */
    val version = MutableStateFlow(0)

    /** 弹窗被关掉的次数：配置页据此刷新列表里的当前值。 */
    val dismissTick = MutableStateFlow(0)

    fun install() {
        UiBridge.setHost(this)
    }

    override fun onShow(dialog: Any?) {
        version.value += 1
    }

    override fun onDismiss(dialog: Any?) {
        dismissTick.value += 1
        version.value += 1
    }

    override fun onInvalidate() {
        version.value += 1
    }

    fun dialogs(): List<AlertDialog> = UiBridge.shownDialogs().filterIsInstance<AlertDialog>()
}

/** 挂在主窗口最上层的对话框宿主（见 Main.kt 的 Shell）。 */
@Composable
fun AndroidDialogHost() {
    val version by AndroidUiHost.version.collectAsState()
    // 只画最上面那一层：扫码登录会周期性重建二维码弹窗，叠着画会糊成一堆
    val dialog = remember(version) { AndroidUiHost.dialogs().lastOrNull() }
    if (dialog != null) {
        key(System.identityHashCode(dialog)) {
            AndroidDialogOverlay(dialog)
        }
    }
}

@Composable
private fun AndroidDialogOverlay(dialog: AlertDialog) {
    val version by AndroidUiHost.version.collectAsState()
    val interaction = remember { MutableInteractionSource() }
    val density = LocalDensity.current

    val window = dialog.window
    val attributes = window.attributes
    val metrics = dialog.context.resources.displayMetrics
    val backgroundDrawable = window.background as? GradientDrawable

    val surfaceColor = if (backgroundDrawable != null && backgroundDrawable.hasColor()) {
        Color(backgroundDrawable.color)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val cornerDp = if (backgroundDrawable != null && backgroundDrawable.cornerRadius > 0f) {
        with(density) { backgroundDrawable.cornerRadius.toDp() }
    } else {
        16.dp
    }

    val widthFraction = if (attributes.width > 0 && metrics.widthPixels > 0) {
        (attributes.width.toFloat() / metrics.widthPixels).coerceIn(0.25f, 1f)
    } else {
        0.9f
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            // 点遮罩关闭：桌面端没有返回键，jar 若设了 setCancelable(false) 也必须留一条退路
            .clickable(interactionSource = interaction, indication = null) {
                UiBridge.dispatch { dialog.cancel() }
            },
        contentAlignment = Alignment.Center,
    ) {
        val dialogWidth = minOf(maxWidth * widthFraction, 780.dp)
        Surface(
            modifier = Modifier
                .width(dialogWidth)
                .clickable(interactionSource = interaction, indication = null) {},
            shape = RoundedCornerShape(cornerDp),
            color = surfaceColor,
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                val titleView = dialog.customTitleView
                if (titleView != null) {
                    AndroidViewNode(titleView)
                } else {
                    val titleText = dialog.titleText?.toString().orEmpty()
                    if (titleText.isNotBlank()) {
                        Text(
                            text = titleText,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                val messageText = dialog.messageText?.toString().orEmpty()
                if (messageText.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = messageText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                DialogBody(dialog, version)
                DialogButtons(dialog)
            }
        }
    }
}

@Composable
private fun DialogBody(dialog: AlertDialog, version: Int) {
    val items = dialog.contentItems
    val adapter = dialog.listAdapter
    val contentView = dialog.dialogContentView
    val scroll = rememberScrollState()

    if (contentView != null) {
        Spacer(Modifier.height(10.dp))
        Column(Modifier.verticalScroll(scroll)) { AndroidViewNode(contentView) }
        return
    }
    if (adapter != null) {
        Spacer(Modifier.height(6.dp))
        AdapterList(dialog, adapter, version)
        return
    }
    if (items == null || items.isEmpty()) return

    Spacer(Modifier.height(6.dp))
    Column(Modifier.verticalScroll(scroll)) {
        items.forEachIndexed { index, item ->
            val label = item?.toString().orEmpty()
            when {
                dialog.isMultiChoice -> {
                    val checked = dialog.checkedFlags?.getOrNull(index) == true
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { UiBridge.dispatch { dialog.performItemClick(index) } }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Spacer(Modifier.width(8.dp))
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }

                dialog.isSingleChoice -> {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { UiBridge.dispatch { dialog.performItemClick(index) } }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = dialog.checkedItem == index, onClick = null)
                        Spacer(Modifier.width(8.dp))
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }

                else -> {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { UiBridge.dispatch { dialog.performItemClick(index) } }
                            .padding(vertical = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AdapterList(dialog: AlertDialog, adapter: ListAdapter, version: Int) {
    val scroll = rememberScrollState()
    Column(Modifier.verticalScroll(scroll)) {
        val count = runCatching { adapter.count }.getOrDefault(0)
        for (index in 0 until count) {
            val row = remember(version, index) {
                runCatching { adapter.getView(index, null, dialog.listView) }.getOrNull()
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .clickable { UiBridge.dispatch { dialog.performItemClick(index) } }
                    .padding(vertical = 8.dp),
            ) {
                if (row != null) {
                    AndroidViewNode(row)
                } else {
                    val text = runCatching { adapter.getItem(index)?.toString().orEmpty() }.getOrDefault("")
                    Text(text = text, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

@Composable
private fun DialogButtons(dialog: AlertDialog) {
    val entries = listOf(
        AlertDialog.BUTTON_POSITIVE,
        AlertDialog.BUTTON_NEGATIVE,
        AlertDialog.BUTTON_NEUTRAL,
    ).mapNotNull { which ->
        val text = dialog.getButtonText(which)?.toString().orEmpty()
            .ifEmpty { dialog.getButton(which).text?.toString().orEmpty() }
        if (text.isNotBlank()) which to text else null
    }
    if (entries.isEmpty()) return
    Spacer(Modifier.height(4.dp))
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        entries.forEach { (which, text) ->
            TextButton(onClick = { UiBridge.dispatch { dialog.performButtonClick(which) } }) {
                Text(text)
            }
        }
    }
}

// ------------------------------------------------------------ View 树渲染

@Composable
private fun AndroidViewNode(view: View?) {
    if (view == null) return
    if (view.visibility == View.GONE) return

    when (view) {
        is Button -> ButtonNode(view)
        is EditText -> EditTextNode(view)
        is TextView -> TextViewNode(view)
        is ImageView -> ImageViewNode(view)
        is WebView -> WebViewNode(view)
        is LinearLayout -> LinearLayoutNode(view)
        is ViewGroup -> ViewGroupNode(view)
        else -> PlainViewNode(view)
    }
}

@Composable
private fun LinearLayoutNode(layout: LinearLayout) {
    val children = (0 until layout.childCount).mapNotNull { layout.getChildAt(it) }
    val anyWeight = children.any {
        val weight = (it.layoutParams as? LinearLayout.LayoutParams)?.weight ?: 0f
        weight > 0f
    }
    val anyMatchParentWidth = children.any { it.layoutParams?.width == ViewGroup.LayoutParams.MATCH_PARENT }
    // 有 weight / MATCH_PARENT 子项时必须撑满可用宽度，否则 weight 会分到 0 宽（文字被挤成竖排）
    val widthModifier = if (anyWeight || anyMatchParentWidth) Modifier.fillMaxWidth() else Modifier
    val background = widthModifier.backgroundOf(layout)
    if (layout.orientation == LinearLayout.VERTICAL) {
        Column(
            modifier = background,
            horizontalAlignment = if (layout.gravity and Gravity.CENTER_HORIZONTAL != 0) {
                Alignment.CenterHorizontally
            } else {
                Alignment.Start
            },
        ) {
            children.forEach { child -> VerticalChild(child) }
        }
    } else {
        Row(
            modifier = background,
            verticalAlignment = if (layout.gravity and Gravity.CENTER_VERTICAL != 0) {
                Alignment.CenterVertically
            } else {
                Alignment.Top
            },
        ) {
            children.forEach { child -> HorizontalChild(child) }
        }
    }
}

@Composable
private fun ColumnScope.VerticalChild(child: View?) {
    if (child == null) return
    val params = child.layoutParams as? LinearLayout.LayoutParams
    val weight = params?.weight ?: 0f
    val padding = childPadding(params)
    // width=0（weight 布局）在 Android 里表示「由父级分配」，这里没分配就等于 0 宽 → 文字竖排，
    // 所以按撑满处理，宁可宽一点也不要把一排字挤成一条竖线。
    val fillWidth = if (child.layoutParams?.width == ViewGroup.LayoutParams.MATCH_PARENT ||
        child.layoutParams?.width == 0
    ) {
        Modifier.fillMaxWidth()
    } else {
        Modifier
    }
    if (weight > 0f) {
        Box(Modifier.weight(weight).padding(padding).then(fillWidth)) { AndroidViewNode(child) }
    } else {
        Box(fillWidth.padding(padding)) { AndroidViewNode(child) }
    }
}

@Composable
private fun RowScope.HorizontalChild(child: View?) {
    if (child == null) return
    val params = child.layoutParams as? LinearLayout.LayoutParams
    val width = child.layoutParams?.width ?: ViewGroup.LayoutParams.WRAP_CONTENT
    val weight = params?.weight ?: 0f
    val padding = childPadding(params)
    when {
        weight > 0f -> Box(Modifier.weight(weight).padding(padding)) { AndroidViewNode(child) }
        width == 0 -> Box(Modifier.weight(1f).padding(padding)) { AndroidViewNode(child) }
        width == ViewGroup.LayoutParams.MATCH_PARENT ->
            Box(Modifier.weight(1f).padding(padding)) { AndroidViewNode(child) }
        else -> Box(Modifier.padding(padding)) { AndroidViewNode(child) }
    }
}

@Composable
private fun ViewGroupNode(group: ViewGroup) {
    Column(Modifier.backgroundOf(group)) {
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index) ?: continue
            val width = child.layoutParams?.width ?: ViewGroup.LayoutParams.WRAP_CONTENT
            // RelativeLayout 等容器里的 width=0 / MATCH_PARENT 都按撑满处理，否则会挤成 0 宽
            val modifier = if (width == ViewGroup.LayoutParams.MATCH_PARENT || width == 0) {
                Modifier.fillMaxWidth()
            } else {
                Modifier
            }
            Box(modifier) { AndroidViewNode(child) }
        }
    }
}

@Composable
private fun TextViewNode(view: TextView) {
    val text = view.text?.toString().orEmpty()
    val hint = view.hint?.toString().orEmpty()
    val content = text.ifEmpty { hint }
    if (content.isEmpty()) return
    Text(
        text = content,
        modifier = Modifier.backgroundOf(view),
        color = textColor(view),
        fontSize = view.textSize.sp,
        fontWeight = if (view.isBold) FontWeight.Bold else FontWeight.Normal,
        textAlign = textAlign(view.gravity),
    )
}

@Composable
private fun ButtonNode(view: Button) {
    Surface(
        modifier = Modifier.backgroundOf(view),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Text(
            text = view.text?.toString().orEmpty(),
            modifier = Modifier
                .clickable { UiBridge.dispatch { view.performClick() } }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            fontSize = view.textSize.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun EditTextNode(view: EditText) {
    val editable = view.editable()
    var value by remember(view) { mutableStateOf(editable.toString()) }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        BasicTextField(
            value = value,
            onValueChange = {
                value = it
                editable.setText(it)
            },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            textStyle = LocalTextStyle.current.copy(
                color = textColor(view),
                fontSize = view.textSize.sp,
            ),
            singleLine = true,
            decorationBox = { inner ->
                Column {
                    if (value.isEmpty()) {
                        Text(
                            text = view.hint?.toString().orEmpty(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = view.textSize.sp,
                        )
                    }
                    inner()
                }
            },
        )
    }
}

@Composable
private fun ImageViewNode(view: ImageView) {
    val bitmap = view.bitmap
    val image = remember(bitmap) { bitmap?.toImageBitmap() }
    val params = view.layoutParams
    val density = LocalDensity.current
    val sizeModifier = if (params != null && params.width > 0 && params.height > 0) {
        Modifier.size(with(density) { params.width.toDp() }, with(density) { params.height.toDp() })
    } else {
        Modifier.size(160.dp)
    }
    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = null,
            modifier = sizeModifier.backgroundOf(view),
        )
    } else {
        Box(sizeModifier.backgroundOf(view))
    }
}

/**
 * jar 的「内置网页浏览器」登录（`merge/C0/j/k`）。
 *
 * 桌面端没有 WebView 内核：面板里给出登录地址、用系统浏览器打开、把 Cookie 粘回来。
 * 粘贴的 Cookie 逐项写进 CookieManager 桩，jar 点「确定」时读到的就是这一份，
 * 再拼成 `UA#Cookie$$$验证码` 交给 spider —— 与手机端同一套凭证格式。
 */
@Composable
private fun WebViewNode(view: WebView) {
    val url = view.url.orEmpty()
    var cookie by remember(view) { mutableStateOf(view.loginCookieText) }
    var savedCount by remember(view) { mutableStateOf(0) }
    var openFailed by remember(view) { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
            .padding(12.dp),
    ) {
        Text(
            text = "桌面版没有内嵌浏览器",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = "点下面的按钮用系统浏览器登录，登录完成后把该站点的 Cookie 粘贴进来，再点弹窗的「确定」。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (url.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = url,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { openFailed = !openInBrowser(url) }) {
                Text("用系统浏览器打开登录页")
            }
            if (openFailed) {
                Text(
                    text = "无法调用系统浏览器，请手动复制上面的地址",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surface) {
            BasicTextField(
                value = cookie,
                onValueChange = {
                    cookie = it
                    view.loginCookieText = it
                    savedCount = applyLoginCookies(url, it)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                singleLine = true,
                decorationBox = { inner ->
                    if (cookie.isEmpty()) {
                        Text(
                            text = "粘贴 Cookie，形如 token=xxx; uid=123",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    inner()
                },
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (savedCount > 0) {
                "已写入 " + savedCount + " 项 Cookie，点弹窗的「确定」完成登录"
            } else {
                "没有 Cookie 时登录会明确失败，不会静默"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (savedCount > 0) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

/** 把用户粘贴的 Cookie 逐项写进 CookieManager（Android 的 setCookie 一次只接受一项）。 */
private fun applyLoginCookies(url: String, raw: String): Int {
    if (url.isBlank() || raw.isBlank()) return 0
    var count = 0
    raw.split(';').forEach { part ->
        val item = part.trim()
        if (item.contains('=')) {
            CookieManager.getInstance().setCookie(url, item)
            count += 1
        }
    }
    return count
}

/** 调系统默认浏览器；失败返回 false，由面板给出提示（不允许静默）。 */
private fun openInBrowser(url: String): Boolean {
    if (url.isBlank()) return false
    if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
        AppLog.e("desktop web login: 当前系统不支持打开浏览器")
        return false
    }
    return runCatching { Desktop.getDesktop().browse(URI(url)) }
        .onFailure { AppLog.e("desktop web login browse failed: " + it.javaClass.simpleName + ":" + it.message) }
        .isSuccess
}

@Composable
private fun PlainViewNode(view: View) {
    Box(
        Modifier
            .height(1.dp)
            .fillMaxWidth()
            .backgroundOf(view)
            .clickable(enabled = view.isClickable) { UiBridge.dispatch { view.performClick() } },
    )
}

// ------------------------------------------------------------------ 小工具

private fun childPadding(params: ViewGroup.MarginLayoutParams?): PaddingValues = PaddingValues(
    start = (params?.leftMargin ?: 0).dp,
    top = (params?.topMargin ?: 0).dp,
    end = (params?.rightMargin ?: 0).dp,
    bottom = (params?.bottomMargin ?: 0).dp,
)

@Composable
private fun Modifier.backgroundOf(view: View?): Modifier {
    if (view == null) return this
    var modifier = this
    viewBackgroundColor(view)?.let { modifier = modifier.background(it) }
    val padding = PaddingValues(
        start = view.paddingLeft.dp,
        top = view.paddingTop.dp,
        end = view.paddingRight.dp,
        bottom = view.paddingBottom.dp,
    )
    return modifier.padding(padding)
}

private fun viewBackgroundColor(view: View?): Color? {
    if (view == null) return null
    if (view.hasBackgroundColor()) return Color(view.backgroundColorValue)
    val drawable = view.background as? GradientDrawable
    return if (drawable != null && drawable.hasColor()) Color(drawable.color) else null
}

@Composable
private fun textColor(view: TextView): Color =
    if (view.hasTextColor()) Color(view.textColorValue) else MaterialTheme.colorScheme.onSurface

private fun textAlign(gravity: Int): TextAlign = when {
    gravity and Gravity.CENTER_HORIZONTAL != 0 -> TextAlign.Center
    gravity and Gravity.RIGHT != 0 -> TextAlign.End
    else -> TextAlign.Start
}

private fun Bitmap.toImageBitmap(): ImageBitmap? {
    val bitmapWidth = width
    val bitmapHeight = height
    if (bitmapWidth <= 0 || bitmapHeight <= 0) return null
    val pixels = pixelsCopy
    if (pixels.isEmpty()) return null
    val bytes = ByteArray(bitmapWidth * bitmapHeight * 4)
    for (index in pixels.indices) {
        val color = pixels[index]
        val alpha = (color ushr 24) and 0xFF
        val red = (color ushr 16) and 0xFF
        val green = (color ushr 8) and 0xFF
        val blue = color and 0xFF
        val offset = index * 4
        bytes[offset] = (red * alpha / 255).toByte()
        bytes[offset + 1] = (green * alpha / 255).toByte()
        bytes[offset + 2] = (blue * alpha / 255).toByte()
        bytes[offset + 3] = alpha.toByte()
    }
    val skiaBitmap = org.jetbrains.skia.Bitmap()
    skiaBitmap.allocPixels(
        org.jetbrains.skia.ImageInfo(
            bitmapWidth,
            bitmapHeight,
            org.jetbrains.skia.ColorType.RGBA_8888,
            org.jetbrains.skia.ColorAlphaType.UNPREMUL,
        ),
    )
    skiaBitmap.installPixels(bytes)
    return skiaBitmap.asComposeImageBitmap()
}
