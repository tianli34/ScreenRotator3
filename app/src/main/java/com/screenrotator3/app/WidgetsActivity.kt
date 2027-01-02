package com.screenrotator3.app

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.ActivityWidgetsBinding
import com.screenrotator3.app.widget.RotationWidgetUpdater
import com.screenrotator3.app.widget.WidgetAppearance
import com.screenrotator3.app.widget.WidgetAppearancePrefs
import com.screenrotator3.app.widget.WidgetCatalog
import com.screenrotator3.app.widget.WidgetCyberPalette
import com.screenrotator3.app.widget.DefaultWidgetHeight
import com.screenrotator3.app.widget.DefaultWideIconSize
import com.screenrotator3.app.widget.DefaultWideKeyBgInset
import com.screenrotator3.app.widget.NeonChassisHeight
import com.screenrotator3.app.widget.NeonBottomTicksRowHeight
import com.screenrotator3.app.widget.NeonContentPadTop
import com.screenrotator3.app.widget.NeonKeyHeight
import com.screenrotator3.app.widget.NeonRailSpacer
import com.screenrotator3.app.widget.NeonTinyGlyphFrame
import com.screenrotator3.app.widget.WidgetDefaultPalette
import com.screenrotator3.app.widget.WidgetVariant

/**
 * 「桌面小部件」管理页：用两张卡片展示固定尺寸样式。
 *
 * - 简洁开关：1×1
 * - 快捷模式与方向网格（同一张卡片内分段切换预览）：2×1 快捷模式 / 2×1 方向网格 / 4×1 快捷模式
 *
 * 小部件本身全部是固定尺寸（`resizeMode="none"`），不能在桌面拖动拉伸；
 * 每张卡片直接请求桌面把所选固定尺寸钉上去，桌面不支持时回退到手动添加引导弹窗。
 *
 * 页面顶部可在三套外观之间切换：跟随应用主题的「默认」主题、main 的「霓虹键帽」与
 * 36c34b88 的「HUD 面板」。切换后立即重绘预览、持久化到 [WidgetAppearancePrefs]，
 * 并通知桌面所有已有实例刷新；默认主题的深浅随应用主题走，预览直接读本页包装后的
 * uiMode（`DisplayContext` 已按外观偏好覆写夜间位），与桌面选色同源。
 */
class WidgetsActivity : Activity() {

    private lateinit var binding: ActivityWidgetsBinding
    private var mergedVariant = WidgetVariant.ROW_2X1
    private var appearance = WidgetAppearance.DEFAULT
    private var widgetHelpDialog: WidgetHelpDialog? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(DisplayContext.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false

        binding = ActivityWidgetsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyInsets()
        binding.btnBack.setOnClickListener { closePage() }

        appearance = WidgetAppearancePrefs.load(this)
        bindAppearanceSwitch()
        renderAppearanceSelection()

        renderStage(binding.stageTiny, WidgetVariant.TINY_1X1)
        bindMergedCard()

        binding.btnAddTiny.setOnClickListener { requestPin(WidgetVariant.TINY_1X1, it) }
    }

    override fun onDestroy() {
        widgetHelpDialog?.dismiss()
        widgetHelpDialog = null
        super.onDestroy()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateSystemBarAppearance()
    }

    override fun onPostResume() {
        super.onPostResume()
        if (window.decorView.isAttachedToWindow) updateSystemBarAppearance()
    }

    // ---------------------------------------------------------------- 外观切换

    private fun bindAppearanceSwitch() {
        binding.segAppearanceDefault.setOnClickListener {
            selectAppearance(WidgetAppearance.DEFAULT, it)
        }
        binding.segAppearanceNeon.setOnClickListener {
            selectAppearance(WidgetAppearance.NEON, it)
        }
        binding.segAppearanceHud.setOnClickListener {
            selectAppearance(WidgetAppearance.HUD, it)
        }
    }

    private fun selectAppearance(next: WidgetAppearance, view: View) {
        if (appearance == next) return
        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        appearance = next
        WidgetAppearancePrefs.save(this, next)
        renderAppearanceSelection()
        renderStage(binding.stageTiny, WidgetVariant.TINY_1X1)
        renderStage(binding.stageMerged, mergedVariant)
        // 立刻刷新桌面所有实例（存活中的 Glance 会话也通过外观偏好流自动重组）
        RotationWidgetUpdater.requestUpdate(this)
        Toast.makeText(this, R.string.widget_appearance_switched, Toast.LENGTH_SHORT).show()
    }

    private fun renderAppearanceSelection() {
        renderSegment(binding.segAppearanceDefault, appearance == WidgetAppearance.DEFAULT)
        renderSegment(binding.segAppearanceNeon, appearance == WidgetAppearance.NEON)
        renderSegment(binding.segAppearanceHud, appearance == WidgetAppearance.HUD)
    }

    // ---------------------------------------------------------------- 卡片绑定

    private fun bindMergedCard() {
        binding.segRow2x1.setOnClickListener { selectMergedVariant(WidgetVariant.ROW_2X1, it) }
        binding.segGrid2x1.setOnClickListener { selectMergedVariant(WidgetVariant.GRID_2X1, it) }
        binding.segRow4x1.setOnClickListener { selectMergedVariant(WidgetVariant.ROW_4X1, it) }
        binding.btnAddMerged.setOnClickListener { requestPin(mergedVariant, it) }
        renderMergedSelection()
    }

    private fun selectMergedVariant(variant: WidgetVariant, view: View) {
        if (mergedVariant != variant) {
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            mergedVariant = variant
            renderMergedSelection()
        }
    }

    private fun renderMergedSelection() {
        renderSegment(binding.segRow2x1, mergedVariant == WidgetVariant.ROW_2X1)
        renderSegment(binding.segGrid2x1, mergedVariant == WidgetVariant.GRID_2X1)
        renderSegment(binding.segRow4x1, mergedVariant == WidgetVariant.ROW_4X1)
        binding.badgeMergedSize.setText(
            if (mergedVariant == WidgetVariant.ROW_4X1) R.string.widget_size_4x1
            else R.string.widget_size_2x1
        )
        renderStage(binding.stageMerged, mergedVariant)
    }

    private fun renderSegment(view: TextView, active: Boolean) {
        view.isSelected = active
        view.background = if (active) {
            ContextCompat.getDrawable(this, R.drawable.bg_segment_active)
        } else {
            null
        }
        view.setTextColor(
            ContextCompat.getColor(
                this,
                if (active) R.color.on_accent else R.color.text_secondary
            )
        )
    }

    // ---------------------------------------------------------------- 添加小部件

    /**
     * 优先请求桌面钉选当前选中的固定尺寸小部件（系统弹确认框）；
     * 桌面不支持 `requestPinAppWidget` 或返回失败时弹出手动添加引导。
     */
    private fun requestPin(variant: WidgetVariant, source: View) {
        source.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        val entry = WidgetCatalog.entryFor(variant)
        val manager = AppWidgetManager.getInstance(this)
        if (manager.isRequestPinAppWidgetSupported) {
            val provider = ComponentName(this, entry.receiverClass)
            val requested = runCatching {
                manager.requestPinAppWidget(provider, null, null)
            }.getOrDefault(false)
            if (requested) {
                // 原生桌面会立刻弹系统确认框；HyperOS 等 ROM 可能不弹确认框、直接把实例加到桌面，
                // 发一条短提示保证无论哪种 ROM 用户都能得到明确反馈。
                Toast.makeText(this, R.string.widget_pin_requested, Toast.LENGTH_SHORT).show()
                return
            }
        }
        widgetHelpDialog?.dismiss()
        widgetHelpDialog = WidgetHelpDialog(this).also { it.show() }
    }

    // ---------------------------------------------------------------- 预览绘制

    private fun renderStage(stage: FrameLayout, variant: WidgetVariant) {
        stage.removeAllViews()
        val (wPx, hPx) = previewSizePx(variant)
        val view = buildWidgetPreview(variant)
        // 直接通过 FrameLayout.LayoutParams 指定宽高，不能提前塞 view.layoutParams（会被 addView 覆盖）
        stage.addView(view, FrameLayout.LayoutParams(wPx, hPx, Gravity.CENTER))
    }

    private fun previewSizePx(variant: WidgetVariant): Pair<Int, Int> {
        if (appearance == WidgetAppearance.HUD) {
            // HUD 面板固定 56dp 高、在桌面真实宿主尺寸舞台内居中（与默认主题同一舞台基准）
            val (wDp, hDp) = hudHostSizeDp(variant)
            return dp(wDp) to dp(hDp)
        }
        // 默认主题与霓虹键帽同用桌面真实宿主尺寸（56×77 / 149×77dp）：
        // 两者的可见底盘均固定 56dp 高在舞台内垂直居中，图标按固定 dp 绘制，
        // 只有按真实尺寸预览才能与桌面逐像素核对，
        // 不能放大画布掩盖窄格缩图问题（dea2cb01 报告 D1）。
        return when (variant) {
            WidgetVariant.TINY_1X1 -> dp(56) to dp(77)
            WidgetVariant.ROW_2X1 -> dp(149) to dp(77)
            WidgetVariant.ROW_4X1 -> dp(wideWidgetWidthDp()) to dp(77)
            WidgetVariant.GRID_2X1 -> dp(149) to dp(77)
        }
    }

    /** 按当前外观分发预览绘制。 */
    private fun buildWidgetPreview(variant: WidgetVariant): View = when (appearance) {
        WidgetAppearance.DEFAULT -> buildDefaultPreview(variant)
        WidgetAppearance.HUD -> buildHudPreview(variant)
        WidgetAppearance.NEON -> buildNeonPreview(variant)
    }

    // ---------------------------------------------------------------- 默认主题外观预览

    /**
     * 默认主题预览：与桌面 `DefaultWidgetContent` 同结构、同尺寸——surface 底盘（固定 [DefaultWidgetHeight] 高、
     * 在宿主舞台内垂直居中；1×1 为直径 56dp 的圆，取正方形宽高 + oval 底盘与选中键帽）、5dp 内边距与键间缝、仅选中键画主题色键帽（未选中只留图标）、图标固定边长（2×1 快捷 / 方向网格 22dp、4×1 放大到 30dp；1×1 随键帽放大到 46dp）；4×1 选中键帽左右各内缩 5dp 居中（约 50×46dp，槽位与热区不变），相邻两个均未选中的键之间画 1×18dp 短竖分隔线（紧挨选中键的间隙不画）。
     * 深浅取本页资源夜间位（已由 `DisplayContext` 按应用外观偏好解析），色板走 [WidgetDefaultPalette]，
     * 与桌面完全同源；预览状态沿用其它外观的惯例：开启态 + 竖屏选中。
     */
    private fun buildDefaultPreview(variant: WidgetVariant): View {
        val isDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val palette = WidgetDefaultPalette.forDark(isDark)
        val (stageW, _) = previewSizePx(variant)
        val isTiny = variant == WidgetVariant.TINY_1X1
        // 舞台铺满宿主尺寸；可见卡片固定 56dp 高、垂直居中（桌面宿主约 77dp 高，上下留白）；
        // 1×1 是直径 56dp 的圆，宽高都取 min(舞台宽, 56dp) 画成正圆（舞台宽 56dp → 56×56）
        val cardHeightPx = dp(DefaultWidgetHeight.value.toInt())
        val stage = FrameLayout(this)
        val card = FrameLayout(this).apply {
            setBackgroundResource(
                when {
                    isTiny && isDark -> R.drawable.widget_default_chassis_circle_dark
                    isTiny -> R.drawable.widget_default_chassis_circle_light
                    isDark -> R.drawable.widget_default_chassis_dark
                    else -> R.drawable.widget_default_chassis_light
                }
            )
        }
        stage.addView(
            card,
            FrameLayout.LayoutParams(
                if (isTiny) minOf(stageW, cardHeightPx) else ViewGroup.LayoutParams.MATCH_PARENT,
                cardHeightPx,
                Gravity.CENTER,
            ),
        )

        if (isTiny) {
            // 1×1 符号随键帽放大：卡片短边减两侧 5dp 内边距，与桌面 DefaultTinyToggle 同一公式（56dp 卡片 → 46dp）
            val tinyIconPx = (minOf(stageW, cardHeightPx) - dp(10)).coerceIn(dp(26), dp(46))
            val key = FrameLayout(this).apply {
                // 圆形键帽：与圆形底盘同径同心。桌面 Glance 的 background 不受同节点 padding 影响，
                // 开启态 accent 圆直接铺满 56dp 底盘（不留 5dp 边），预览同几何、不加 margin 才与桌面一致
                setBackgroundResource(
                    if (isDark) R.drawable.widget_default_key_on_circle_dark
                    else R.drawable.widget_default_key_on_circle_light
                )
                addView(
                    ImageView(this@WidgetsActivity).apply {
                        setImageResource(R.drawable.ic_power_standby_on)
                        imageTintList = ColorStateList.valueOf(palette.onAccent)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    FrameLayout.LayoutParams(tinyIconPx, tinyIconPx, Gravity.CENTER),
                )
            }
            card.addView(
                key,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            return stage
        }

        val modes = when (variant) {
            WidgetVariant.ROW_2X1 ->
                listOf(RotationMode.AUTO, RotationMode.PORTRAIT, RotationMode.LANDSCAPE)
            WidgetVariant.GRID_2X1 -> listOf(
                RotationMode.PORTRAIT,
                RotationMode.LANDSCAPE,
                RotationMode.REVERSE_PORTRAIT,
                RotationMode.REVERSE_LANDSCAPE,
            )
            else -> listOf(
                RotationMode.AUTO,
                RotationMode.PORTRAIT,
                RotationMode.LANDSCAPE,
                RotationMode.REVERSE_PORTRAIT,
                RotationMode.REVERSE_LANDSCAPE,
            )
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(5), dp(5), dp(5), dp(5))
            addView(
                defaultHorizontalModes(
                    modes,
                    palette,
                    isDark,
                    iconDp = if (variant == WidgetVariant.ROW_4X1) DefaultWideIconSize.value.toInt() else 22,
                    unselectedDivider = variant == WidgetVariant.ROW_4X1,
                    selectedBgInsetDp = if (variant == WidgetVariant.ROW_4X1) DefaultWideKeyBgInset.value.toInt() else 0,
                ),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
            )
        }
        card.addView(
            content,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        return stage
    }

    private fun defaultHorizontalModes(
        modes: List<RotationMode>,
        palette: WidgetDefaultPalette,
        isDark: Boolean,
        iconDp: Int,
        unselectedDivider: Boolean = false,
        selectedBgInsetDp: Int = 0,
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        modes.forEachIndexed { index, mode ->
            val selected = mode == RotationMode.PORTRAIT
            if (index > 0) {
                val prevSelected = modes[index - 1] == RotationMode.PORTRAIT
                row.addView(
                    if (unselectedDivider && !selected && !prevSelected) {
                        dividerGap(palette)
                    } else {
                        View(this)
                    },
                    LinearLayout.LayoutParams(dp(5), ViewGroup.LayoutParams.MATCH_PARENT),
                )
            }
            row.addView(
                defaultModeButton(mode, selected, palette, isDark, iconDp, selectedBgInsetDp),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f),
            )
        }
        return row
    }

    /** 预览的 5dp 键间缝：4×1 相邻两个均未选中的键之间居中画 1×18dp 短竖分隔线，其余保持空白。 */
    private fun dividerGap(palette: WidgetDefaultPalette): View {
        val gap = FrameLayout(this)
        val line = View(this).apply { setBackgroundColor(palette.divider) }
        gap.addView(line, FrameLayout.LayoutParams(dp(1), dp(18), Gravity.CENTER))
        return gap
    }

    /**
     * 默认主题单个键位（预览）：选中为主题色填充 + 白图标（4×1 底色左右各内缩 [selectedBgInsetDp] 居中），
     * 未选中不画边框与背景、只留灰图标，图标固定边长（4×1 30dp、其余 22dp）。
     */
    private fun defaultModeButton(
        mode: RotationMode,
        selected: Boolean,
        palette: WidgetDefaultPalette,
        isDark: Boolean,
        iconDp: Int,
        selectedBgInsetDp: Int = 0,
    ): FrameLayout {
        @DrawableRes val iconRes =
            if (mode == RotationMode.AUTO) R.drawable.ic_power_standby_mode else mode.tileIconRes

        return FrameLayout(this).apply {
            if (selected) {
                val keyBg =
                    if (isDark) R.drawable.widget_default_key_on_dark
                    else R.drawable.widget_default_key_on_light
                if (selectedBgInsetDp > 0) {
                    addView(
                        View(this@WidgetsActivity).apply { setBackgroundResource(keyBg) },
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ).apply { setMargins(dp(selectedBgInsetDp), 0, dp(selectedBgInsetDp), 0) },
                    )
                } else {
                    setBackgroundResource(keyBg)
                }
            }
            addView(
                ImageView(this@WidgetsActivity).apply {
                    setImageResource(iconRes)
                    imageTintList = ColorStateList.valueOf(
                        if (selected) palette.onAccent else palette.iconOff
                    )
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(dp(iconDp), dp(iconDp), Gravity.CENTER),
            )
        }
    }

    /**
     * 霓虹键帽预览（固定霓虹色板）：与桌面 `NeonWidgetContent` 同一几何——外层透明舞台为桌面真实宿主尺寸，
     * 可见赛博底盘固定 [NeonChassisHeight]（56dp，与桌面应用图标等高）在其中垂直居中；1×1 底盘取正方形（宽 min(舞台宽, 56dp)），
     * 多键内容区纵向：上内边距 [NeonContentPadTop]（2dp）+ 4dp 导轨 + [NeonRailSpacer]（3dp）间距 +
     * [NeonKeyHeight]（42dp）键帽行 + [NeonBottomTicksRowHeight]（5dp）右下角弱信号刻度行，
     * 4×1 选中框同步收为 42×42dp，1×1 中央图标框收为 [NeonTinyGlyphFrame]（40dp）。
     */
    private fun buildNeonPreview(variant: WidgetVariant): View {
        val isTiny = variant == WidgetVariant.TINY_1X1
        val (stageW, _) = previewSizePx(variant)
        val chassisH = dp(NeonChassisHeight.value.toInt())
        val stage = FrameLayout(this)
        val chassis = FrameLayout(this).apply {
            setBackgroundResource(
                if (isTiny) R.drawable.widget_cyber_chassis_tiny_on else R.drawable.widget_cyber_chassis
            )
        }
        stage.addView(
            chassis,
            FrameLayout.LayoutParams(
                if (isTiny) minOf(stageW, chassisH) else ViewGroup.LayoutParams.MATCH_PARENT,
                chassisH,
                Gravity.CENTER,
            ),
        )

        if (isTiny) {
            chassis.addView(
                ImageView(this).apply {
                    setImageResource(R.drawable.widget_tiny_on_static)
                    imageTintList = ColorStateList.valueOf(WidgetCyberPalette.CYAN)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(
                    dp(NeonTinyGlyphFrame.value.toInt()),
                    dp(NeonTinyGlyphFrame.value.toInt()),
                    Gravity.CENTER,
                ),
            )
            val topRail = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            addBar(topRail, 12, 2, WidgetCyberPalette.CYAN)
            addBar(topRail, 3, 2, 0, transparentSpacer = true)
            addBar(topRail, 5, 2, WidgetCyberPalette.MAGENTA)
            chassis.addView(
                topRail,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.CENTER_HORIZONTAL,
                ).apply { topMargin = dp(5) },
            )
            chassis.addView(
                solidBar(WidgetCyberPalette.CYAN),
                FrameLayout.LayoutParams(
                    dp(20),
                    dp(3),
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
                ).apply { bottomMargin = dp(5) },
            )
            return stage
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padH = dp(7)
            setPadding(padH, dp(NeonContentPadTop.value.toInt()), padH, 0)
        }

        when (variant) {
            WidgetVariant.ROW_2X1 -> {
                val modes = listOf(RotationMode.AUTO, RotationMode.PORTRAIT, RotationMode.LANDSCAPE)
                addNeonRailAndSpacer(content, modes, selectedIndex = modes.indexOf(RotationMode.PORTRAIT))
                content.addView(
                    horizontalModes(modes),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
                )
                content.addView(neonBottomTicks(), LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(NeonBottomTicksRowHeight.value.toInt() - 1),
                ))
                content.addView(View(this), LinearLayout.LayoutParams(1, dp(1)))
            }
            WidgetVariant.ROW_4X1 -> {
                val modes = listOf(
                    RotationMode.AUTO,
                    RotationMode.PORTRAIT,
                    RotationMode.LANDSCAPE,
                    RotationMode.REVERSE_PORTRAIT,
                    RotationMode.REVERSE_LANDSCAPE,
                )
                addNeonRailAndSpacer(content, modes, selectedIndex = modes.indexOf(RotationMode.PORTRAIT))
                content.addView(
                    horizontalModes(
                        modes,
                        selectedFrameSizeDp = NeonKeyHeight.value.toInt(),
                        unselectedDivider = true,
                    ),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
                )
                content.addView(neonBottomTicks(), LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(NeonBottomTicksRowHeight.value.toInt() - 1),
                ))
                content.addView(View(this), LinearLayout.LayoutParams(1, dp(1)))
            }
            WidgetVariant.GRID_2X1 -> {
                // 与桌面 NeonModeGrid 一致：顶导轨 + 间距 + 一行四键 + 右下角刻度；格间无 Spacer，内层键帽左右各 2.5dp 内缩（视觉缝 5dp）
                val modes = listOf(
                    RotationMode.PORTRAIT,
                    RotationMode.LANDSCAPE,
                    RotationMode.REVERSE_PORTRAIT,
                    RotationMode.REVERSE_LANDSCAPE,
                )
                addNeonRailAndSpacer(content, modes, selectedIndex = modes.indexOf(RotationMode.PORTRAIT))
                val insetPx = (2.5f * resources.displayMetrics.density + 0.5f).toInt()
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                modes.forEach { mode ->
                    row.addView(
                        FrameLayout(this).apply {
                            setPadding(insetPx, 0, insetPx, 0)
                            addView(
                                modeButton(mode, mode == RotationMode.PORTRAIT),
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                ),
                            )
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f),
                    )
                }
                content.addView(
                    row,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
                )
                content.addView(neonBottomTicks(), LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(NeonBottomTicksRowHeight.value.toInt() - 1),
                ))
                content.addView(View(this), LinearLayout.LayoutParams(1, dp(1)))
            }
            WidgetVariant.TINY_1X1 -> Unit
        }
        chassis.addView(
            content,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        return stage
    }

    private fun addNeonRailAndSpacer(
        content: LinearLayout,
        modes: List<RotationMode>,
        selectedIndex: Int,
    ) {
        content.addView(
            hudRail(modes, selectedIndex),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)),
        )
        content.addView(View(this), LinearLayout.LayoutParams(1, dp(NeonRailSpacer.value.toInt())))
    }

    /**
     * 顶导轨：只画「16dp 青线 + 3dp 缝 + 4dp 品红点」指示点线，亮色并水平居中于选中键槽位正上方；
     * 槽位划分与下方键帽行同构（快捷行等宽槽位 + 5dp 键间缝，方向网格等宽无缝槽位）。
     */
    private fun hudRail(modes: List<RotationMode>, selectedIndex: Int): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val isGrid = modes.size == 4
        modes.forEachIndexed { index, _ ->
            if (!isGrid && index > 0) {
                row.addView(View(this), LinearLayout.LayoutParams(dp(5), 1))
            }
            val slot = FrameLayout(this)
            if (index == selectedIndex) {
                slot.addView(
                    indicatorMotif(bright = true),
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.CENTER,
                    ),
                )
            }
            row.addView(slot, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
        return row
    }

    private fun indicatorMotif(bright: Boolean): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val cyan = if (bright) WidgetCyberPalette.CYAN else WidgetCyberPalette.LED_OFF
        val magenta = if (bright) WidgetCyberPalette.MAGENTA else WidgetCyberPalette.LED_OFF
        addBar(row, 16, 2, cyan)
        addBar(row, 3, 2, 0, transparentSpacer = true)
        addBar(row, 4, 2, magenta)
        return row
    }

    /** 底盘右下角弱信号刻度（原顶导轨右端装饰移到右下角）：两个 3dp 点 + 14dp 线，右端距底盘右缘 10dp。 */
    private fun neonBottomTicks(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        addBar(row, 3, 2, WidgetCyberPalette.RAIL_DIM)
        addBar(row, 2, 2, 0, transparentSpacer = true)
        addBar(row, 3, 2, WidgetCyberPalette.RAIL_DIM)
        addBar(row, 3, 2, 0, transparentSpacer = true)
        addBar(row, 14, 2, WidgetCyberPalette.RAIL_DIM)
        addBar(row, 3, 2, 0, transparentSpacer = true)
        return row
    }

    private fun addBar(
        row: LinearLayout,
        wDp: Int,
        hDp: Int,
        color: Int,
        transparentSpacer: Boolean = false,
    ) {
        row.addView(
            solidBar(color, transparentSpacer),
            LinearLayout.LayoutParams(dp(wDp), dp(hDp)),
        )
    }

    private fun solidBar(color: Int, transparentSpacer: Boolean = false): View {
        return View(this).apply {
            if (!transparentSpacer) setBackgroundColor(color)
        }
    }

    // ---------------------------------------------------------------- HUD 外观预览（36c34b88 分支）

    /** HUD 版尺寸常量：与 `RotationWidget.HudWidgetMetrics` 保持一致（dp）。 */
    private val hudPanelInset = 5
    private val hudContentInset = 4
    private val hudGlowPad = 3
    private val hudGap = 4

    /** 方向网格图标横向呼吸（与 `HudWidgetMetrics.gridIconPadH` 一致）：四格无缝均分，每侧 3.5dp。 */
    private val hudGridIconPadH = 3.5f
    private val hudGlyphInset = 2

    /** 4×1 快捷行图标与柔光内缩（与桌面 `HudWidgetMetrics.wideIconPad` / `wideGlowPad` 一致）：56dp 面板下仍保持 41.2dp 图标框与 45.8dp 柔光。 */
    private val hudWideIconPad = 3.4f
    private val hudWideGlowPad = 1.1f

    /**
     * HUD 版预览：切角霓虹九宫格底板（widget_cyber_panel）+ 选中态径向柔光（widget_cyber_glow）。
     * 外层透明舞台取桌面真实宿主尺寸，可见面板固定 [DefaultWidgetHeight]（56dp）高垂直居中——
     * 1×1 为直径/边长 56dp 的正方形面板（宽取 min(宿主宽, 56dp)），多键面板左右各留 5dp 外边距、高 56dp，与桌面应用图标等高。
     */
    private fun buildHudPreview(variant: WidgetVariant): View {
        val (hostW, _) = hudHostSizeDp(variant)
        val isTiny = variant == WidgetVariant.TINY_1X1
        val panelH = DefaultWidgetHeight.value.toInt()
        val panelW = if (isTiny) minOf(hostW, panelH) else hostW - hudPanelInset * 2
        val availH = panelH - hudContentInset * 2
        val availW = panelW - hudContentInset * 2
        val stage = FrameLayout(this)
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(this@WidgetsActivity, R.drawable.widget_cyber_panel)
            val pad = dp(if (isTiny) hudGlyphInset else hudContentInset)
            setPadding(pad, pad, pad, pad)
        }
        stage.addView(
            outer,
            FrameLayout.LayoutParams(dp(panelW), dp(panelH), Gravity.CENTER),
        )

        when (variant) {
            WidgetVariant.TINY_1X1 -> {
                val glyphDp = panelW - hudGlyphInset * 2
                val neon = ContextCompat.getColor(this, R.color.widget_neon)
                // 底层呼吸辉光静态帧 + 上层矢量粗笔画符号，与桌面同构
                val powerButton = FrameLayout(this).apply {
                    listOf(R.drawable.widget_tiny_glow_static, R.drawable.ic_power_standby_on)
                        .forEach { res ->
                            addView(
                                ImageView(this@WidgetsActivity).apply {
                                    setImageResource(res)
                                    imageTintList = ColorStateList.valueOf(neon)
                                    importantForAccessibility =
                                        View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                },
                                FrameLayout.LayoutParams(dp(glyphDp), dp(glyphDp), Gravity.CENTER),
                            )
                        }
                }
                outer.addView(
                    powerButton,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                )
            }

            WidgetVariant.ROW_2X1 -> {
                outer.addView(
                    hudHorizontalModes(
                        listOf(RotationMode.AUTO, RotationMode.PORTRAIT, RotationMode.LANDSCAPE),
                        iconDp = hudRowIconDp(availH, availW, 3),
                    ),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                )
            }

            WidgetVariant.ROW_4X1 -> {
                outer.addView(
                    hudHorizontalModes(
                        listOf(
                            RotationMode.AUTO,
                            RotationMode.PORTRAIT,
                            RotationMode.LANDSCAPE,
                            RotationMode.REVERSE_PORTRAIT,
                            RotationMode.REVERSE_LANDSCAPE,
                        ),
                        iconDp = kotlin.math.round(availH - hudWideIconPad * 2).toInt(),
                        glowDp = kotlin.math.round(availH - hudWideGlowPad * 2).toInt(),
                    ),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                )
            }

            WidgetVariant.GRID_2X1 -> {
                // 无电源开关：一行四键无缝均分（间距为 0，不留不可触控的竖缝）；不画柔光，选中只靠亮青图标
                // 图标与桌面同一套算法：格宽 = availW / 4，横向呼吸 3.5dp、纵向 2dp
                outer.addView(
                    hudHorizontalModes(
                        listOf(
                            RotationMode.PORTRAIT,
                            RotationMode.LANDSCAPE,
                            RotationMode.REVERSE_PORTRAIT,
                            RotationMode.REVERSE_LANDSCAPE,
                        ),
                        iconDp = hudGridIconDp(availH, availW, 4),
                        showGlow = false,
                        gapDp = 0,
                    ),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                )
            }
        }
        return stage
    }

    /** HUD 预览舞台的桌面真实宿主尺寸（dp）：56×77 / 149×77dp，面板在其中固定 56dp 高居中。 */
    private fun hudHostSizeDp(variant: WidgetVariant): Pair<Int, Int> = when (variant) {
        WidgetVariant.TINY_1X1 -> 56 to 77
        WidgetVariant.ROW_2X1 -> 149 to 77
        WidgetVariant.ROW_4X1 -> wideWidgetWidthDp() to 77
        WidgetVariant.GRID_2X1 -> 149 to 77
    }

    private fun hudHorizontalModes(
        modes: List<RotationMode>,
        iconDp: Int,
        showGlow: Boolean = true,
        gapDp: Int = hudGap,
        glowDp: Int? = null,
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val resolvedGlowDp = glowDp ?: (iconDp + hudGlowPad * 2)
        modes.forEachIndexed { index, mode ->
            if (index > 0 && gapDp > 0) {
                row.addView(View(this), LinearLayout.LayoutParams(dp(gapDp), 1))
            }
            row.addView(
                hudModeButton(mode, mode == RotationMode.PORTRAIT, iconDp, resolvedGlowDp, showGlow),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            )
        }
        return row
    }

    /** HUD 单个模式格子：选中＝亮青图标 + 径向柔光，未选中＝冷灰蓝图标；无下划线、无文字。 */
    private fun hudModeButton(
        mode: RotationMode,
        selected: Boolean,
        iconDp: Int,
        glowDp: Int,
        showGlow: Boolean,
    ): LinearLayout {
        @DrawableRes val iconRes =
            if (mode == RotationMode.AUTO) R.drawable.ic_power_standby_mode else mode.tileIconRes
        val fgColor = ContextCompat.getColor(
            this,
            if (selected) R.color.widget_neon else R.color.widget_neon_dim
        )

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(1), 0, dp(1), 0)

            val iconBox = FrameLayout(this@WidgetsActivity)
            if (selected && showGlow) {
                iconBox.addView(
                    ImageView(this@WidgetsActivity).apply {
                        setImageResource(R.drawable.widget_cyber_glow)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    FrameLayout.LayoutParams(dp(glowDp), dp(glowDp), Gravity.CENTER),
                )
            }
            iconBox.addView(
                ImageView(this@WidgetsActivity).apply {
                    setImageResource(iconRes)
                    imageTintList = ColorStateList.valueOf(fgColor)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(dp(iconDp), dp(iconDp), Gravity.CENTER),
            )
            addView(
                iconBox,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                )
            )
        }
    }

    /** 一排模式按钮的图标边长（HUD 版）：min(可用高, 单格宽) - 2 × glowPad。 */
    private fun hudRowIconDp(availH: Int, availW: Int, count: Int): Int =
        minOf(availH, (availW - hudGap * (count - 1)) / count) - hudGlowPad * 2

    /**
     * 方向网格图标边长（HUD 版）：与桌面 `HudModeGrid` 一致（无柔光、四格无缝、无 Spacer）。
     * 格宽 = availW / count，横向呼吸每侧 [hudGridIconPadH]（3.5dp），纵向每侧 hudGap / 2（2dp）。
     */
    private fun hudGridIconDp(availH: Int, availW: Int, count: Int): Int {
        val sideByWidth = availW.toFloat() / count - hudGridIconPadH * 2
        val sideByHeight = availH - (hudGap / 2f) * 2
        return kotlin.math.round(minOf(sideByWidth, sideByHeight)).toInt()
    }

    /** 4 格宽的小部件贴近真机占宽，同时在窄屏手机上也能完整放进预览舞台。 */
    private fun wideWidgetWidthDp(): Int {
        val screenWidthDp = resources.configuration.screenWidthDp.takeIf { it > 0 }
            ?: (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
        return (screenWidthDp - 84).coerceIn(230, 300)
    }

    private fun horizontalModes(
        modes: List<RotationMode>,
        selectedFrameSizeDp: Int? = null,
        unselectedDivider: Boolean = false,
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        modes.forEachIndexed { index, mode ->
            if (index > 0) {
                val divider = if (unselectedDivider) {
                    val prevSelected = modes[index - 1] == RotationMode.PORTRAIT
                    val curSelected = mode == RotationMode.PORTRAIT
                    !prevSelected && !curSelected
                } else false
                if (divider) {
                    row.addView(
                        FrameLayout(this).apply {
                            addView(
                                View(this@WidgetsActivity).apply {
                                    setBackgroundColor(WidgetCyberPalette.RAIL_DIM)
                                },
                                FrameLayout.LayoutParams(dp(1), dp(18), Gravity.CENTER),
                            )
                        },
                        LinearLayout.LayoutParams(dp(5), ViewGroup.LayoutParams.MATCH_PARENT),
                    )
                } else {
                    row.addView(View(this), LinearLayout.LayoutParams(dp(5), 1))
                }
            }
            if (selectedFrameSizeDp != null) {
                // 与桌面 4×1 一致：外层槽位等宽居中，可见选中框收进固定尺寸内框
                row.addView(
                    FrameLayout(this).apply {
                        addView(
                            modeButton(mode, mode == RotationMode.PORTRAIT),
                            FrameLayout.LayoutParams(dp(selectedFrameSizeDp), dp(selectedFrameSizeDp), Gravity.CENTER),
                        )
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f),
                )
            } else {
                row.addView(
                    modeButton(mode, mode == RotationMode.PORTRAIT),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f),
                )
            }
        }
        return row
    }

    private fun modeButton(mode: RotationMode, selected: Boolean): FrameLayout {
        @DrawableRes val iconRes =
            if (mode == RotationMode.AUTO) R.drawable.ic_power_standby_mode else mode.tileIconRes

        return FrameLayout(this).apply {
            if (selected) {
                setBackgroundResource(R.drawable.widget_cyber_key_on)
            }
            // 选中框内不再画底灯与角标等点线装饰，只留图标
            addView(
                ImageView(this@WidgetsActivity).apply {
                    setImageResource(iconRes)
                    imageTintList = ColorStateList.valueOf(
                        if (selected) WidgetCyberPalette.ICON_ON else WidgetCyberPalette.ICON_OFF
                    )
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(dp(23), dp(23), Gravity.CENTER),
            )
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    // ---------------------------------------------------------------- 页面通用

    private fun closePage() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        closePage()
    }

    private fun applyInsets() {
        binding.root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun updateSystemBarAppearance() {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !night
        controller.isAppearanceLightNavigationBars = !night
    }
}
