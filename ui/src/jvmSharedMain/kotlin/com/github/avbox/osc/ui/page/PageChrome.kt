package com.github.avbox.osc.ui.page

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.ui.components.AVBoxAlertDialog
import com.github.avbox.osc.ui.components.LocalSheetDismiss
import com.github.avbox.osc.ui.components.LocalSheetDismissThen
import com.github.avbox.osc.ui.components.glassTopBarSurface
import com.github.avbox.osc.ui.theme.ContinuousCapsule
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

@Composable
fun ManageActionIcon(
    iconRes: DrawableResource,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    /** false = 已放进 [ManageActionGroup] 的整块玻璃里，不再自绘圆底。 */
    glass: Boolean = true,
) {
    val surface = if (glass) {
        Modifier.glassTopBarSurface(CircleShape, MaterialTheme.colorScheme.surfaceBright)
    } else {
        Modifier
    }
    Box(
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.4f)
            .size(40.dp)
            .then(surface)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(22.dp),
        )
    }
}

/**
 * 顶栏搜索按钮的显示阈值：一屏半以内直接翻页就够，不占顶栏位置。
 * 注意按钮的显示条件要带上「搜索已打开」，否则条数变少后按钮消失、搜索框收不回去。
 */
const val SEARCH_MIN_ITEMS = 18

/**
 * 顶栏一组操作按钮：整组共用一块玻璃胶囊（与首页顶栏同款），
 * 比一排各自带底的圆钮干净；子项用 `glass = false` 的 [ManageActionIcon]。
 */
@Composable
fun ManageActionGroup(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .height(40.dp)
            .glassTopBarSurface(ContinuousCapsule, MaterialTheme.colorScheme.surfaceBright),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
fun ConfirmDeleteDialog(
    title: String,
    text: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AVBoxAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            val dismissThen = LocalSheetDismissThen.current
            TextButton(onClick = { dismissThen { onConfirm(); onDismiss() } }) {
                Text(stringResource(Res.string.common_delete))
            }
        },
        dismissButton = {
            val dismissAnimated = LocalSheetDismiss.current
            TextButton(onClick = { dismissAnimated() }) { Text(stringResource(Res.string.common_cancel)) }
        },
    )
}

