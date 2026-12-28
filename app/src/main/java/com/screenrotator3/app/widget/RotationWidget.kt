package com.screenrotator3.app.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import com.screenrotator3.app.R
import com.screenrotator3.app.RotationMode
import com.screenrotator3.app.RotationService

/**
 * 桌面小部件：不用打开 App，一键切换屏幕方向。
 *
 * 设计要点（对应《用 Jetpack Glance 设计屏幕旋转锁定应用的桌面小部件》交互设计）：
 * - 当前生效的方向用 primary 色高亮，其余方向弱化；图标形状本身也随方向/开关变化；
 * - 每个按钮通过透明中转页 [WidgetActionActivity] 拉起前台服务 [RotationService]（唯一写入方），
 *   不打开 App 界面，也不需要先广播；
 * - 缺少悬浮窗权限时整个小部件变成「点按授权」；
 * - 1×1 只有一个总开关，2×1 / 4×1 是一排模式按钮，2×2 / 4×2 是状态栏 + 网格；
 * - 配色走 [GlanceTheme]（Android 12+ Material You 动态取色，自动适配深色模式），
 *   圆角使用系统桌面小部件圆角 dimen。
 */
class RotationWidget : GlanceAppWidget() {

    companion object {
        private val TINY = DpSize(57.dp, 57.dp)    // 1×1
        private val ROW = DpSize(130.dp, 57.dp)    // 2×1
        private val WIDE = DpSize(250.dp, 57.dp)   // 4×1
        private val GRID = DpSize(130.dp, 130.dp)  // 2×2
        private val LARGE = DpSize(250.dp, 130.dp) // 4×2
    }

    // Responsive：系统会为每个尺寸预先生成布局，用户拉伸时切换不卡顿
    override val sizeMode = SizeMode.Responsive(setOf(TINY, ROW, WIDE, GRID, LARGE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appContext = context.applicationContext
        val stateFlow = RotationWidgetRepository.observe(appContext)
        val initial = RotationWidgetRepository.read(appContext)
        // 权限不能只在会话开始时读一次：Glance 会话会随状态流常驻，用户在系统设置里授权/撤销后
        // 必须让已存活的会话重新渲染，因此同样以流的方式观察（AppOps 回调 + 主动刷新信号兜底）
        val permissionFlow = RotationWidgetRepository.observeOverlayPermission(appContext)
        val hasPermissionInitial = Settings.canDrawOverlays(appContext)

        provideContent {
            val state by stateFlow.collectAsState(initial)
            val hasPermission by permissionFlow.collectAsState(hasPermissionInitial)
            GlanceTheme { // Android 12+ 自动使用动态取色
                WidgetContent(state, hasPermission)
            }
        }
    }
}

/**
 * 各尺寸露出的模式集合。
 *
 * 文档按「关闭 / 自动 / 竖屏 / 横屏 / 反向横屏 / 横屏自适应」建模；本应用实际的五种模式是
 * 跟随系统（即未锁定，小部件上显示为「关闭」）、竖屏、横屏、反向竖屏、反向横屏，
 * 因此这里按相同的信息密度映射到应用真实支持的五种模式，保证与 App / 通知栏 / 磁贴读写同一份状态。
 */
internal object WidgetModes {
    /** 2×1：最常用的三个（关闭 / 竖屏 / 横屏）。 */
    val compact = listOf(RotationMode.AUTO, RotationMode.PORTRAIT, RotationMode.LANDSCAPE)

    /** 4×1：全部五种模式。 */
    val wide = listOf(
        RotationMode.AUTO,
        RotationMode.PORTRAIT,
        RotationMode.LANDSCAPE,
        RotationMode.REVERSE_PORTRAIT,
        RotationMode.REVERSE_LANDSCAPE,
    )

    /** 2×2 / 4×2：网格里放四个固定方向，顶部电源键负责开/关（关闭态不占格子）。 */
    val grid = listOf(
        RotationMode.PORTRAIT,
        RotationMode.LANDSCAPE,
        RotationMode.REVERSE_PORTRAIT,
        RotationMode.REVERSE_LANDSCAPE,
    )
}

/** 按钮上的模式文案：反向模式在英文下分两行，窄格子里也能完整显示。 */
@StringRes
private fun widgetButtonLabelRes(mode: RotationMode): Int = when (mode) {
    RotationMode.AUTO -> R.string.widget_mode_off
    RotationMode.REVERSE_PORTRAIT -> R.string.widget_reverse_portrait
    RotationMode.REVERSE_LANDSCAPE -> R.string.widget_reverse_landscape
    else -> mode.labelRes
}

/** 单行（状态栏、无障碍描述）用的模式文案。 */
@StringRes
private fun widgetTextLabelRes(mode: RotationMode): Int =
    if (mode == RotationMode.AUTO) R.string.widget_mode_off else mode.labelRes

/**
 * 小部件按钮点击：经透明中转 Activity 拉起前台服务。
 *
 * Android 15 起，桌面进程通过 `PendingIntent.getForegroundService` 转发给应用的前台服务启动，
 * 在应用进程处于 cached 状态时会被系统拦下（`Background start not allowed ... startFg?=true`），
 * 表现为点小部件毫无反应；先启动一个透明 Activity 让进程短暂进入前台，再启动服务即可。
 */
private fun widgetClickAction(ctx: Context, serviceIntent: Intent): Action {
    val launch = Intent(serviceIntent)
        .setClass(ctx, WidgetActionActivity::class.java)
        .addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_NO_ANIMATION or
                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
        )
    return actionStartActivity(launch)
}

@DrawableRes
private fun widgetIconRes(mode: RotationMode): Int =
    if (mode == RotationMode.AUTO) R.drawable.ic_rotation_off else mode.tileIconRes

@androidx.compose.runtime.Composable
private fun WidgetContent(state: RotationWidgetState, hasPermission: Boolean) {
    val size = LocalSize.current
    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(android.R.dimen.system_app_widget_background_radius)
            .padding(6.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            !hasPermission -> PermissionPrompt()
            size.width < 110.dp -> TinyToggle(state)
            size.height < 110.dp -> ModeRow(
                state = state,
                modes = if (size.width >= 250.dp) WidgetModes.wide else WidgetModes.compact,
            )
            else -> ModeGrid(state, columns = if (size.width >= 250.dp) 4 else 2)
        }
    }
}

/** 1×1：点按开 / 关，打开时恢复上次生效的方向 */
@androidx.compose.runtime.Composable
private fun TinyToggle(state: RotationWidgetState) {
    val ctx = LocalContext.current
    val shown = if (state.active) state.mode else state.lastActive
    val bg = if (state.active) GlanceTheme.colors.primary else GlanceTheme.colors.surfaceVariant
    val fg = if (state.active) GlanceTheme.colors.onPrimary else GlanceTheme.colors.onSurfaceVariant
    val label = ctx.getString(widgetButtonLabelRes(if (state.active) shown else RotationMode.AUTO))
    val description = if (state.active) {
        ctx.getString(R.string.widget_tiny_on_desc, ctx.getString(widgetTextLabelRes(shown)))
    } else {
        ctx.getString(R.string.widget_tiny_off_desc)
    }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(16.dp)
            .background(bg)
            .clickable(widgetClickAction(ctx, RotationService.widgetToggleIntent(ctx)))
            .semantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            provider = ImageProvider(widgetIconRes(if (state.active) shown else RotationMode.AUTO)),
            contentDescription = null,
            colorFilter = ColorFilter.tint(fg),
            modifier = GlanceModifier.size(24.dp),
        )
        Text(
            text = label,
            style = TextStyle(color = fg, fontSize = 10.sp, textAlign = TextAlign.Center),
            maxLines = 2,
        )
    }
}

/** 2×1 / 4×1：一排模式按钮 */
@androidx.compose.runtime.Composable
private fun ModeRow(state: RotationWidgetState, modes: List<RotationMode>) {
    Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        modes.forEachIndexed { i, mode ->
            if (i > 0) Spacer(GlanceModifier.width(4.dp))
            ModeButton(
                mode = mode,
                selected = state.active && state.mode == mode,
                modifier = GlanceModifier.defaultWeight().fillMaxHeight(),
            )
        }
    }
}

/** 2×2 / 4×2：状态栏 + 网格 */
@androidx.compose.runtime.Composable
private fun ModeGrid(state: RotationWidgetState, columns: Int) {
    val ctx = LocalContext.current
    Column(GlanceModifier.fillMaxSize()) {
        // 顶部：当前状态 + 总开关
        Row(
            GlanceModifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val headerText = if (state.active) {
                ctx.getString(
                    if (columns == 2) R.string.widget_status_active_short
                    else R.string.widget_status_active,
                    ctx.getString(widgetTextLabelRes(state.mode))
                )
            } else {
                ctx.getString(R.string.widget_status_off)
            }
            Text(
                text = headerText,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = if (columns == 2) 12.sp else 14.sp,
                    fontWeight = FontWeight.Medium,
                ),
                modifier = GlanceModifier.defaultWeight(),
                maxLines = 1,
            )
            Box(
                modifier = GlanceModifier
                    .size(36.dp)
                    .cornerRadius(18.dp)
                    .clickable(widgetClickAction(ctx, RotationService.widgetToggleIntent(ctx)))
                    .semantics {
                        contentDescription = ctx.getString(
                            if (state.active) R.string.widget_power_off_desc
                            else R.string.widget_power_on_desc
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    provider = ImageProvider(R.drawable.ic_power),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(
                        if (state.active) GlanceTheme.colors.primary else GlanceTheme.colors.outline
                    ),
                    modifier = GlanceModifier.size(26.dp),
                )
            }
        }

        // 网格：Glance 没有固定列数的简单网格，用 Column + Row 拼
        WidgetModes.grid.chunked(columns).forEach { rowModes ->
            Spacer(GlanceModifier.height(4.dp))
            Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                rowModes.forEachIndexed { i, mode ->
                    if (i > 0) Spacer(GlanceModifier.width(4.dp))
                    ModeButton(
                        mode = mode,
                        selected = state.active && state.mode == mode,
                        modifier = GlanceModifier.defaultWeight().fillMaxHeight(),
                    )
                }
            }
        }
    }
}

/** 通用模式按钮 */
@androidx.compose.runtime.Composable
private fun ModeButton(
    mode: RotationMode,
    selected: Boolean,
    modifier: GlanceModifier,
) {
    val ctx = LocalContext.current
    val bg = if (selected) GlanceTheme.colors.primary else GlanceTheme.colors.secondaryContainer
    val fg = if (selected) GlanceTheme.colors.onPrimary else GlanceTheme.colors.onSecondaryContainer
    val description = when {
        selected && mode == RotationMode.AUTO -> ctx.getString(R.string.widget_mode_selected_off_desc)
        selected -> ctx.getString(
            R.string.widget_mode_selected_desc,
            ctx.getString(widgetTextLabelRes(mode))
        )
        mode == RotationMode.AUTO -> ctx.getString(R.string.widget_mode_unselected_off_desc)
        else -> ctx.getString(
            R.string.widget_mode_unselected_desc,
            ctx.getString(widgetTextLabelRes(mode))
        )
    }

    val clickModifier = modifier
        .cornerRadius(16.dp)
        .background(bg)
        .clickable(widgetClickAction(ctx, RotationService.widgetSetIntent(ctx, mode)))
        .semantics { contentDescription = description }

    val icon = @androidx.compose.runtime.Composable {
        Image(
            provider = ImageProvider(widgetIconRes(mode)),
            contentDescription = null,
            colorFilter = ColorFilter.tint(fg),
            modifier = GlanceModifier.size(22.dp),
        )
    }
    val label = @androidx.compose.runtime.Composable {
        Text(
            text = ctx.getString(widgetButtonLabelRes(mode)),
            style = TextStyle(color = fg, fontSize = 10.sp, textAlign = TextAlign.Center),
            maxLines = 2,
        )
    }

    Column(
        clickModifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Spacer(GlanceModifier.height(2.dp))
        label()
    }
}

/** 缺少悬浮窗权限：整个小部件变为「点按授权」 */
@androidx.compose.runtime.Composable
private fun PermissionPrompt() {
    val ctx = LocalContext.current
    val size = LocalSize.current
    val short = ctx.getString(R.string.widget_grant_short)
    val prompt = if (size.width < 110.dp) short else ctx.getString(R.string.widget_grant_title)
    val intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${ctx.packageName}"),
    )
    Column(
        GlanceModifier
            .fillMaxSize()
            .clickable(actionStartActivity(intent))
            .semantics { contentDescription = ctx.getString(R.string.widget_grant_desc) },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            provider = ImageProvider(R.drawable.ic_alert),
            contentDescription = null,
            colorFilter = ColorFilter.tint(GlanceTheme.colors.error),
            modifier = GlanceModifier.size(24.dp),
        )
        Text(
            text = prompt,
            style = TextStyle(
                color = GlanceTheme.colors.onSurface,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
            ),
            maxLines = 2,
        )
    }
}
