package com.screenrotator3.app.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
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
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.unit.ColorProvider
import com.screenrotator3.app.R
import com.screenrotator3.app.RotationMode
import com.screenrotator3.app.RotationService

/**
 * 四种固定尺寸的小部件档位。
 *
 * 小部件不支持在桌面拖动拉伸（各 provider 的 `resizeMode` 均为 `none`），
 * 每个尺寸由独立 Receiver 提供，添加时是什么格子数、之后就固定是什么布局。
 */
enum class WidgetVariant {
    /** 反应堆开关：1×1。 */
    TINY_1X1,

    /** 快捷模式：2×1，关闭 / 竖屏 / 横屏。 */
    ROW_2X1,

    /** 快捷模式：4×1，全部五种模式。 */
    ROW_4X1,

    /** 方向网格：2×1，两行两列四个固定方向（无电源开关）。 */
    GRID_2X1,
}

/**
 * 赛博朋克 HUD 风格桌面小部件。
 *
 * 视觉语言：深空蓝黑金属底盘 + 电光青主霓虹 + 品红微点缀；选中态由「发光双层描边 + 深青渐变
 * 键帽 + 冰青图标 + 底部能量灯带 + 品红微标」共同表达，未选中为冷钢蓝面板 + 细钢蓝描边 + 弱底灯。
 * 配色固定走 [WidgetCyberPalette]，不随 Material You 变成浅 pastel 色。
 */
class RotationWidget(private val variant: WidgetVariant) : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Single

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appContext = context.applicationContext
        val stateFlow = RotationWidgetRepository.observe(appContext)
        val initial = stateFlow.value
        val permissionFlow = RotationWidgetRepository.observeOverlayPermission(appContext)
        val hasPermissionInitial = Settings.canDrawOverlays(appContext)

        provideContent {
            DisposableEffect(variant) {
                if (variant == WidgetVariant.TINY_1X1) RotationWidgetRepository.onTinySessionStarted()
                onDispose {
                    if (variant == WidgetVariant.TINY_1X1) RotationWidgetRepository.onTinySessionStopped()
                }
            }
            val state by stateFlow.collectAsState(initial)
            val hasPermission by permissionFlow.collectAsState(hasPermissionInitial)
            WidgetContent(variant, state, hasPermission)
        }
    }
}

/** 各尺寸露出的模式集合：与应用五种真实模式保持一致。 */
internal object WidgetModes {
    val compact = listOf(RotationMode.AUTO, RotationMode.PORTRAIT, RotationMode.LANDSCAPE)

    val wide = listOf(
        RotationMode.AUTO,
        RotationMode.PORTRAIT,
        RotationMode.LANDSCAPE,
        RotationMode.REVERSE_PORTRAIT,
        RotationMode.REVERSE_LANDSCAPE,
    )

    val grid = listOf(
        RotationMode.PORTRAIT,
        RotationMode.LANDSCAPE,
        RotationMode.REVERSE_PORTRAIT,
        RotationMode.REVERSE_LANDSCAPE,
    )
}

@StringRes
private fun widgetTextLabelRes(mode: RotationMode): Int =
    if (mode == RotationMode.AUTO) R.string.widget_mode_off else mode.labelRes

/**
 * 小部件按钮点击：经透明中转 Activity 拉起前台服务，避免 Android 15+ 后台前台服务启动限制。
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
    if (mode == RotationMode.AUTO) R.drawable.ic_power_standby_mode else mode.tileIconRes

private val C_CYAN = ColorProvider(Color(WidgetCyberPalette.CYAN))
private val C_ICON_ON = ColorProvider(Color(WidgetCyberPalette.ICON_ON))
private val C_ICON_OFF = ColorProvider(Color(WidgetCyberPalette.ICON_OFF))
private val C_MAGENTA = ColorProvider(Color(WidgetCyberPalette.MAGENTA))
private val C_LED_OFF = ColorProvider(Color(WidgetCyberPalette.LED_OFF))
private val C_RAIL_DIM = ColorProvider(Color(WidgetCyberPalette.RAIL_DIM))
private val C_AMBER = ColorProvider(Color(WidgetCyberPalette.AMBER))

@androidx.compose.runtime.Composable
private fun WidgetContent(variant: WidgetVariant, state: RotationWidgetState, hasPermission: Boolean) {
    val size = LocalSize.current
    val isTiny = variant == WidgetVariant.TINY_1X1
    val chassisRes = when {
        !hasPermission -> R.drawable.widget_cyber_chassis
        isTiny && state.active -> R.drawable.widget_cyber_chassis_tiny_on
        isTiny -> R.drawable.widget_cyber_chassis_tiny_off
        else -> R.drawable.widget_cyber_chassis
    }

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(ImageProvider(chassisRes))
            .then(
                if (isTiny) GlanceModifier
                else if (variant == WidgetVariant.GRID_2X1) GlanceModifier.padding(
                    horizontal = 7.dp,
                    vertical = 4.dp,
                )
                else GlanceModifier.padding(horizontal = 7.dp, vertical = 6.dp)
            ),
        contentAlignment = Alignment.Center,
    ) {
        when {
            !hasPermission -> PermissionPrompt(
                short = isTiny,
                modifier = if (isTiny) GlanceModifier.size(44.dp) else GlanceModifier.fillMaxSize(),
            )
            isTiny -> TinyToggle(state, modifier = GlanceModifier.fillMaxSize())
            variant == WidgetVariant.ROW_2X1 || variant == WidgetVariant.ROW_4X1 -> {
                // 显式固定高度：Glance 1.1.1 的 defaultWeight 只展开 Row 宽度，Column 里嵌套纵向权重会退回 wrap-content
                val keyHeight = ((size.height.value - 12f).coerceIn(44f, 53f)).dp
                Column(modifier = GlanceModifier.fillMaxWidth()) {
                    HudTopRail()
                    Spacer(GlanceModifier.height(5.dp))
                    ModeRow(
                        state,
                        modes = if (variant == WidgetVariant.ROW_2X1) WidgetModes.compact else WidgetModes.wide,
                        cellHeight = keyHeight,
                    )
                }
            }
            variant == WidgetVariant.GRID_2X1 -> {
                val cellHeight = (((size.height.value - 11f) / 2f).coerceIn(22f, 29f)).dp
                Column(modifier = GlanceModifier.fillMaxWidth()) {
                    HudTopRail(compact = true)
                    Spacer(GlanceModifier.height(3.dp))
                    ModeGrid(state, cellHeight = cellHeight)
                }
            }
            else -> Unit
        }
    }
}

/**
 * 顶部赛博 HUD 导轨：左端青/品红双联能量条，右端弱信号刻度和细导轨线。
 * 全部用固定 dp 的 Box 绘制，横竖厚度不受小部件宽高拉伸影响。
 */
@androidx.compose.runtime.Composable
private fun HudTopRail(compact: Boolean = false) {
    Row(
        modifier = GlanceModifier.fillMaxWidth().height(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(GlanceModifier.width(if (compact) 12.dp else 16.dp).height(2.dp).background(C_CYAN)) {}
        Spacer(GlanceModifier.width(3.dp))
        Box(GlanceModifier.width(4.dp).height(2.dp).background(C_MAGENTA)) {}
        Spacer(GlanceModifier.defaultWeight())
        Box(GlanceModifier.width(3.dp).height(2.dp).background(C_RAIL_DIM)) {}
        Spacer(GlanceModifier.width(2.dp))
        Box(GlanceModifier.width(3.dp).height(2.dp).background(C_RAIL_DIM)) {}
        Spacer(GlanceModifier.width(3.dp))
        Box(GlanceModifier.width(if (compact) 10.dp else 14.dp).height(2.dp).background(C_RAIL_DIM)) {}
    }
}

/** 存活会话内的开关翻转追踪（普通字段，不触发 Snapshot 重组写回）。 */
private class TinyTransitionTracker(var active: Boolean, var fromActive: Boolean? = null)

/**
 * 1×1：深空反应堆开关。外框、顶导轨与底部能量灯随开关切换，中间 50dp 方框内保留原有的
 * 呼吸光环 WebP 与双向淡出过渡；图层固定正方形尺寸，避免在竖长 1×1 宿主里把字形拉成椭圆。
 */
@androidx.compose.runtime.Composable
private fun TinyToggle(state: RotationWidgetState, modifier: GlanceModifier = GlanceModifier.fillMaxSize()) {
    val ctx = LocalContext.current
    val shown = if (state.active) state.mode else state.lastActive
    val glyphTint = if (state.active) C_CYAN else C_ICON_OFF
    val description = if (state.active) {
        ctx.getString(R.string.widget_tiny_on_desc, ctx.getString(widgetTextLabelRes(shown)))
    } else {
        ctx.getString(R.string.widget_tiny_off_desc)
    }

    val tracker = remember {
        TinyTransitionTracker(
            active = state.active,
            fromActive = RotationWidgetRepository.recentTinySwitchFrom(state.active),
        )
    }
    if (tracker.active != state.active) {
        tracker.fromActive = tracker.active
        tracker.active = state.active
    }
    val transitionFrom = tracker.fromActive

    Box(
        modifier = modifier
            .clickable(widgetClickAction(ctx, RotationService.widgetToggleIntent(ctx)))
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        // 中央 50×50dp 正方形反应堆图标区
        Box(
            modifier = GlanceModifier.size(50.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (state.active) {
                Image(
                    provider = ImageProvider(R.drawable.widget_tiny_breath_anim),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(glyphTint),
                    modifier = GlanceModifier.size(50.dp),
                )
                if (transitionFrom != null) {
                    Image(
                        provider = ImageProvider(R.drawable.widget_tiny_off_glyph_fade_anim),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(C_ICON_OFF),
                        modifier = GlanceModifier.fillMaxSize(),
                    )
                }
            } else {
                Image(
                    provider = ImageProvider(R.drawable.ic_power_standby),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(glyphTint),
                    modifier = GlanceModifier.size(50.dp),
                )
                if (transitionFrom == true) {
                    Image(
                        provider = ImageProvider(R.drawable.widget_tiny_on_glyph_fade_anim),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(C_CYAN),
                        modifier = GlanceModifier.fillMaxSize(),
                    )
                }
            }
        }

        // 顶部双联导轨灯（用独立铺满层的 Column/Row + Spacer 定位，兼容 Glance 1.1.1 无 Box.align）
        Column(
            modifier = GlanceModifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalAlignment = Alignment.Top,
        ) {
            Spacer(GlanceModifier.height(7.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(GlanceModifier.width(12.dp).height(2.dp).background(C_CYAN)) {}
                Spacer(GlanceModifier.width(3.dp))
                Box(GlanceModifier.width(5.dp).height(2.dp).background(C_MAGENTA)) {}
            }
        }

        // 底部能量灯带：开启时长亮青条，关闭时收束为暗待机短条
        Column(
            modifier = GlanceModifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(
                GlanceModifier
                    .width(if (state.active) 20.dp else 10.dp)
                    .height(if (state.active) 3.dp else 2.dp)
                    .background(if (state.active) C_CYAN else C_LED_OFF)
            ) {}
            Spacer(GlanceModifier.height(7.dp))
        }
    }
}

/** 2×1 / 4×1：一排模式键帽 */
@androidx.compose.runtime.Composable
private fun ModeRow(
    state: RotationWidgetState,
    modes: List<RotationMode>,
    cellHeight: androidx.compose.ui.unit.Dp,
) {
    Row(
        modifier = GlanceModifier.fillMaxWidth().height(cellHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        modes.forEachIndexed { i, mode ->
            if (i > 0) Spacer(GlanceModifier.width(5.dp))
            ModeButton(
                mode = mode,
                selected = if (mode == RotationMode.AUTO) !state.active else state.active && state.mode == mode,
                grid = false,
                modifier = GlanceModifier.defaultWeight().height(cellHeight),
            )
        }
    }
}

/** 2×1 方向网格：两行两列四个固定方向（无电源开关） */
@androidx.compose.runtime.Composable
private fun ModeGrid(state: RotationWidgetState, cellHeight: androidx.compose.ui.unit.Dp) {
    Column(modifier = GlanceModifier.fillMaxWidth()) {
        WidgetModes.grid.chunked(2).forEachIndexed { index, rowModes ->
            if (index > 0) Spacer(GlanceModifier.height(4.dp))
            Row(
                modifier = GlanceModifier.fillMaxWidth().height(cellHeight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                rowModes.forEachIndexed { i, mode ->
                    if (i > 0) Spacer(GlanceModifier.width(5.dp))
                    ModeButton(
                        mode = mode,
                        selected = state.active && state.mode == mode,
                        grid = true,
                        modifier = GlanceModifier.defaultWeight().height(cellHeight),
                    )
                }
            }
        }
    }
}

/**
 * 赛博朋克模式键帽（保持仅图标、无文字标签）：
 * 选中 = 双层青光环描边深青键帽 + 冰青图标 + 底部青色能量条 + 右上品红微标；
 * 未选中 = 钢蓝金属面板 + 钢蓝灰图标 + 弱底灯。网格键改为右侧竖向能量条。
 */
@androidx.compose.runtime.Composable
private fun ModeButton(
    mode: RotationMode,
    selected: Boolean,
    grid: Boolean,
    modifier: GlanceModifier,
) {
    val ctx = LocalContext.current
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
        .background(
            ImageProvider(
                if (grid) {
                    if (selected) R.drawable.widget_cyber_key_grid_on else R.drawable.widget_cyber_key_grid_off
                } else {
                    if (selected) R.drawable.widget_cyber_key_on else R.drawable.widget_cyber_key_off
                }
            )
        )
        .clickable(widgetClickAction(ctx, RotationService.widgetSetIntent(ctx, mode)))
        .semantics { contentDescription = description }

    Box(
        modifier = clickModifier,
        contentAlignment = Alignment.Center,
    ) {
        Image(
            provider = ImageProvider(widgetIconRes(mode)),
            contentDescription = null,
            colorFilter = ColorFilter.tint(if (selected) C_ICON_ON else C_ICON_OFF),
            modifier = GlanceModifier.size(if (grid) 18.dp else 23.dp),
        )
        if (grid) {
            Row(
                modifier = GlanceModifier.fillMaxSize(),
                horizontalAlignment = Alignment.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    GlanceModifier
                        .width(2.dp)
                        .height(10.dp)
                        .background(if (selected) C_CYAN else C_LED_OFF)
                ) {}
                Spacer(GlanceModifier.width(7.dp))
            }
        } else {
            Column(
                modifier = GlanceModifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalAlignment = Alignment.Bottom,
            ) {
                Box(
                    GlanceModifier
                        .width(if (selected) 16.dp else 8.dp)
                        .height(2.dp)
                        .background(if (selected) C_CYAN else C_LED_OFF)
                ) {}
                Spacer(GlanceModifier.height(5.dp))
            }
            Column(
                modifier = GlanceModifier.fillMaxSize(),
                horizontalAlignment = Alignment.End,
                verticalAlignment = Alignment.Top,
            ) {
                Spacer(GlanceModifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(GlanceModifier.width(4.dp).height(2.dp).background(if (selected) C_MAGENTA else C_RAIL_DIM)) {}
                    Spacer(GlanceModifier.width(5.dp))
                }
            }
        }
    }
}

/** 缺少悬浮窗权限：琥珀警示舱，点击前往授权 */
@androidx.compose.runtime.Composable
private fun PermissionPrompt(
    short: Boolean,
    modifier: GlanceModifier = GlanceModifier.fillMaxSize(),
) {
    val ctx = LocalContext.current
    val intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${ctx.packageName}"),
    )
    Box(
        modifier = modifier
            .background(ImageProvider(R.drawable.widget_cyber_key_warn))
            .clickable(actionStartActivity(intent))
            .semantics { contentDescription = ctx.getString(R.string.widget_grant_desc) },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            provider = ImageProvider(R.drawable.ic_alert),
            contentDescription = null,
            colorFilter = ColorFilter.tint(C_AMBER),
            modifier = GlanceModifier.size(if (short) 24.dp else 26.dp),
        )
        Column(
            modifier = GlanceModifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(GlanceModifier.width(14.dp).height(2.dp).background(C_AMBER)) {}
            Spacer(GlanceModifier.height(6.dp))
        }
    }
}
