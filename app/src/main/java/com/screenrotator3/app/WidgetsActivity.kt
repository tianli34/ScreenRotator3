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
import com.screenrotator3.app.widget.WidgetCatalog
import com.screenrotator3.app.widget.WidgetVariant

/** 与 `RotationWidget.WidgetMetrics` 保持一致的预览版尺寸（dp）。 */
private const val PANEL_INSET = 5
private const val CONTENT_INSET = 4
private const val GLOW_PAD = 3
private const val GAP = 4
/** 方向网格图标横向呼吸（与 `WidgetMetrics.gridIconPadH` 一致）：四格无缝均分，每侧 3.5dp。 */
private const val GRID_ICON_PAD_H = 3.5f
private const val TINY_PANEL_INSET = 2
private const val GLYPH_INSET = 2

/**
 * 「桌面小部件」管理页：用两张卡片展示固定尺寸样式。
 *
 * - 简洁开关：1×1
 * - 快捷模式与方向网格（同一张卡片内分段切换预览）：2×1 快捷模式 / 2×1 方向网格 / 4×1 快捷模式
 *
 * 小部件本身全部是固定尺寸（`resizeMode="none"`），不能在桌面拖动拉伸；
 * 每张卡片直接请求桌面把所选固定尺寸钉上去，桌面不支持时回退到手动添加引导弹窗。
 */
class WidgetsActivity : Activity() {

    private lateinit var binding: ActivityWidgetsBinding
    private var mergedVariant = WidgetVariant.ROW_2X1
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

    /**
     * 预览舞台尺寸（dp）：取真机（23049RAD8C / HyperOS，440dpi）实测宿主尺寸，
     * 这样预览里的图标和桌面实物是同一套算法算出来的同一个大小。
     * 4×1 的宿主实测约 333dp 宽，舞台放不下，按 [wideWidgetWidthDp] 收到 ~300dp。
     */
    private fun previewSizeDp(variant: WidgetVariant): Pair<Int, Int> = when (variant) {
        WidgetVariant.TINY_1X1 -> 55 to 75
        WidgetVariant.ROW_2X1 -> 148 to 75
        WidgetVariant.ROW_4X1 -> wideWidgetWidthDp() to 75
        WidgetVariant.GRID_2X1 -> 148 to 75
    }

    private fun previewSizePx(variant: WidgetVariant): Pair<Int, Int> =
        previewSizeDp(variant).let { (w, h) -> dp(w) to dp(h) }

    /** 按比例画出与真实 Glance 布局一致的小部件示意图（霓虹底板 + 选中态柔光）。 */
    private fun buildWidgetPreview(variant: WidgetVariant): View {
        val (stageW, stageH) = previewSizeDp(variant)
        // 与 RotationWidget 的图标算法同一套：icon = min(可用高度, 单格宽度) - 2 × glowPad
        val availH = stageH - PANEL_INSET * 2 - CONTENT_INSET * 2
        val availW = stageW - PANEL_INSET * 2 - CONTENT_INSET * 2
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // 与桌面实物一致：切角霓虹底板铺满整块，图标区再留一圈呼吸（= panelInset）
            background = ContextCompat.getDrawable(this@WidgetsActivity, R.drawable.widget_cyber_panel)
            setPadding(dp(PANEL_INSET), dp(PANEL_INSET), dp(PANEL_INSET), dp(PANEL_INSET))
        }

        when (variant) {
            WidgetVariant.TINY_1X1 -> {
                // 与桌面开启态一致：底板留 2dp，符号按「底板短边 - 2 × glyphInset」自适应（静态帧）
                outer.setPadding(
                    dp(TINY_PANEL_INSET), dp(TINY_PANEL_INSET),
                    dp(TINY_PANEL_INSET), dp(TINY_PANEL_INSET),
                )
                val glyphDp = minOf(stageW, stageH) - TINY_PANEL_INSET * 2 - GLYPH_INSET * 2
                val neon = ContextCompat.getColor(this, R.color.widget_neon)
                // 与桌面同构：底层呼吸辉光（静态帧）+ 上层矢量粗笔画符号，符号由系统绘制 → 边缘干净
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
                    horizontalModes(
                        listOf(RotationMode.AUTO, RotationMode.PORTRAIT, RotationMode.LANDSCAPE),
                        iconDp = rowIconDp(availH, availW, 3),
                    ),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                )
            }

            WidgetVariant.ROW_4X1 -> {
                outer.addView(
                    horizontalModes(
                        listOf(
                            RotationMode.AUTO,
                            RotationMode.PORTRAIT,
                            RotationMode.LANDSCAPE,
                            RotationMode.REVERSE_PORTRAIT,
                            RotationMode.REVERSE_LANDSCAPE,
                        ),
                        iconDp = rowIconDp(availH, availW, 5),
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
                // → 图标 = min(格宽 − 7dp, availH − 4dp)
                outer.addView(
                    horizontalModes(
                        listOf(
                            RotationMode.PORTRAIT,
                            RotationMode.LANDSCAPE,
                            RotationMode.REVERSE_PORTRAIT,
                            RotationMode.REVERSE_LANDSCAPE,
                        ),
                        iconDp = gridIconDp(availH, availW, 4),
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
        return outer
    }

    /** 4 格宽的小部件贴近真机占宽，同时在窄屏手机上也能完整放进预览舞台。 */
    private fun wideWidgetWidthDp(): Int {
        val screenWidthDp = resources.configuration.screenWidthDp.takeIf { it > 0 }
            ?: (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
        return (screenWidthDp - 84).coerceIn(230, 300)
    }

    private fun horizontalModes(
        modes: List<RotationMode>,
        iconDp: Int,
        showGlow: Boolean = true,
        gapDp: Int = GAP,
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        modes.forEachIndexed { index, mode ->
            if (index > 0 && gapDp > 0) {
                row.addView(View(this), LinearLayout.LayoutParams(dp(gapDp), 1))
            }
            row.addView(
                modeButton(mode, mode == RotationMode.PORTRAIT, iconDp, showGlow = showGlow),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            )
        }
        return row
    }

    /**
     * 单个模式格子，与 `RotationWidget.ModeButton` 同构。
     *
     * 去了底部霓虹下划线：图标独占整格高度（选中态只在背后叠一圈柔光，直径 = 图标 + 每边 3dp）。
     */
    private fun modeButton(
        mode: RotationMode,
        selected: Boolean,
        iconDp: Int,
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
                // 柔光直径 = 图标 + 2 × glowPad（3dp）
                val glow = iconDp + GLOW_PAD * 2
                iconBox.addView(
                    ImageView(this@WidgetsActivity).apply {
                        setImageResource(R.drawable.widget_cyber_glow)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    FrameLayout.LayoutParams(dp(glow), dp(glow), Gravity.CENTER),
                )
            }
            // 只用图标表示状态（不显示文字标签）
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

    /** 一排模式按钮的图标边长：与 `RotationWidget.WidgetContent` 的取小逻辑一致。 */
    private fun rowIconDp(availH: Int, availW: Int, count: Int): Int =
        minOf(availH, (availW - GAP * (count - 1)) / count) - GLOW_PAD * 2

    /**
     * 方向网格的图标边长：与 `RotationWidget.ModeGrid` 一致（无柔光、四格无缝，无 Spacer）。
     * 格宽 = availW / count，横向呼吸每侧 [GRID_ICON_PAD_H]（3.5dp），纵向每侧 GAP/2（2dp），
     * 图标 = min(格宽 − 7dp, availH − 4dp)。
     */
    private fun gridIconDp(availH: Int, availW: Int, count: Int): Int {
        val sideByWidth = availW.toFloat() / count - GRID_ICON_PAD_H * 2
        val sideByHeight = availH - (GAP / 2f) * 2
        return kotlin.math.round(minOf(sideByWidth, sideByHeight)).toInt()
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
