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
import androidx.compose.ui.unit.Dp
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
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxHeight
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

    /** 方向网格：2×1，一行四键四个固定方向（无电源开关；HyperOS 实测单行宿主约 148×76.5dp，四键横排刚好放下）。 */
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
        val appearanceFlow = RotationWidgetRepository.observeAppearance(appContext)
        val appearanceInitial = appearanceFlow.value

        provideContent {
            DisposableEffect(variant) {
                if (variant == WidgetVariant.TINY_1X1) RotationWidgetRepository.onTinySessionStarted()
                onDispose {
                    if (variant == WidgetVariant.TINY_1X1) RotationWidgetRepository.onTinySessionStopped()
                }
            }
            val state by stateFlow.collectAsState(initial)
            val hasPermission by permissionFlow.collectAsState(hasPermissionInitial)
            val appearance by appearanceFlow.collectAsState(appearanceInitial)
            WidgetContent(variant, state, hasPermission, appearance)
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


/** 外观分发：在 main 的霓虹键帽与 36c34b88 的 HUD 面板两套视觉之间切换，交互与状态完全共用。 */
@androidx.compose.runtime.Composable
private fun WidgetContent(
    variant: WidgetVariant,
    state: RotationWidgetState,
    hasPermission: Boolean,
    appearance: WidgetAppearance,
) {
    when (appearance) {
        WidgetAppearance.NEON -> NeonWidgetContent(variant, state, hasPermission)
        WidgetAppearance.HUD -> HudWidgetContent(variant, state, hasPermission)
    }
}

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
private fun NeonWidgetContent(variant: WidgetVariant, state: RotationWidgetState, hasPermission: Boolean) {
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
                else GlanceModifier.padding(horizontal = 7.dp, vertical = 6.dp)
            ),
        contentAlignment = Alignment.Center,
    ) {
        when {
            !hasPermission -> NeonPermissionPrompt(
                short = isTiny,
                modifier = if (isTiny) GlanceModifier.size(44.dp) else GlanceModifier.fillMaxSize(),
            )
            isTiny -> NeonTinyToggle(state, modifier = GlanceModifier.fillMaxSize())
            variant == WidgetVariant.ROW_2X1 || variant == WidgetVariant.ROW_4X1 -> {
                // 显式固定高度：Glance 1.1.1 的 defaultWeight 只展开 Row 宽度，Column 里嵌套纵向权重会退回 wrap-content
                val keyHeight = ((size.height.value - 12f).coerceIn(44f, 53f)).dp
                Column(modifier = GlanceModifier.fillMaxWidth()) {
                    NeonHudTopRail()
                    Spacer(GlanceModifier.height(5.dp))
                    NeonModeRow(
                        state,
                        modes = if (variant == WidgetVariant.ROW_2X1) WidgetModes.compact else WidgetModes.wide,
                        cellHeight = keyHeight,
                    )
                }
            }
            variant == WidgetVariant.GRID_2X1 -> NeonModeGrid(
                state,
                modifier = GlanceModifier.fillMaxSize(),
            )
            else -> Unit
        }
    }
}

/**
 * 顶部赛博 HUD 导轨：左端青/品红双联能量条，右端弱信号刻度和细导轨线。
 * 全部用固定 dp 的 Box 绘制，横竖厚度不受小部件宽高拉伸影响。
 */
@androidx.compose.runtime.Composable
private fun NeonHudTopRail() {
    Row(
        modifier = GlanceModifier.fillMaxWidth().height(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(GlanceModifier.width(16.dp).height(2.dp).background(C_CYAN)) {}
        Spacer(GlanceModifier.width(3.dp))
        Box(GlanceModifier.width(4.dp).height(2.dp).background(C_MAGENTA)) {}
        Spacer(GlanceModifier.defaultWeight())
        Box(GlanceModifier.width(3.dp).height(2.dp).background(C_RAIL_DIM)) {}
        Spacer(GlanceModifier.width(2.dp))
        Box(GlanceModifier.width(3.dp).height(2.dp).background(C_RAIL_DIM)) {}
        Spacer(GlanceModifier.width(3.dp))
        Box(GlanceModifier.width(14.dp).height(2.dp).background(C_RAIL_DIM)) {}
    }
}

/** 存活会话内的开关翻转追踪（普通字段，不触发 Snapshot 重组写回）。 */
private class TinyTransitionTracker(var active: Boolean, var fromActive: Boolean? = null)

/**
 * 1×1：深空反应堆开关。外框、顶导轨与底部能量灯随开关切换，中间 50dp 方框内保留原有的
 * 呼吸光环 WebP 与双向淡出过渡；图层固定正方形尺寸，避免在竖长 1×1 宿主里把字形拉成椭圆。
 */
@androidx.compose.runtime.Composable
private fun NeonTinyToggle(state: RotationWidgetState, modifier: GlanceModifier = GlanceModifier.fillMaxSize()) {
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
private fun NeonModeRow(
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
            NeonModeButton(
                mode = mode,
                selected = if (mode == RotationMode.AUTO) !state.active else state.active && state.mode == mode,
                grid = false,
                modifier = GlanceModifier.defaultWeight().height(cellHeight),
            )
        }
    }
}

/**
 * 2×1 方向网格：参考 HUD 改为单行四键（无电源开关）。
 * 与 [HudModeGrid] 一样用整行 [Row] + 四格 defaultWeight 等分、不插 Spacer，图标尺寸交给布局，
 * 不靠 HyperOS 上返回声明尺寸的 LocalSize 反推；外层可点区无缝铺满，内层再留出键帽间的视觉缝。
 */
@androidx.compose.runtime.Composable
private fun NeonModeGrid(
    state: RotationWidgetState,
    modifier: GlanceModifier = GlanceModifier.fillMaxSize(),
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        WidgetModes.grid.forEach { mode ->
            NeonModeButton(
                mode = mode,
                selected = state.active && state.mode == mode,
                grid = true,
                modifier = GlanceModifier.defaultWeight().fillMaxHeight(),
            )
        }
    }
}

/**
 * 赛博朋克模式键帽（保持仅图标、无文字标签）：
 * 选中 = 双层青光环描边深青键帽 + 冰青图标 + 底部青色能量条；
 * 未选中 = 钢蓝金属面板 + 钢蓝灰图标 + 弱底灯。
 * 快捷行另有右上品红微标；方向网格四键为一行窄格，省略顶导轨与微标，底部能量条保留。
 */
@androidx.compose.runtime.Composable
private fun NeonModeButton(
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
        .clickable(widgetClickAction(ctx, RotationService.widgetSetIntent(ctx, mode)))
        .semantics { contentDescription = description }

    if (grid) {
        // 外层铺满整格响应点击（四格之间无不可触控的 Spacer 缝）；内层键帽左右各缩 2dp 形成 4dp 视觉间隔。
        Box(modifier = clickModifier, contentAlignment = Alignment.Center) {
            Box(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .padding(horizontal = 2.dp)
                    .background(
                        ImageProvider(
                            if (selected) R.drawable.widget_cyber_key_grid_on
                            else R.drawable.widget_cyber_key_grid_off
                        )
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    provider = ImageProvider(widgetIconRes(mode)),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(if (selected) C_ICON_ON else C_ICON_OFF),
                    modifier = GlanceModifier.fillMaxSize()
                        .padding(horizontal = 4.5.dp, vertical = 7.dp),
                )
                Column(
                    modifier = GlanceModifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Box(
                        GlanceModifier
                            .width(if (selected) 14.dp else 8.dp)
                            .height(2.dp)
                            .background(if (selected) C_CYAN else C_LED_OFF)
                    ) {}
                    Spacer(GlanceModifier.height(5.dp))
                }
            }
        }
        return
    }

    Box(
        modifier = clickModifier
            .background(
                ImageProvider(
                    if (selected) R.drawable.widget_cyber_key_on else R.drawable.widget_cyber_key_off
                )
            ),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            provider = ImageProvider(widgetIconRes(mode)),
            contentDescription = null,
            colorFilter = ColorFilter.tint(if (selected) C_ICON_ON else C_ICON_OFF),
            modifier = GlanceModifier.size(23.dp),
        )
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

/** 缺少悬浮窗权限：琥珀警示舱，点击前往授权 */
@androidx.compose.runtime.Composable
private fun NeonPermissionPrompt(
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

/**
 * 小部件尺寸表：改外观只动这一组常量。
 *
 * 这里全是「呼吸」而不是图标边长——图标边长交给布局算（`fillMaxSize()` + `padding()`，
 * ImageView 拿 `ContentScale.Fit` 自己缩到可用空间），因为桌面给的宿主尺寸取不到：
 * Glance 的 `LocalSize` 在 HyperOS 上返回的是 provider 声明的 `minWidth`/`minHeight`（110×40dp 之类），
 * 与宿主实际大小无关，按它反推只会把图标算小。改成布局驱动后，宿主给多大就用多大。
 */
private object HudWidgetMetrics {
    /** 霓虹底板与宿主格子之间的留白：太贴边会被系统圆角裁掉描边。 */
    val panelInset: Dp = 5.dp

    /** 图标区与霓虹描边之间的呼吸（和 [glowPad] 一起构成图标到描边的距离）。 */
    val contentInset: Dp = 4.dp

    /** 柔光比图标每边多出的一圈：既是选中态可见的光晕，也是图标到格边的呼吸。 */
    val glowPad: Dp = 3.dp

    /** 模式按钮之间的间距（2×1 / 4×1 快捷行用；方向网格四格无缝相邻，不再留 Spacer）。 */
    val gap: Dp = 4.dp

    /**
     * 方向网格图标的横向呼吸：四格无缝均分内容区（130dp → 每格 32.5dp），
     * 每侧留 3.5dp 后图标仍约 25.5dp；纵向呼吸仍用 [gap] / 2 = 2dp。
     * 这样按钮之间没有不可触控的 Spacer 缝，热区从 29.5dp 放宽到 32.5dp。
     */
    val gridIconPadH: Dp = 3.5.dp

    /** 1×1 电源符号与底板边缘的呼吸（1×1 宿主窄，2dp 才能让符号和 v41 的 46dp 一样大）。 */
    val glyphInset: Dp = 2.dp
}

/**
 * 小部件固定霓虹配色：青（选中）/ 冷灰蓝（未选中）/ 琥珀（缺权限警告）。
 *
 * 这里直接用固定色值而不是 `ColorProvider(@ColorRes)`：后者由桌面进程解析资源，
 * 不同 ROM 上偶发取错包的颜色；色值与 `values/colors.xml` 的 `widget_neon*` 一一对应
 * （XML 侧的小部件预览用那几个 color 资源）。
 */
private val HudAccent: ColorProvider = ColorProvider(Color(0xFF8DFBFF))
private val HudIdle: ColorProvider = ColorProvider(Color(0xFF8199B4))
private val HudWarn: ColorProvider = ColorProvider(Color(0xFFFFC46B))

@androidx.compose.runtime.Composable
private fun HudWidgetContent(variant: WidgetVariant, state: RotationWidgetState, hasPermission: Boolean) {
    val isTiny = variant == WidgetVariant.TINY_1X1
    // 底板铺满宿主格子（1×1 满铺，其它档位留 5dp 呼吸避免描边被系统圆角裁掉），内容再叠在底板之上。
    Box(
        modifier = if (isTiny) {
            // 1×1 只留 2dp：底板的切角与霓虹描边已经贴着宿主卡片，太贴边会被系统圆角裁掉
            GlanceModifier.fillMaxSize().appWidgetBackground().padding(2.dp)
        } else {
            GlanceModifier
                .fillMaxSize()
                .appWidgetBackground()
                .padding(HudWidgetMetrics.panelInset)
        },
        contentAlignment = Alignment.Center,
    ) {
        // 赛博朋克底板：九宫格 PNG，切角 / 描边 / 走线都随密度缩放，横竖拉伸不变形。
        // contentScale 必须显式给 FillBounds：Glance 的 Image 默认是 Fit，会把 56dp 见方的底板
        // 按 min(宽, 高) 等比缩到宿主正中，非正方形的 2×1 / 4×1 就只剩中间一格，两侧图标溢出到底板外
        // （九宫格分片本身不受影响：Glance 走 setImageViewResource，ImageView 拿到的是 NinePatchDrawable）。
        Image(
            provider = ImageProvider(R.drawable.widget_cyber_panel),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = GlanceModifier.fillMaxSize(),
        )

        // 内容区：不自己算 dp，全部交给布局。外层 [HudWidgetMetrics.contentInset] 是图标到霓虹描边的呼吸，
        // 行列 / 按钮内部再用 fillMaxSize() + padding 让 ImageView 按 Fit 缩到「格子减呼吸」，
        // 宿主给多大就用多大（桌面宿主尺寸取不到，见 [WidgetMetrics] 的说明）。
        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .padding(if (isTiny) 0.dp else HudWidgetMetrics.contentInset),
            contentAlignment = Alignment.Center,
        ) {
            when {
                !hasPermission -> HudPermissionPrompt(
                    short = isTiny,
                    modifier = GlanceModifier.fillMaxSize(),
                )
                isTiny -> HudTinyToggle(
                    state,
                    // 点按区铺满整块底板，字形只是里面的一枚符号
                    modifier = GlanceModifier.fillMaxSize(),
                )
                variant == WidgetVariant.GRID_2X1 -> HudModeGrid(
                    state,
                    modifier = GlanceModifier.fillMaxSize(),
                )
                else -> HudModeRow(
                    state,
                    modes = if (variant == WidgetVariant.ROW_2X1) {
                        WidgetModes.compact
                    } else {
                        WidgetModes.wide
                    },
                    modifier = GlanceModifier.fillMaxSize(),
                )
            }
        }
    }
}

/**
 * 1×1：点按开 / 关，打开时恢复上次生效的方向。
 *
 * 开 / 关是同一枚电源符号的两个粗细版本（几何取自 b721de0，见 tools/bake_tiny_webp.py），
 * 背后统一压着赛博朋克底板（切角霓虹边框 + 顶部走线 + 右下角刻度）：
 * - 关闭态：细笔画待机符号（`ic_power_standby`，直径随格子自适应），冷灰蓝；
 * - 开启态：同一枚符号变粗（矢量 `ic_power_standby_on`，与关闭态共用几何），亮霓虹青；
 *   外面浮着一圈缓慢呼吸的辉光（`widget_tiny_breath`，20 帧 × 120ms，由 `animated-image` WebP
 *   在桌面进程 RenderThread 自驱播放，不耗应用侧常驻 CPU/Binder；颜色由 ColorFilter.tint 给出）。
 *   辉光位图里**不含字形**：以前粗笔画也烘在位图里，224px 帧在桌面被缩到约 118px，
 *   双线性采样没有 mipmap，圆弧边缘会出现阶梯毛刺，且每帧 2.2% 的呼吸缩放会让边缘抖动；
 *   换成矢量后由系统按实际屏幕尺寸重画，和 2×1 / 4×1 的图标一样干净；
 * - 开关切换：当 `active` 翻转（或翻转后 3 秒内组合被 Glance 冷重建）时叠一层一次性原生过渡
 *   （旧字形收束淡出），底层新状态图标从 t=0 就连续运行。720ms 播完停在全透明末帧，
 *   遮罩常驻组合内不做定时移除重组，避免 `setImageResource` 重载导致呼吸相位跳变或残影重播。
 *   b721de0 的点亮过冲 / 熄灭回弹关键帧没有烘焙进来：它们末帧不透明，塞不进「常驻到透明」的遮罩结构。
 */
@androidx.compose.runtime.Composable
private fun HudTinyToggle(
    state: RotationWidgetState,
    modifier: GlanceModifier = GlanceModifier.fillMaxSize(),
) {
    val ctx = LocalContext.current
    val shown = if (state.active) state.mode else state.lastActive
    // 开启 = 霓虹青（符号本身带呼吸辉光），关闭 = 冷灰蓝待机符号
    val fg = if (state.active) HudAccent else HudIdle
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
    // 字形框：铺满底板内边距，Image 的 Fit 会把它缩到 min(宽, 高)，宿主给多少就用多少
    val glyphModifier = GlanceModifier.fillMaxSize().padding(HudWidgetMetrics.glyphInset)

    Box(
        modifier = modifier
            .clickable(widgetClickAction(ctx, RotationService.widgetToggleIntent(ctx)))
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (state.active) {
            // 底层：常驻呼吸辉光（只有柔光，缩放不会露出锯齿），过渡期间被旧待机字形遮罩层覆盖
            Image(
                provider = ImageProvider(R.drawable.widget_hud_breath_anim),
                contentDescription = null,
                colorFilter = ColorFilter.tint(fg),
                modifier = glyphModifier,
            )
            // 上层：粗笔画电源符号，矢量绘制 → 任意密度都是干净的抗锯齿边缘
            Image(
                provider = ImageProvider(R.drawable.ic_power_standby_on),
                contentDescription = null,
                colorFilter = ColorFilter.tint(fg),
                modifier = glyphModifier,
            )
            if (transitionFrom != null) {
                // 关闭 → 开启：旧待机字形淡出（无底色后不再有底色面纱层）
                Image(
                    provider = ImageProvider(R.drawable.widget_tiny_off_glyph_fade_anim),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(HudIdle),
                    modifier = glyphModifier,
                )
            }
        } else {
            Image(
                provider = ImageProvider(R.drawable.ic_power_standby),
                contentDescription = null,
                colorFilter = ColorFilter.tint(fg),
                modifier = glyphModifier,
            )
            if (transitionFrom == true) {
                // 开启 → 关闭：旧开启电源图标淡出，露出下方静态待机字形
                Image(
                    provider = ImageProvider(R.drawable.widget_tiny_on_glyph_fade_anim),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(HudAccent),
                    modifier = glyphModifier,
                )
            }
        }
    }
}

/** 2×1 / 4×1：一排模式按钮 */
@androidx.compose.runtime.Composable
private fun HudModeRow(
    state: RotationWidgetState,
    modes: List<RotationMode>,
    modifier: GlanceModifier = GlanceModifier.fillMaxSize(),
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        modes.forEachIndexed { i, mode ->
            if (i > 0) Spacer(GlanceModifier.width(HudWidgetMetrics.gap))
            HudModeButton(
                mode = mode,
                // AUTO 即「关闭」：未锁定（含全局暂停）时它本身就是当前档位，必须同样高亮；
                // 若一律要求 state.active，关闭态下三个按钮会全都不高亮。
                selected = if (mode == RotationMode.AUTO) {
                    !state.active
                } else {
                    state.active && state.mode == mode
                },
                modifier = GlanceModifier.defaultWeight().fillMaxHeight(),
            )
        }
    }
}

/** 2×1 方向网格：一行四键四个固定方向（无电源开关，开关交给 1×1） */
@androidx.compose.runtime.Composable
private fun HudModeGrid(
    state: RotationWidgetState,
    modifier: GlanceModifier = GlanceModifier.fillMaxSize(),
) {
    // 单行 Row 无缝四等分：每格 defaultWeight 均分内容区宽度、fillMaxHeight 占满内容区高度，
    // 图标用 fillMaxSize + padding(横 3.5dp / 纵 2dp) 由布局算尺寸；不画柔光，选中只靠亮青图标区分。
    // 不插 Spacer：图标两侧的 padding 已经给出视觉间距，用 Spacer 反而会留下点不到的竖缝
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        WidgetModes.grid.forEachIndexed { _, mode ->
            HudModeButton(
                mode = mode,
                selected = state.active && state.mode == mode,
                showGlow = false,
                iconPaddingH = HudWidgetMetrics.gridIconPadH,
                // 网格不画柔光，图标纵向只留一半间距当呼吸，尽量撑满格子
                iconPaddingV = HudWidgetMetrics.gap / 2f,
                modifier = GlanceModifier.defaultWeight().fillMaxHeight(),
            )
        }
    }
}

/**
 * 通用模式按钮：图标居中，选中态在图标背后叠一圈柔光（亮青 vs 冷灰蓝区分选中 / 未选中）。
 *
 * 图标边长不写死：`fillMaxSize()` + `padding(iconPadding)` 交给 ImageView 自己按 Fit 缩放，
 * 于是永远等于「格子短边 - 2 × iconPadding」，宿主给多大就是多大；柔光同样 fillMaxSize，
 * 比图标每边多出那一圈就是可见光晕。
 */
@androidx.compose.runtime.Composable
private fun HudModeButton(
    mode: RotationMode,
    selected: Boolean,
    modifier: GlanceModifier,
    showGlow: Boolean = true,
    iconPaddingH: Dp = HudWidgetMetrics.glowPad,
    iconPaddingV: Dp = HudWidgetMetrics.glowPad,
) {
    val ctx = LocalContext.current
    // 选中 = 亮青，未选中 = 冷灰蓝：两态只差明暗与冷暖，与底板的霓虹描边同一套色
    val fg = if (selected) HudAccent else HudIdle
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

    Box(
        modifier
            .clickable(widgetClickAction(ctx, RotationService.widgetSetIntent(ctx, mode)))
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (selected && showGlow) {
            // 柔光铺满整格，图标再按 iconPadding 内缩：多出来的这一圈就是看得见的光晕
            Image(
                provider = ImageProvider(R.drawable.widget_cyber_glow),
                contentDescription = null,
                modifier = GlanceModifier.fillMaxSize(),
            )
        }
        Image(
            provider = ImageProvider(widgetIconRes(mode)),
            contentDescription = null,
            colorFilter = ColorFilter.tint(fg),
            modifier = GlanceModifier.fillMaxSize().padding(horizontal = iconPaddingH, vertical = iconPaddingV),
        )
    }
}

/** 缺少悬浮窗权限：整个小部件变为「点按授权」（仅警告图标，不显示文字） */
@androidx.compose.runtime.Composable
private fun HudPermissionPrompt(
    short: Boolean,
    modifier: GlanceModifier = GlanceModifier.fillMaxSize(),
) {
    val ctx = LocalContext.current
    val intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${ctx.packageName}"),
    )
    Column(
        modifier
            .clickable(actionStartActivity(intent))
            .semantics { contentDescription = ctx.getString(R.string.widget_grant_desc) },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            provider = ImageProvider(R.drawable.ic_alert),
            contentDescription = null,
            colorFilter = ColorFilter.tint(HudWarn),
            modifier = GlanceModifier.size(if (short) 24.dp else 28.dp),
        )
    }
}
