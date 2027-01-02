package com.screenrotator3.app.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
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
 * 桌面小部件（Glance）：三套视觉共用同一份状态与点击链路，只切换视觉层。
 *
 * - 默认主题（[WidgetAppearance.DEFAULT]）：底盘 / 选中填充跟随应用主题深浅，卡片高度对齐桌面应用图标（56dp），
 *   1×1 为直径 56dp 的圆形（圆形底盘 + 圆形主题色选中键帽），多键为 18dp 圆角矩形；
 *   选中键以主题色整块填充、未选中键不画边框与背景只留图标，图标固定尺寸（2×1 快捷 / 方向网格 22dp、4×1 放大到 30dp、1×1 随键帽放大到约 46dp），
 *   4×1 相邻两个均未选中的键之间在 5dp 键间缝里画 1×18dp 短竖分隔线（紧挨选中键的间隙不画），无任何赛博装饰；
 * - 霓虹键帽（NEON）：可见底盘高度同样固定为 56dp（[DefaultWidgetHeight]，与桌面应用图标等高、宿主内垂直居中，
 *   1×1 为 56×56dp 正方形底盘），顶导轨 + 键帽行整体收进 56dp 底盘（键帽行固定 42dp，4×1 选中框同步收为 42×42dp）；
 * - HUD 面板：切角霓虹底板可见高度同样固定为 56dp（与桌面应用图标等高、宿主内居中，1×1 为 56×56dp 正方形面板），
 *   4×1 图标与柔光保持原尺寸的 77%（41.2dp / 45.8dp）。
 * - 配色：霓虹键帽与 HUD 面板同为深空蓝黑金属底盘 + 电光青主霓虹 + 品红点缀，固定走
 *   [WidgetCyberPalette]，不随 Material You 变成浅 pastel 色。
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
        // 应用主题深浅（供默认主题外观选浅 / 深色板）；赛博两套外观固定深色，不读这个值
        val themeDarkFlow = RotationWidgetRepository.observeAppTheme(appContext)
        val themeDarkInitial = themeDarkFlow.value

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
            val isDark by themeDarkFlow.collectAsState(themeDarkInitial)
            WidgetContent(variant, state, hasPermission, appearance, isDark)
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


/** 外观分发：在默认主题、main 的霓虹键帽与 36c34b88 的 HUD 面板三套视觉之间切换，交互与状态完全共用。 */
@androidx.compose.runtime.Composable
private fun WidgetContent(
    variant: WidgetVariant,
    state: RotationWidgetState,
    hasPermission: Boolean,
    appearance: WidgetAppearance,
    isDark: Boolean,
) {
    when (appearance) {
        WidgetAppearance.DEFAULT -> DefaultWidgetContent(variant, state, hasPermission, isDark)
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

/** 霓虹键帽可见底盘高度：与桌面应用图标等高（与 [DefaultWidgetHeight] 同为 56dp；顶层属性按声明顺序初始化，此处显式写 56.dp），在约 77dp 宿主内垂直居中。 */
internal val NeonChassisHeight: Dp = 56.dp

/**
 * 霓虹多键底盘纵向分配（合计精确 56dp）：
 * 上内边距 2dp + 顶导轨行 4dp + 导轨间距 3dp + 键帽行 42dp + 底部刻度行 5dp。
 */
internal val NeonContentPadTop: Dp = 2.dp

/** 霓虹多键顶导轨行高（4dp 行内垂直居中画 2dp 指示点线）与导轨到键帽行的间距。 */
internal val NeonRailRowHeight: Dp = 4.dp
internal val NeonRailSpacer: Dp = 3.dp

/** 底部微刻度行高：位于键帽行下方，右对齐放「点·点·线」弱信号刻度（2dp 条垂直居中）。 */
internal val NeonBottomTicksRowHeight: Dp = 5.dp

/**
 * 霓虹多键键帽行固定高度：56 - 2 - 4 - 3 - 5 = 42dp。
 * 固定值不依赖 LocalSize（HyperOS 上 LocalSize 常返回声明的 minHeight 40dp 而非真实宿主高），应用内预览同源。
 */
internal val NeonKeyHeight: Dp =
    NeonChassisHeight - NeonContentPadTop - NeonRailRowHeight - NeonRailSpacer - NeonBottomTicksRowHeight

/** 霓虹 1×1 中央反应堆图标框边长：56×56dp 底盘内取 40dp（电源矢量字形自带约一半上下留白，不碰顶灯与底灯带）。 */
internal val NeonTinyGlyphFrame: Dp = 40.dp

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
    // 1×1 底盘取正方形（宽取 min(宿主宽, 56dp)，避免宿主宽略大于 56dp 时拉伸），多键横向铺满宿主
    val tinySide = minOf(
        size.width.value.takeIf { it > 0f } ?: NeonChassisHeight.value,
        NeonChassisHeight.value,
    ).dp

    // 外层铺满宿主只负责 appWidgetBackground 与居中；可见赛博底盘固定 56dp 高（1×1 为 56dp 正方形），
    // 不再纵向撑满约 77dp 的宿主，上下留白与桌面应用图标（以及默认主题 / HUD 面板）对齐。
    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = (if (isTiny) {
                GlanceModifier.size(tinySide)
            } else {
                GlanceModifier.fillMaxWidth().height(NeonChassisHeight)
            }).background(ImageProvider(chassisRes)),
            contentAlignment = Alignment.Center,
        ) {
            when {
                !hasPermission -> NeonPermissionPrompt(
                    short = isTiny,
                    modifier = if (isTiny) GlanceModifier.size(44.dp)
                    else GlanceModifier.fillMaxSize().padding(horizontal = 7.dp, vertical = 4.dp),
                )
                isTiny -> NeonTinyToggle(state, modifier = GlanceModifier.fillMaxSize())
                variant == WidgetVariant.ROW_2X1 || variant == WidgetVariant.ROW_4X1 ||
                    variant == WidgetVariant.GRID_2X1 -> {
                    // 可见键帽布局保持原样（外层横向 7dp、键间 5dp Spacer、等宽键帽），只把不可见的点击热区
                    // 拆到底层：透明 N 等分格首尾相接铺满底盘整宽；上方视觉层不挂 clickable，触摸穿透到底层热区。
                    val keyHeight = NeonKeyHeight
                    val modes = when (variant) {
                        WidgetVariant.ROW_2X1 -> WidgetModes.compact
                        WidgetVariant.GRID_2X1 -> WidgetModes.grid
                        else -> WidgetModes.wide
                    }
                    val isGrid = modes == WidgetModes.grid
                    // 选中键下标（-1 表示无选中按钮，仅方向网格关闭时出现）：顶导轨指示点线据此定位
                    val selectedIndex = modes.indexOfFirst { mode ->
                        if (mode == RotationMode.AUTO) !state.active
                        else state.active && state.mode == mode
                    }.takeIf { it >= 0 }
                    // 用与视觉列相同的纵向结构（上内边距 2dp + 导轨行 4dp + 间距 3dp）把底层热区行
                    // 定位到 56dp 底盘内与可见键帽行完全相同的上下边界
                    Column(modifier = GlanceModifier.fillMaxWidth()) {
                        Spacer(GlanceModifier.height(NeonContentPadTop))
                        Spacer(GlanceModifier.height(NeonRailRowHeight + NeonRailSpacer))
                        ModeHitRow(
                            state = state,
                            modes = modes,
                            modifier = GlanceModifier.fillMaxWidth().height(keyHeight),
                        )
                        Spacer(GlanceModifier.height(NeonBottomTicksRowHeight))
                    }
                    Column(
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .padding(horizontal = 7.dp),
                    ) {
                        Spacer(GlanceModifier.height(NeonContentPadTop))
                        NeonHudRail(modes, selectedIndex, isGrid)
                        Spacer(GlanceModifier.height(NeonRailSpacer))
                        NeonModeVisualRow(
                            state,
                            modes = modes,
                            cellHeight = keyHeight,
                            // 4×1 格子较宽，选中框收成与键高相同的 42×42dp 居中（不超出 42dp 键行），图标位置不变
                            selectedFrameSize = if (variant == WidgetVariant.ROW_4X1) keyHeight else null,
                            unselectedDivider = variant == WidgetVariant.ROW_4X1,
                        )
                        NeonBottomRightTicks()
                    }
                }
                else -> Unit
            }
        }
    }
}

/**
 * 底部透明点击热区行：N 格 `defaultWeight()` 等分铺满整行宽度、相邻热区首尾相接，不画任何视觉元素。
 * 必须与上方非交互视觉层同层级叠放（本行先声明、视觉层后声明），用于消除键间缝与两端边距的点击死区，
 * 而不改变任何可见键帽的宽度或位置。
 */
@androidx.compose.runtime.Composable
private fun ModeHitRow(
    state: RotationWidgetState,
    modes: List<RotationMode>,
    modifier: GlanceModifier,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        modes.forEach { mode ->
            val selected = if (mode == RotationMode.AUTO) !state.active else state.active && state.mode == mode
            val ctx = LocalContext.current
            Box(
                modifier = GlanceModifier
                    .defaultWeight()
                    .fillMaxHeight()
                    .clickable(widgetClickAction(ctx, RotationService.widgetSetIntent(ctx, mode)))
                    .semantics { contentDescription = modeDescription(ctx, mode, selected) },
            ) {}
        }
    }
}

/**
 * 顶部赛博 HUD 导轨：只保留「青线 + 品红点」指示点线，随选中键移动——
 * 有选中按钮时亮色并水平居中移到该键帽槽位正上方；无选中按钮（方向网格关闭态）时暗色 [WidgetCyberPalette.LED_OFF]
 * 停在最左侧槽位起点。槽位划分与下方键帽行完全同构（快捷行等宽槽位 + 5dp 键间缝，方向网格等宽无缝槽位），
 * 不依赖宿主宽度换算，全部用固定 dp 的 Box 绘制，横竖厚度不受小部件宽高拉伸影响。
 */
@androidx.compose.runtime.Composable
private fun NeonHudRail(modes: List<RotationMode>, selectedIndex: Int?, isGrid: Boolean) {
    Row(
        modifier = GlanceModifier.fillMaxWidth().height(NeonRailRowHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        modes.forEachIndexed { i, _ ->
            if (!isGrid && i > 0) Spacer(GlanceModifier.width(5.dp))
            val isSelectedSlot = i == selectedIndex
            val isRestingSlot = selectedIndex == null && i == 0
            Box(
                modifier = GlanceModifier.defaultWeight().fillMaxHeight(),
                contentAlignment = if (isRestingSlot) Alignment.CenterStart else Alignment.Center,
            ) {
                if (isSelectedSlot) {
                    NeonIndicatorMotif(bright = true)
                } else if (isRestingSlot) {
                    NeonIndicatorMotif(bright = false)
                }
            }
        }
    }
}

/** 指示点线：16×2dp 青线 + 3dp 缝 + 4×2dp 品红点；无选中时两段一起收暗为 [WidgetCyberPalette.LED_OFF]。 */
@androidx.compose.runtime.Composable
private fun NeonIndicatorMotif(bright: Boolean) {
    Row(modifier = GlanceModifier.height(2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            GlanceModifier.width(16.dp).height(2.dp)
                .background(if (bright) C_CYAN else C_LED_OFF)
        ) {}
        Spacer(GlanceModifier.width(3.dp))
        Box(
            GlanceModifier.width(4.dp).height(2.dp)
                .background(if (bright) C_MAGENTA else C_LED_OFF)
        ) {}
    }
}

/**
 * 底盘右下角弱信号刻度（原顶导轨右端装饰移到右下角）：两个 3×2dp 点 + 14×2dp 线。
 * 底部 5dp 行内上方 4dp 垂直居中画刻度、末尾留 1dp：刻度在键帽行下沿与底盘描边内侧之间上下各留 1dp；
 * 右端距底盘右缘 10dp（列内 7dp 横向内边距 + 末尾 3dp 留白，避开 15dp 圆角弧线）。
 */
@androidx.compose.runtime.Composable
private fun NeonBottomRightTicks() {
    Column(modifier = GlanceModifier.fillMaxWidth()) {
        Row(
            modifier = GlanceModifier.fillMaxWidth().height(NeonBottomTicksRowHeight - 1.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(GlanceModifier.defaultWeight())
            Box(GlanceModifier.width(3.dp).height(2.dp).background(C_RAIL_DIM)) {}
            Spacer(GlanceModifier.width(2.dp))
            Box(GlanceModifier.width(3.dp).height(2.dp).background(C_RAIL_DIM)) {}
            Spacer(GlanceModifier.width(3.dp))
            Box(GlanceModifier.width(14.dp).height(2.dp).background(C_RAIL_DIM)) {}
            Spacer(GlanceModifier.width(3.dp))
        }
        Spacer(GlanceModifier.height(1.dp))
    }
}

/** 存活会话内的开关翻转追踪（普通字段，不触发 Snapshot 重组写回）。 */
private class TinyTransitionTracker(var active: Boolean, var fromActive: Boolean? = null)

/**
 * 1×1：深空反应堆开关。外框、顶导轨与底部能量灯随开关切换，中间 [NeonTinyGlyphFrame]（40dp）方框内保留
 * 呼吸光环 WebP 与双向淡出过渡；图层固定正方形尺寸，避免把字形拉成椭圆，上下 5dp 处灯带与字形留白互不重叠。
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
        // 中央 40×40dp 正方形反应堆图标区
        Box(
            modifier = GlanceModifier.size(NeonTinyGlyphFrame),
            contentAlignment = Alignment.Center,
        ) {
            if (state.active) {
                Image(
                    provider = ImageProvider(R.drawable.widget_tiny_breath_anim),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(glyphTint),
                    modifier = GlanceModifier.size(NeonTinyGlyphFrame),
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
                    modifier = GlanceModifier.size(NeonTinyGlyphFrame),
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

        // 顶部双联导轨灯：开启为青/品红，关闭时与底部能量灯一起收暗为 C_LED_OFF
        Column(
            modifier = GlanceModifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalAlignment = Alignment.Top,
        ) {
            Spacer(GlanceModifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    GlanceModifier.width(12.dp).height(2.dp)
                        .background(if (state.active) C_CYAN else C_LED_OFF)
                ) {}
                Spacer(GlanceModifier.width(3.dp))
                Box(
                    GlanceModifier.width(5.dp).height(2.dp)
                        .background(if (state.active) C_MAGENTA else C_LED_OFF)
                ) {}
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
            Spacer(GlanceModifier.height(5.dp))
        }
    }
}

/**
 * 纯视觉键帽行（不挂 clickable / semantics，触摸交给底层 [ModeHitRow]）：
 * 快捷行恢复原来的键间 5dp Spacer 等宽键帽；方向网格保持原来的四格内缩 2.5dp 视觉排布。
 * [selectedFrameSize] 非空时（4×1 传键高 42dp），可见选中框收进该固定尺寸的内层方框居中，
 * 外层槽位宽度与图标中心位置不变，热区仍由底层 [ModeHitRow] 整宽无缝覆盖。
 * [unselectedDivider] 为 true 时（仅 4×1），相邻两个均未选中的键之间在原 5dp 间隙内居中画一条
 * 1×18dp 弱信号色短竖分隔线（分隔线本身占满原 5dp 槽位宽度，不改变键距与图标中心）；紧挨选中框的间隙不画。
 */
@androidx.compose.runtime.Composable
private fun NeonModeVisualRow(
    state: RotationWidgetState,
    modes: List<RotationMode>,
    cellHeight: Dp,
    selectedFrameSize: Dp? = null,
    unselectedDivider: Boolean = false,
) {
    Row(
        modifier = GlanceModifier.fillMaxWidth().height(cellHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (modes == WidgetModes.grid) {
            modes.forEach { mode ->
                val selected = state.active && state.mode == mode
                Box(
                    modifier = GlanceModifier.defaultWeight().height(cellHeight),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = GlanceModifier
                            .fillMaxSize()
                            .padding(horizontal = 2.5.dp)
                            .then(
                                if (selected) GlanceModifier.background(
                                    ImageProvider(R.drawable.widget_cyber_key_on)
                                ) else GlanceModifier
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        NeonKeyCapVisuals(mode, selected)
                    }
                }
            }
        } else {
            modes.forEachIndexed { i, mode ->
                val selected = if (mode == RotationMode.AUTO) !state.active else state.active && state.mode == mode
                if (i > 0) {
                    val prevMode = modes[i - 1]
                    val prevSelected =
                        if (prevMode == RotationMode.AUTO) !state.active else state.active && state.mode == prevMode
                    if (unselectedDivider && !selected && !prevSelected) {
                        Box(
                            modifier = GlanceModifier.width(5.dp).height(cellHeight),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(GlanceModifier.width(1.dp).height(18.dp).background(C_RAIL_DIM)) {}
                        }
                    } else {
                        Spacer(GlanceModifier.width(5.dp))
                    }
                }
                Box(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .height(cellHeight),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = GlanceModifier
                            .then(
                                if (selectedFrameSize != null) {
                                    GlanceModifier.size(selectedFrameSize)
                                } else {
                                    GlanceModifier.fillMaxSize()
                                }
                            )
                            .then(
                                if (selected) GlanceModifier.background(
                                    ImageProvider(R.drawable.widget_cyber_key_on)
                                ) else GlanceModifier
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        NeonKeyCapVisuals(mode, selected)
                    }
                }
            }
        }
    }
}

private fun modeDescription(
    ctx: android.content.Context,
    mode: RotationMode,
    selected: Boolean,
): String = when {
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

/** 键帽内部视觉：只留图标（选中冰青白 / 未选中钢蓝灰），选中框内不再画底灯与角标等点线装饰 */
@androidx.compose.runtime.Composable
private fun NeonKeyCapVisuals(mode: RotationMode, selected: Boolean) {
    Image(
        provider = ImageProvider(widgetIconRes(mode)),
        contentDescription = null,
        colorFilter = ColorFilter.tint(if (selected) C_ICON_ON else C_ICON_OFF),
        modifier = GlanceModifier.size(23.dp),
    )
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

// ---------------------------------------------------------------- 默认主题外观

/** 默认主题多键图标固定边长：不随格子宽高缩放，保证桌面与应用内预览（真实宿主尺寸）逐像素一致。 */
private val DefaultIconSize: Dp = 22.dp

/**
 * 默认主题 4×1 图标边长：4×1 五键等分后每键槽位宽约 60dp，22dp 图标在 46dp 键高里显得过小，
 * 放大到 30dp（手机轮廓墨迹约 25dp 高 ≈ 键高的 54%）；2×1 快捷（键宽约 43dp）与方向网格（约 33dp）仍用 [DefaultIconSize]。
 */
internal val DefaultWideIconSize: Dp = 30.dp

/**
 * 默认主题 4×1 选中键帽左右各自内缩量：4×1 槽位约 60dp 宽，选中底色整格铺满显得过宽，
 * 左右各收 [DefaultWideKeyBgInset]（约 50×46dp）并在格内居中；槽位宽度、图标中心与底层整宽热区均不变。
 */
internal val DefaultWideKeyBgInset: Dp = 5.dp

/**
 * 默认主题 1×1 电源符号边长（矢量自带留白，实际字形约占框的一半）：随 1×1 键帽放大——
 * 取卡片短边减去两侧 [DefaultWidgetPadding]（56dp 卡片 → 46dp 框、字形 ≈22dp≈60px），
 * 不再是此前固定的 26dp（字形仅 12.4dp≈34px）。上限 [DefaultTinyIconMax]，
 * 部分 ROM 的 LocalSize 异常时回落到旧值 [DefaultTinyIconMin] 兜底。
 */
private val DefaultTinyIconMin: Dp = 26.dp
private val DefaultTinyIconMax: Dp = 46.dp

/** 默认主题底盘内边距：键帽与底盘边缘的留白，键间缝同为此值（底盘色从缝里透出） */
private val DefaultWidgetPadding: Dp = 5.dp

/** 默认主题 4×1 相邻未选中键之间的短分隔线长度（1dp 宽，在 5dp 键间缝内垂直居中；与霓虹 4×1 的 1×18dp 分隔线同几何） */
private val DefaultDividerHeight: Dp = 18.dp

/**
 * 默认主题卡片高度：与桌面应用图标等高（HyperOS 实测应用图标 56dp 见方）。
 * 宿主 1 格约 77dp 高，卡片在宿主内垂直居中、上下留白——1×1 由此成为直径 56dp 的圆（见 [DefaultWidgetContent]），
 * 多键行高也与应用图标一致。
 */
internal val DefaultWidgetHeight: Dp = 56.dp

/**
 * 默认主题：surface 底盘 + 主题色选中键帽；未选中键不画边框与背景，只在底盘上留图标。
 *
 * 布局与霓虹键帽同构（底层 [ModeHitRow] 整宽无缝热区 + 上层纯视觉键帽不挂点击），
 * 但没有导轨、灯带与微标：底盘内边距 5dp，四键以 5dp 间距等分；卡片固定 [DefaultWidgetHeight] 高。
 * 多键图标边长写死（2×1 快捷 / 方向网格 [DefaultIconSize]，4×1 [DefaultWideIconSize]），
 * 4×1 选中底色左右各内缩 [DefaultWideKeyBgInset] 居中（约 50×46dp，槽位与热区不变）；
 * 1×1 底盘 / 选中键帽 / 缺权限提示都换成 oval 圆形 drawable，卡片取正方形（直径 [DefaultWidgetHeight]）居中，
 * 符号取卡片短边减两侧内边距（[DefaultTinyIconMin]..[DefaultTinyIconMax]）——不能再用 `fillMaxSize().padding()` 反推，
 * 桌面 2×1 实际宽度只有约 148dp，网格四等分后每格只剩约 33dp，层层内缩会把图标缩成小点
 * （dea2cb01 报告 D1），而应用内预览画布较大盖住了这个问题。
 */
@Composable
private fun DefaultWidgetContent(
    variant: WidgetVariant,
    state: RotationWidgetState,
    hasPermission: Boolean,
    isDark: Boolean,
) {
    val size = LocalSize.current
    val palette = WidgetDefaultPalette.forDark(isDark)
    val isTiny = variant == WidgetVariant.TINY_1X1
    // 1×1 为圆形：底盘 / 选中键帽 / 缺权限提示都走 oval drawable；多键仍为 18dp 圆角矩形
    val chassisRes = when {
        isTiny && isDark -> R.drawable.widget_default_chassis_circle_dark
        isTiny -> R.drawable.widget_default_chassis_circle_light
        isDark -> R.drawable.widget_default_chassis_dark
        else -> R.drawable.widget_default_chassis_light
    }
    // 1×1 卡片取正方形：宿主宽约 56.4dp 略大于 56dp 高，直接 fillMaxWidth 会拉成椭圆。
    // 直径仍取 DefaultWidgetHeight（56dp，与桌面应用图标同高）；LocalSize 异常（≤0）时回落 56dp。
    val tinySide = minOf(
        size.width.value.takeIf { it > 0f } ?: DefaultWidgetHeight.value,
        DefaultWidgetHeight.value,
    ).dp

    // 外层铺满宿主只负责 appWidgetBackground 与居中；可见卡片固定 56dp 高（1×1 为 56dp 直径圆），不再纵向撑满 77dp 宿主
    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = (if (isTiny) {
                GlanceModifier.size(tinySide)
            } else {
                GlanceModifier.fillMaxWidth().height(DefaultWidgetHeight)
            }).background(ImageProvider(chassisRes)),
            contentAlignment = Alignment.Center,
        ) {
            when {
                !hasPermission -> Box(
                    modifier = GlanceModifier.fillMaxSize().padding(DefaultWidgetPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    DefaultPermissionPrompt(
                        short = isTiny,
                        palette = palette,
                        isDark = isDark,
                        modifier = GlanceModifier.fillMaxSize(),
                    )
                }

                isTiny -> DefaultTinyToggle(
                    state = state,
                    palette = palette,
                    isDark = isDark,
                    modifier = GlanceModifier.fillMaxSize(),
                )

                else -> {
                    // 键帽高度 = 卡片 56dp - 上下各 5dp 内边距 = 46dp，不依赖 LocalSize（部分 ROM 返回声明 minHeight）
                    val keyHeight = DefaultWidgetHeight - DefaultWidgetPadding * 2
                    val modes = when (variant) {
                        WidgetVariant.ROW_2X1 -> WidgetModes.compact
                        WidgetVariant.GRID_2X1 -> WidgetModes.grid
                        else -> WidgetModes.wide
                    }
                    // 底层透明热区与可见键帽同高同位（纵向只有底盘 5dp 内边距，没有霓虹的导轨占位）
                    Column(modifier = GlanceModifier.fillMaxWidth().padding(vertical = DefaultWidgetPadding)) {
                        ModeHitRow(
                            state = state,
                            modes = modes,
                            modifier = GlanceModifier.fillMaxWidth().height(keyHeight),
                        )
                    }
                    Column(
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .padding(horizontal = DefaultWidgetPadding, vertical = DefaultWidgetPadding),
                    ) {
                        DefaultModeVisualRow(
                            state = state,
                            modes = modes,
                            cellHeight = keyHeight,
                            iconSize = if (variant == WidgetVariant.ROW_4X1) DefaultWideIconSize
                            else DefaultIconSize,
                            palette = palette,
                            isDark = isDark,
                            unselectedDivider = variant == WidgetVariant.ROW_4X1,
                            selectedBgInset = if (variant == WidgetVariant.ROW_4X1) DefaultWideKeyBgInset
                            else 0.dp,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 纯视觉键帽行（不挂 clickable / semantics，触摸交给底层 [ModeHitRow]）：等分槽位，5dp 间距；仅选中键画主题色键帽，未选中只留图标。
 *
 * [unselectedDivider] 为 true 时（仅 4×1），相邻两个均未选中的键之间在原 5dp 间隙内居中画一条
 * 1×18dp 短竖分隔线（[WidgetDefaultPalette.divider]，分隔线槽位仍是原 5dp，不改变键距、图标中心与底层热区）；
 * 紧挨选中键的间隙不画，避免贴着选中键帽。
 * [selectedBgInset] 为选中键帽左右内缩量（仅 4×1 传 [DefaultWideKeyBgInset]，其余 0dp）：
 * 选中底色在外层槽位内左右各缩进该值并保持垂直满高、格内居中，图标仍居中于原槽位。
 */
@Composable
private fun DefaultModeVisualRow(
    state: RotationWidgetState,
    modes: List<RotationMode>,
    cellHeight: Dp,
    iconSize: Dp,
    palette: WidgetDefaultPalette,
    isDark: Boolean,
    unselectedDivider: Boolean = false,
    selectedBgInset: Dp = 0.dp,
) {
    val keyOnRes = if (isDark) R.drawable.widget_default_key_on_dark
    else R.drawable.widget_default_key_on_light

    Row(
        modifier = GlanceModifier.fillMaxWidth().height(cellHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        modes.forEachIndexed { i, mode ->
            val selected = if (mode == RotationMode.AUTO) {
                !state.active
            } else {
                state.active && state.mode == mode
            }
            if (i > 0) {
                val prevMode = modes[i - 1]
                val prevSelected = if (prevMode == RotationMode.AUTO) {
                    !state.active
                } else {
                    state.active && state.mode == prevMode
                }
                if (unselectedDivider && !selected && !prevSelected) {
                    Box(
                        modifier = GlanceModifier.width(DefaultWidgetPadding).height(cellHeight),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            GlanceModifier
                                .width(1.dp)
                                .height(DefaultDividerHeight)
                                .background(ColorProvider(Color(palette.divider)))
                        ) {}
                    }
                } else {
                    Spacer(GlanceModifier.width(DefaultWidgetPadding))
                }
            }
            Box(
                modifier = GlanceModifier.defaultWeight().height(cellHeight),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    // 外层 Box 负责左右内缩（子布局扣掉 padding），内层 Box 才画键帽底色：
                    // 直接在同一 Box 上 background+padding 不会缩底色，必须拆成父子两层。
                    Box(
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .height(cellHeight)
                            .padding(horizontal = selectedBgInset),
                    ) {
                        Box(
                            modifier = GlanceModifier
                                .fillMaxWidth()
                                .height(cellHeight)
                                .background(ImageProvider(keyOnRes)),
                        ) {}
                    }
                }
                Image(
                    provider = ImageProvider(widgetIconRes(mode)),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(
                        ColorProvider(Color(if (selected) palette.onAccent else palette.iconOff))
                    ),
                    modifier = GlanceModifier.size(iconSize),
                )
            }
        }
    }
}

/**
 * 1×1：开启为主题色圆形键帽 + 粗笔画电源符号（白），关闭不画键帽底与描边、
 * 只在圆形底盘上留细笔画待机符号（text_secondary），与赛博两套的粗细编码一致，但无呼吸动图。
 */
@Composable
private fun DefaultTinyToggle(
    state: RotationWidgetState,
    palette: WidgetDefaultPalette,
    isDark: Boolean,
    modifier: GlanceModifier = GlanceModifier.fillMaxSize(),
) {
    val ctx = LocalContext.current
    val shown = if (state.active) state.mode else state.lastActive
    val description = if (state.active) {
        ctx.getString(R.string.widget_tiny_on_desc, ctx.getString(widgetTextLabelRes(shown)))
    } else {
        ctx.getString(R.string.widget_tiny_off_desc)
    }
    val size = LocalSize.current
    // 1×1 符号随键帽放大：卡片短边减两侧 5dp 内边距（56dp 卡片 → 46dp 框），与 WidgetsActivity 预览同一公式
    val tinyIconSize = (minOf(size.width.value, DefaultWidgetHeight.value) - DefaultWidgetPadding.value * 2f)
        .coerceIn(DefaultTinyIconMin.value, DefaultTinyIconMax.value).dp
    // 圆形键帽：与圆形底盘同径同心；Glance 同一节点上 background 不受 padding 影响（padding 只约束子节点图标），
    // 开启态 accent 圆直接铺满 56dp 底盘（与 v66 起方形版本整块填充一致），应用内预览按同一几何绘制
    val keyOnRes = if (isDark) R.drawable.widget_default_key_on_circle_dark
    else R.drawable.widget_default_key_on_circle_light

    Box(
        modifier = modifier
            .clickable(widgetClickAction(ctx, RotationService.widgetToggleIntent(ctx)))
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        val keyModifier = GlanceModifier
            .fillMaxSize()
            .padding(DefaultWidgetPadding)
            .let { if (state.active) it.background(ImageProvider(keyOnRes)) else it }
        Box(modifier = keyModifier, contentAlignment = Alignment.Center) {
            Image(
                provider = ImageProvider(
                    if (state.active) R.drawable.ic_power_standby_on else R.drawable.ic_power_standby
                ),
                contentDescription = null,
                colorFilter = ColorFilter.tint(
                    ColorProvider(Color(if (state.active) palette.onAccent else palette.iconOff))
                ),
                modifier = GlanceModifier.size(tinyIconSize),
            )
        }
    }
}

/** 缺少悬浮窗权限：默认主题下为警告键帽，点击前往授权 */
@Composable
private fun DefaultPermissionPrompt(
    short: Boolean,
    palette: WidgetDefaultPalette,
    isDark: Boolean,
    modifier: GlanceModifier = GlanceModifier.fillMaxSize(),
) {
    val ctx = LocalContext.current
    val intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${ctx.packageName}"),
    )
    // 1×1（short）为圆形底盘，警告键帽同样用 oval 版本；多键仍是圆角矩形
    val warnRes = when {
        short && isDark -> R.drawable.widget_default_key_warn_circle_dark
        short -> R.drawable.widget_default_key_warn_circle_light
        isDark -> R.drawable.widget_default_key_warn_dark
        else -> R.drawable.widget_default_key_warn_light
    }
    Box(
        modifier = modifier
            .background(ImageProvider(warnRes))
            .clickable(actionStartActivity(intent))
            .semantics { contentDescription = ctx.getString(R.string.widget_grant_desc) },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            provider = ImageProvider(R.drawable.ic_alert),
            contentDescription = null,
            colorFilter = ColorFilter.tint(ColorProvider(Color(palette.warn))),
            modifier = GlanceModifier.size(if (short) 24.dp else DefaultIconSize),
        )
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
    /** 霓虹底板与宿主格子之间的横向留白：太贴边会被系统圆角裁掉描边。 */
    val panelInset: Dp = 5.dp

    /** 可见面板高度：与桌面应用图标同高（复用 [DefaultWidgetHeight] = 56dp），在约 77dp 宿主内垂直居中。 */
    val panelHeight: Dp = DefaultWidgetHeight

    /** 图标区与霓虹描边之间的呼吸（和 [glowPad] 一起构成图标到描边的距离）。 */
    val contentInset: Dp = 4.dp

    /** 柔光比图标每边多出的一圈：既是选中态可见的光晕，也是图标到格边的呼吸。 */
    val glowPad: Dp = 3.dp

    /** 模式按钮之间的间距（2×1 / 4×1 快捷行用；方向网格四格无缝相邻，不再留 Spacer）。 */
    val gap: Dp = 4.dp

    /**
     * 4×1 快捷行专用内缩（仅 ROW_4X1）：面板压到 56dp 后内容区高为 56 - 2×4 = 48dp，
     * 这里保持上一轮已确认的 77% 图标框 41.2dp 与柔光 45.8dp 不变，避免改面板高度时图标被二次缩小：
     * 图标 48 - 2×3.4 = 41.2dp，柔光 48 - 2×1.1 = 45.8dp。其余档位仍用 [glowPad] / 满铺。
     */
    val wideIconPad: Dp = 3.4.dp
    val wideGlowPad: Dp = 1.1.dp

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
    val size = LocalSize.current
    val isTiny = variant == WidgetVariant.TINY_1X1
    // 1×1 面板取正方形（边长 min(宿主宽, 56dp)，与桌面应用图标同高）；LocalSize 异常（≤0）时回落 56dp
    val tinySide = minOf(
        size.width.value.takeIf { it > 0f } ?: DefaultWidgetHeight.value,
        DefaultWidgetHeight.value,
    ).dp

    // 外层铺满宿主只负责 appWidgetBackground 与居中；可见面板固定 56dp 高（1×1 为 56×56dp 正方形），
    // 不再纵向撑满约 77dp 的宿主格子，面板上下各留约 10.5dp 透明边与应用图标对齐。
    Box(
        modifier = GlanceModifier.fillMaxSize().appWidgetBackground(),
        contentAlignment = Alignment.Center,
    ) {
        // 非 1×1 面板左右各留 panelInset(5dp) 外边距（保持原面板宽度）；高度由子节点面板决定并由外层垂直居中
        Box(
            modifier = GlanceModifier
                .fillMaxWidth()
                .padding(horizontal = if (isTiny) 0.dp else HudWidgetMetrics.panelInset),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = if (isTiny) {
                    GlanceModifier.size(tinySide)
                } else {
                    GlanceModifier.fillMaxWidth().height(HudWidgetMetrics.panelHeight)
                },
                contentAlignment = Alignment.Center,
            ) {
                // 赛博朋克底板：九宫格 PNG，切角 / 描边 / 走线都随密度缩放，横竖拉伸不变形。
                // contentScale 必须显式给 FillBounds，铺满整块 56dp 高面板外框。
                Image(
                    provider = ImageProvider(R.drawable.widget_cyber_panel),
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    modifier = GlanceModifier.fillMaxSize(),
                )

                when {
                    isTiny -> Box(
                        modifier = GlanceModifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        HudTinyToggle(
                            state,
                            // 点按区铺满整块底板，字形只是里面的一枚符号
                            modifier = GlanceModifier.fillMaxSize(),
                        )
                    }
                    !hasPermission -> Box(
                        modifier = GlanceModifier.fillMaxSize().padding(HudWidgetMetrics.contentInset),
                        contentAlignment = Alignment.Center,
                    ) {
                        HudPermissionPrompt(short = isTiny, modifier = GlanceModifier.fillMaxSize())
                    }
                    else -> {
                        // 底层透明热区与面板内内容区同高同位（56 - 2×4 = 48dp，横向铺满面板内宽），
                        // 上方纯视觉层不挂 clickable；4dp 内容呼吸与图标内缩保持不变。
                        val modes = when (variant) {
                            WidgetVariant.GRID_2X1 -> WidgetModes.grid
                            WidgetVariant.ROW_2X1 -> WidgetModes.compact
                            else -> WidgetModes.wide
                        }
                        ModeHitRow(
                            state = state,
                            modes = modes,
                            modifier = GlanceModifier
                                .fillMaxSize()
                                .padding(vertical = HudWidgetMetrics.contentInset),
                        )
                        Box(
                            modifier = GlanceModifier
                                .fillMaxSize()
                                .padding(HudWidgetMetrics.contentInset),
                            contentAlignment = Alignment.Center,
                        ) {
                            HudModeVisualRow(
                                state = state,
                                modes = modes,
                                modifier = GlanceModifier.fillMaxSize(),
                            )
                        }
                    }
                }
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

/** 纯视觉 HUD 行（不挂 clickable / semantics）：快捷行保留原 4dp Spacer，网格保留原四格内缩排布；
 * 仅 4×1 快捷行把图标与选中柔光同步缩到 77%（[HudWidgetMetrics.wideIconPad] / [HudWidgetMetrics.wideGlowPad]）。 */
@androidx.compose.runtime.Composable
private fun HudModeVisualRow(
    state: RotationWidgetState,
    modes: List<RotationMode>,
    modifier: GlanceModifier = GlanceModifier.fillMaxSize(),
) {
    val isGrid = modes == WidgetModes.grid
    val isWide = modes == WidgetModes.wide
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        modes.forEachIndexed { i, mode ->
            if (!isGrid && i > 0) Spacer(GlanceModifier.width(HudWidgetMetrics.gap))
            HudModeVisualButton(
                mode = mode,
                selected = if (mode == RotationMode.AUTO) {
                    !state.active
                } else {
                    state.active && state.mode == mode
                },
                showGlow = !isGrid,
                iconPaddingH = when {
                    isGrid -> HudWidgetMetrics.gridIconPadH
                    isWide -> HudWidgetMetrics.wideIconPad
                    else -> HudWidgetMetrics.glowPad
                },
                // 网格不画柔光，图标纵向只留一半间距当呼吸，尽量撑满格子
                iconPaddingV = when {
                    isGrid -> HudWidgetMetrics.gap / 2f
                    isWide -> HudWidgetMetrics.wideIconPad
                    else -> HudWidgetMetrics.glowPad
                },
                glowInset = if (isWide) HudWidgetMetrics.wideGlowPad else 0.dp,
                modifier = GlanceModifier.defaultWeight().fillMaxHeight(),
            )
        }
    }
}

/**
 * 通用模式按钮纯视觉内容：图标居中，选中态在图标背后叠一圈柔光（亮青 vs 冷灰蓝区分选中 / 未选中）。
 * 点击与无障碍统一由底层 [ModeHitRow] 承接。
 *
 * 图标边长不写死：`fillMaxSize()` + `padding(iconPadding)` 交给 ImageView 自己按 Fit 缩放，
 * 于是永远等于「格子短边 - 2 × iconPadding」，宿主给多大就是多大；柔光同样 fillMaxSize，
 * 比图标每边多出那一圈就是可见光晕（[glowInset] 为柔光的额外内缩，仅 4×1 用来同步缩到 77%）。
 */
@androidx.compose.runtime.Composable
private fun HudModeVisualButton(
    mode: RotationMode,
    selected: Boolean,
    modifier: GlanceModifier,
    showGlow: Boolean = true,
    iconPaddingH: Dp = HudWidgetMetrics.glowPad,
    iconPaddingV: Dp = HudWidgetMetrics.glowPad,
    glowInset: Dp = 0.dp,
) {
    val fg = if (selected) HudAccent else HudIdle
    Box(modifier, contentAlignment = Alignment.Center) {
        if (selected && showGlow) {
            // 柔光铺满整格，图标再按 iconPadding 内缩：多出来的这一圈就是看得见的光晕
            Image(
                provider = ImageProvider(R.drawable.widget_cyber_glow),
                contentDescription = null,
                modifier = GlanceModifier.fillMaxSize().padding(glowInset),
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
