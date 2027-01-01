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

    /** 方向网格：2×1，一行四键四个固定方向（无电源开关；HyperOS 实测单行宿主约 148×76.5dp，四键横排刚好放下）。 */
    GRID_2X1,
}

/**
 * 小部件尺寸表：改外观只动这一组常量。
 *
 * 这里全是「呼吸」而不是图标边长——图标边长交给布局算（`fillMaxSize()` + `padding()`，
 * ImageView 拿 `ContentScale.Fit` 自己缩到可用空间），因为桌面给的宿主尺寸取不到：
 * Glance 的 `LocalSize` 在 HyperOS 上返回的是 provider 声明的 `minWidth`/`minHeight`（110×40dp 之类），
 * 与宿主实际大小无关，按它反推只会把图标算小。改成布局驱动后，宿主给多大就用多大。
 */
private object WidgetMetrics {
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

    /** 2×1 方向网格：一行四键四个固定方向（无电源开关，开关交给 1×1）。 */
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

        // 内容区：不自己算 dp，全部交给布局。外层 [WidgetMetrics.contentInset] 是图标到霓虹描边的呼吸，
        // 行列 / 按钮内部再用 fillMaxSize() + padding 让 ImageView 按 Fit 缩到「格子减呼吸」，
        // 宿主给多大就用多大（桌面宿主尺寸取不到，见 [WidgetMetrics] 的说明）。
        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .padding(if (isTiny) 0.dp else WidgetMetrics.contentInset),
            contentAlignment = Alignment.Center,
        ) {
            when {
                !hasPermission -> PermissionPrompt(
                    short = isTiny,
                    modifier = GlanceModifier.fillMaxSize(),
                )
                isTiny -> TinyToggle(
                    state,
                    // 点按区铺满整块底板，字形只是里面的一枚符号
                    modifier = GlanceModifier.fillMaxSize(),
                )
                variant == WidgetVariant.GRID_2X1 -> ModeGrid(
                    state,
                    modifier = GlanceModifier.fillMaxSize(),
                )
                else -> ModeRow(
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
 * 存活会话内的开关翻转追踪（普通字段，不触发 Snapshot 重组写回）。
 */
private class TinyTransitionTracker(var active: Boolean, var fromActive: Boolean? = null)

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
private fun TinyToggle(
    state: RotationWidgetState,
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
    // 字形框：铺满底板内边距，Image 的 Fit 会把它缩到 min(宽, 高)，宿主给多少就用多少
    val glyphModifier = GlanceModifier.fillMaxSize().padding(WidgetMetrics.glyphInset)

    Box(
        modifier = modifier
            .clickable(widgetClickAction(ctx, RotationService.widgetToggleIntent(ctx)))
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (state.active) {
            // 底层：常驻呼吸辉光（只有柔光，缩放不会露出锯齿），过渡期间被旧待机字形遮罩层覆盖
            Image(
                provider = ImageProvider(R.drawable.widget_tiny_breath_anim),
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
                    colorFilter = ColorFilter.tint(NeonIdle),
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
                    colorFilter = ColorFilter.tint(NeonAccent),
                    modifier = glyphModifier,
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
    modifier: GlanceModifier = GlanceModifier.fillMaxSize(),
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        modes.forEachIndexed { i, mode ->
            if (i > 0) Spacer(GlanceModifier.width(WidgetMetrics.gap))
            ModeButton(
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
private fun ModeGrid(
    state: RotationWidgetState,
    modifier: GlanceModifier = GlanceModifier.fillMaxSize(),
) {
    // 单行 Row 无缝四等分：每格 defaultWeight 均分内容区宽度、fillMaxHeight 占满内容区高度，
    // 图标用 fillMaxSize + padding(横 3.5dp / 纵 2dp) 由布局算尺寸；不画柔光，选中只靠亮青图标区分。
    // 不插 Spacer：图标两侧的 padding 已经给出视觉间距，用 Spacer 反而会留下点不到的竖缝
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        WidgetModes.grid.forEachIndexed { _, mode ->
            ModeButton(
                mode = mode,
                selected = state.active && state.mode == mode,
                showGlow = false,
                iconPaddingH = WidgetMetrics.gridIconPadH,
                // 网格不画柔光，图标纵向只留一半间距当呼吸，尽量撑满格子
                iconPaddingV = WidgetMetrics.gap / 2f,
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
private fun ModeButton(
    mode: RotationMode,
    selected: Boolean,
    modifier: GlanceModifier,
    showGlow: Boolean = true,
    iconPaddingH: Dp = WidgetMetrics.glowPad,
    iconPaddingV: Dp = WidgetMetrics.glowPad,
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
