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
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.LocalSize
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
 * 小部件不再支持在桌面拖动把手拉伸（各 provider 的 `resizeMode` 均为 `none`），
 * 每个尺寸由独立 Receiver 提供，添加时是什么格子数、之后就固定是什么布局，
 * 不再按 `LocalSize` 猜测并跨档重排（例如横屏下把 2×2 挤成 5 按钮横排）。
 */
enum class WidgetVariant {
    /** 简洁开关：1×1。 */
    TINY_1X1,

    /** 快捷模式：2×1，关闭 / 竖屏 / 横屏。 */
    ROW_2X1,

    /** 快捷模式：4×1，全部五种模式。 */
    ROW_4X1,

    /** 方向网格：2×1，两行两列四个固定方向（无电源开关；HyperOS 实测单行宿主高约 76dp，正好放下两行 30dp 按钮）。 */
    GRID_2X1,
}

/** 小部件尺寸表：改外观只动这一组常量。 */
private object WidgetMetrics {
    /** 兜底图标边长（[LocalSize] 给不出可用高度时使用）。 */
    val icon: Dp = 26.dp

    /**
     * 柔光比图标每边多出的一圈：这一圈就是选中态可见的光晕（柔光直径 = 图标边长 + 2 × 本值）。
     * 图标想再大只能从这里和 [contentInset] 里抠，两者都是「图标到霓虹描边」的呼吸。
     */
    val glowPad: Dp = 3.dp

    /** 模式按钮之间的横向间距。 */
    val gap: Dp = 4.dp

    /** 霓虹底板与宿主格子之间的留白：太贴边会被系统圆角裁掉描边。 */
    val panelInset: Dp = 5.dp

    /** 图标与霓虹描边之间的呼吸（不含 [glowPad] 那圈光晕）。 */
    val contentInset: Dp = 4.dp
}

/**
 * 小部件固定霓虹配色：青（选中）/ 冷灰蓝（未选中）/ 琥珀（缺权限警告）。
 *
 * 这里直接用固定色值而不是 `ColorProvider(@ColorRes)`：后者由桌面进程解析资源，
 * 不同 ROM 上偶发取错包的颜色；色值与 `values/colors.xml` 的 `widget_neon*` 一一对应
 * （XML 侧的小部件预览用那几个 color 资源）。
 */
private val NeonAccent: ColorProvider = ColorProvider(Color(0xFF8DFBFF))
private val NeonIdle: ColorProvider = ColorProvider(Color(0xFF8199B4))
private val NeonWarn: ColorProvider = ColorProvider(Color(0xFFFFC46B))

/**
 * 固定尺寸桌面小部件：不用打开 App，一键切换屏幕方向。
 *
 * 外观是「赛博朋克 HUD」：
 * - 每个档位都铺一张四角 45° 切角的霓虹底板（`widget_cyber_panel`，九宫格 PNG：半透明深色玻璃
 *   + 青→紫→洋红渐变描边 + 内层发丝线 + 顶部走线 + 右下角数据刻度），切角与描边按屏幕密度缩放；
 * - 选中态 = 亮青图标 + 背后一圈径向柔光；未选中是冷灰蓝，两态只差明暗与冷暖；图标吃满整格高度；
 * - 霓虹配色固定（`values/colors.xml` 的 `widget_neon*`），不跟随 Material You 动态取色，
 *   浅色 / 深色壁纸下的观感一致；
 * - 每个按钮通过透明中转页 [WidgetActionActivity] 拉起前台服务 [RotationService]（唯一写入方），
 *   不打开 App 界面，也不需要先广播；
 * - 缺少悬浮窗权限时整个小部件变成「点按授权」；
 * - 布局由 [variant] 唯一决定（不可拖动拉伸）。
 */
class RotationWidget(private val variant: WidgetVariant) : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Single

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appContext = context.applicationContext
        val stateFlow = RotationWidgetRepository.observe(appContext)
        val initial = stateFlow.value
        // 权限不能只在会话开始时读一次：Glance 会话会随状态流常驻，用户在系统设置里授权/撤销后
        // 必须让已存活的会话重新渲染，因此同样以流的方式观察（AppOps 回调 + 主动刷新信号兜底）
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

    /** 2×1 方向网格：网格里放四个固定方向（无电源开关，开关交给 1×1）。 */
    val grid = listOf(
        RotationMode.PORTRAIT,
        RotationMode.LANDSCAPE,
        RotationMode.REVERSE_PORTRAIT,
        RotationMode.REVERSE_LANDSCAPE,
    )
}

/** 无障碍描述用的模式文案（界面上不显示任何模式文字，仅图标表示状态）。 */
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
    if (mode == RotationMode.AUTO) R.drawable.ic_power_standby_mode else mode.tileIconRes

@androidx.compose.runtime.Composable
private fun WidgetContent(variant: WidgetVariant, state: RotationWidgetState, hasPermission: Boolean) {
    val size = LocalSize.current
    val isTiny = variant == WidgetVariant.TINY_1X1
    val side = minOf(size.width, size.height).coerceAtMost(80.dp)
    // 底板铺满宿主格子（1×1 满铺，其它档位留 5dp 呼吸避免描边被系统圆角裁掉），内容再叠在底板之上。
    Box(
        modifier = if (isTiny) {
            // 1×1 只留 2dp：底板的切角与霓虹描边已经贴着宿主卡片，太贴边会被系统圆角裁掉
            GlanceModifier.fillMaxSize().appWidgetBackground().padding(2.dp)
        } else {
            GlanceModifier
                .fillMaxSize()
                .appWidgetBackground()
                .padding(WidgetMetrics.panelInset)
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
        if (!hasPermission) {
            PermissionPrompt(
                short = isTiny,
                modifier = GlanceModifier.fillMaxSize(),
            )
        } else if (isTiny) {
            // 字形直径跟着格子走：格子小的时候不能让电源符号顶着霓虹描边
            val glyph = (side - 10.dp).coerceIn(38.dp, 66.dp)
            TinyToggle(
                state,
                glyphSize = glyph,
                // 点按区铺满整块底板，字形只是里面的一枚符号
                modifier = GlanceModifier.fillMaxSize(),
            )
        } else {
            // 去了下划线，图标不必再给底部留槽位：内容区扣掉底板留白与上下呼吸后，
            // 剩下的高度全部交给图标，只留 [WidgetMetrics.glowPad] 那圈当选中态柔光的可见光晕。
            // 宿主实际高度可能比标称小（HyperOS 2×1 实测 ~63dp），因此按高度 / 宽度中较小的那个兜底。
            val availableHeight =
                (size.height - WidgetMetrics.panelInset * 2f - WidgetMetrics.contentInset * 2f)
                    .coerceIn(30.dp, 62.dp)
            val availableWidth =
                size.width - WidgetMetrics.panelInset * 2f - WidgetMetrics.contentInset * 2f
            when (variant) {
                WidgetVariant.ROW_2X1, WidgetVariant.ROW_4X1 -> {
                    val modes = if (variant == WidgetVariant.ROW_2X1) {
                        WidgetModes.compact
                    } else {
                        WidgetModes.wide
                    }
                    // 单格可用宽度 = 扣掉间距后的等分；图标取「可用高度」与「单格宽度」较小的那个，
                    // 4×1 五格 / 窄屏时不会互相顶到，宿主给得多就跟着变大。
                    val cellWidth =
                        (availableWidth - WidgetMetrics.gap * (modes.size - 1)) / modes.size
                    val iconSize =
                        (minOf(availableHeight, cellWidth) - WidgetMetrics.glowPad * 2f)
                            .coerceIn(20.dp, 52.dp)
                    ModeRow(
                        state,
                        modes = modes,
                        iconSize = iconSize,
                        modifier = GlanceModifier.fillMaxWidth().height(availableHeight),
                    )
                }
                WidgetVariant.GRID_2X1 -> {
                    // 2×1 方向网格：两行两列，格子小、不画柔光，图标直接撑到格子边界再留 4dp 呼吸。
                    val cellHeight = (availableHeight - WidgetMetrics.gap) / 2f
                    val cellWidth = (availableWidth - WidgetMetrics.gap) / 2f
                    ModeGrid(
                        state,
                        iconSize = (minOf(cellHeight, cellWidth) - WidgetMetrics.gap)
                            .coerceIn(16.dp, 34.dp),
                        modifier = GlanceModifier.fillMaxWidth().height(availableHeight),
                    )
                }
                WidgetVariant.TINY_1X1 -> Unit
            }
        }
    }
}

/**
 * 存活会话内的开关翻转追踪（普通字段，不触发 Snapshot 重组写回）。
 */
private class TinyTransitionTracker(var active: Boolean, var fromActive: Boolean? = null)

/**
 * 1×1：点按开 / 关，打开时恢复上次生效的方向。
 *
 * 开 / 关是同一枚电源符号的两个明暗版本（几何与关键帧取自 b721de0，见 tools/bake_tiny_webp.py），
 * 背后统一压着赛博朋克底板（切角霓虹边框 + 顶部走线 + 右下角刻度）：
 * - 关闭态：细笔画待机符号（`ic_power_standby`，直径随格子自适应），冷灰蓝；
 * - 开启态：同一枚符号变粗、亮霓虹青，外面浮着一圈缓慢呼吸的辉光
 *   （`widget_tiny_breath`，20 帧 × 120ms，由 `animated-image` WebP 在桌面进程 RenderThread 自驱播放，
 *   不耗应用侧常驻 CPU/Binder；颜色由 ColorFilter.tint 给出）；
 * - 开关切换：当 `active` 翻转（或翻转后 3 秒内组合被 Glance 冷重建）时叠一层一次性原生过渡
 *   （旧字形收束淡出），底层新状态图标从 t=0 就连续运行。720ms 播完停在全透明末帧，
 *   遮罩常驻组合内不做定时移除重组，避免 `setImageResource` 重载导致呼吸相位跳变或残影重播。
 *   b721de0 的点亮过冲 / 熄灭回弹关键帧没有烘焙进来：它们末帧不透明，塞不进「常驻到透明」的遮罩结构。
 */
@androidx.compose.runtime.Composable
private fun TinyToggle(
    state: RotationWidgetState,
    glyphSize: Dp,
    modifier: GlanceModifier = GlanceModifier.fillMaxSize(),
) {
    val ctx = LocalContext.current
    val shown = if (state.active) state.mode else state.lastActive
    // 开启 = 霓虹青（符号本身带呼吸辉光），关闭 = 冷灰蓝待机符号
    val fg = if (state.active) NeonAccent else NeonIdle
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
        if (state.active) {
            // 底层常驻呼吸电源图标（56dp 方块满铺：与待机字形同一 viewport，开关两态位置完全对齐），
            // 过渡期间被旧待机字形遮罩层覆盖并同步亮起，过渡结束后无人打扰地继续呼吸
            Image(
                provider = ImageProvider(R.drawable.widget_tiny_breath_anim),
                contentDescription = null,
                colorFilter = ColorFilter.tint(fg),
                modifier = GlanceModifier.size(glyphSize),
            )
            if (transitionFrom != null) {
                // 关闭 → 开启：旧待机字形淡出（无底色后不再有底色面纱层）
                Image(
                    provider = ImageProvider(R.drawable.widget_tiny_off_glyph_fade_anim),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(NeonIdle),
                    modifier = GlanceModifier.size(glyphSize),
                )
            }
        } else {
            Image(
                provider = ImageProvider(R.drawable.ic_power_standby),
                contentDescription = null,
                colorFilter = ColorFilter.tint(fg),
                modifier = GlanceModifier.size(glyphSize),
            )
            if (transitionFrom == true) {
                // 开启 → 关闭：旧开启电源图标淡出，露出下方静态待机字形
                Image(
                    provider = ImageProvider(R.drawable.widget_tiny_on_glyph_fade_anim),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(NeonAccent),
                    modifier = GlanceModifier.size(glyphSize),
                )
            }
        }
    }
}

/** 2×1 / 4×1：一排模式按钮 */
@androidx.compose.runtime.Composable
private fun ModeRow(
    state: RotationWidgetState,
    modes: List<RotationMode>,
    iconSize: Dp = WidgetMetrics.icon,
    modifier: GlanceModifier = GlanceModifier.fillMaxSize(),
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        modes.forEachIndexed { i, mode ->
            if (i > 0) Spacer(GlanceModifier.width(4.dp))
            ModeButton(
                mode = mode,
                // AUTO 即「关闭」：未锁定（含全局暂停）时它本身就是当前档位，必须同样高亮；
                // 若一律要求 state.active，关闭态下三个按钮会全都不高亮。
                selected = if (mode == RotationMode.AUTO) {
                    !state.active
                } else {
                    state.active && state.mode == mode
                },
                iconSize = iconSize,
                modifier = GlanceModifier.defaultWeight().fillMaxHeight(),
            )
        }
    }
}

/** 2×1 方向网格：两行两列四个固定方向（无电源开关，开关交给 1×1） */
@androidx.compose.runtime.Composable
private fun ModeGrid(
    state: RotationWidgetState,
    iconSize: Dp,
    modifier: GlanceModifier = GlanceModifier.fillMaxSize(),
) {
    Column(modifier) {
        // 网格：Glance 没有固定列数的简单网格，用 Column + Row 拼
        WidgetModes.grid.chunked(2).forEachIndexed { index, rowModes ->
            if (index > 0) Spacer(GlanceModifier.height(4.dp))
            Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                rowModes.forEachIndexed { i, mode ->
                    if (i > 0) Spacer(GlanceModifier.width(4.dp))
                    ModeButton(
                        mode = mode,
                        selected = state.active && state.mode == mode,
                        iconSize = iconSize,
                        showGlow = false,
                        modifier = GlanceModifier.defaultWeight().fillMaxHeight(),
                    )
                }
            }
        }
    }
}

/**
 * 通用模式按钮：图标居中，选中态在图标背后叠一圈柔光（亮青 vs 冷灰蓝区分选中 / 未选中）。
 *
 * 不再画格子底部的霓虹下划线：图标因此能吃掉整格高度（见 [WidgetContent] 的 iconSize 计算），
 * 光晕只留 [WidgetMetrics.glowPad] 一圈，其它位置都是图标本身。
 */
@androidx.compose.runtime.Composable
private fun ModeButton(
    mode: RotationMode,
    selected: Boolean,
    modifier: GlanceModifier,
    iconSize: Dp = WidgetMetrics.icon,
    showGlow: Boolean = true,
) {
    val ctx = LocalContext.current
    // 选中 = 亮青，未选中 = 冷灰蓝：两态只差明暗与冷暖，与底板的霓虹描边同一套色
    val fg = if (selected) NeonAccent else NeonIdle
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
            // 柔光直径 = 图标 + 2 × glowPad：多出来的这一圈就是看得见的光晕
            Image(
                provider = ImageProvider(R.drawable.widget_cyber_glow),
                contentDescription = null,
                modifier = GlanceModifier.size(iconSize + WidgetMetrics.glowPad * 2f),
            )
        }
        Image(
            provider = ImageProvider(widgetIconRes(mode)),
            contentDescription = null,
            colorFilter = ColorFilter.tint(fg),
            modifier = GlanceModifier.size(iconSize),
        )
    }
}

/** 缺少悬浮窗权限：整个小部件变为「点按授权」（仅警告图标，不显示文字） */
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
            colorFilter = ColorFilter.tint(NeonWarn),
            modifier = GlanceModifier.size(if (short) 24.dp else 28.dp),
        )
    }
}
