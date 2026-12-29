package com.screenrotator3.app

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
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
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.ActivityWidgetsBinding
import com.screenrotator3.app.widget.WidgetCatalog
import com.screenrotator3.app.widget.WidgetVariant

/**
 * 「桌面小部件」管理页：用三张卡片展示三种固定尺寸样式。
 *
 * - 简洁开关：1×1
 * - 快捷模式：2×1 / 4×1（卡片内分段切换预览）
 * - 完整面板：2×2 / 4×2（卡片内分段切换预览）
 *
 * 小部件本身全部是固定尺寸（`resizeMode="none"`），不能在桌面拖动拉伸；
 * 每张卡片直接请求桌面把所选固定尺寸钉上去，桌面不支持时回退到手动添加引导弹窗。
 */
class WidgetsActivity : Activity() {

    private lateinit var binding: ActivityWidgetsBinding
    private var rowVariant = WidgetVariant.ROW_2X1
    private var gridVariant = WidgetVariant.GRID_2X2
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
        bindRowCard()
        bindGridCard()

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

    private fun bindRowCard() {
        binding.segRow2x1.setOnClickListener { selectRowVariant(WidgetVariant.ROW_2X1, it) }
        binding.segRow4x1.setOnClickListener { selectRowVariant(WidgetVariant.ROW_4X1, it) }
        binding.btnAddRow.setOnClickListener { requestPin(rowVariant, it) }
        renderRowSelection()
    }

    private fun selectRowVariant(variant: WidgetVariant, view: View) {
        if (rowVariant != variant) {
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            rowVariant = variant
            renderRowSelection()
        }
    }

    private fun renderRowSelection() {
        renderSegment(binding.segRow2x1, rowVariant == WidgetVariant.ROW_2X1)
        renderSegment(binding.segRow4x1, rowVariant == WidgetVariant.ROW_4X1)
        binding.badgeRowSize.setText(
            if (rowVariant == WidgetVariant.ROW_2X1) R.string.widget_size_2x1
            else R.string.widget_size_4x1
        )
        renderStage(binding.stageRow, rowVariant)
    }

    private fun bindGridCard() {
        binding.segGrid2x2.setOnClickListener { selectGridVariant(WidgetVariant.GRID_2X2, it) }
        binding.segGrid4x2.setOnClickListener { selectGridVariant(WidgetVariant.GRID_4X2, it) }
        binding.btnAddGrid.setOnClickListener { requestPin(gridVariant, it) }
        renderGridSelection()
    }

    private fun selectGridVariant(variant: WidgetVariant, view: View) {
        if (gridVariant != variant) {
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            gridVariant = variant
            renderGridSelection()
        }
    }

    private fun renderGridSelection() {
        renderSegment(binding.segGrid2x2, gridVariant == WidgetVariant.GRID_2X2)
        renderSegment(binding.segGrid4x2, gridVariant == WidgetVariant.GRID_4X2)
        binding.badgeGridSize.setText(
            if (gridVariant == WidgetVariant.GRID_2X2) R.string.widget_size_2x2
            else R.string.widget_size_4x2
        )
        renderStage(binding.stageGrid, gridVariant)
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

    private fun previewSizePx(variant: WidgetVariant): Pair<Int, Int> = when (variant) {
        WidgetVariant.TINY_1X1 -> dp(56) to dp(56)
        WidgetVariant.ROW_2X1 -> dp(172) to dp(66)
        WidgetVariant.ROW_4X1 -> dp(wideWidgetWidthDp()) to dp(68)
        WidgetVariant.GRID_2X2 -> dp(152) to dp(142)
        WidgetVariant.GRID_4X2 -> dp(wideWidgetWidthDp()) to dp(142)
    }

    /** 按比例画出与真实 Glance 布局一致的小部件示意图（跟随 App 主题与选中色）。 */
    private fun buildWidgetPreview(variant: WidgetVariant): View {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedRect(color(R.color.surface), 22f, color(R.color.stroke))
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }

        when (variant) {
            WidgetVariant.TINY_1X1 -> {
                // 与桌面实现一致：1×1 不铺外层卡片背景，只显示 56dp 正方形按钮（图标 30dp、文字 10sp）。
                outer.background = null
                outer.setPadding(0, 0, 0, 0)
                outer.addView(
                    modeButton(RotationMode.PORTRAIT, selected = true, iconDp = 30, textSp = 10f),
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
                        iconDp = 18,
                        textSp = 9.5f,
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
                        iconDp = 18,
                        textSp = 9.5f,
                    ),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                )
            }

            WidgetVariant.GRID_2X2 -> {
                outer.addView(
                    gridHeader(),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(28))
                )
                addGridRow(
                    outer,
                    listOf(RotationMode.PORTRAIT, RotationMode.LANDSCAPE),
                    iconDp = 16,
                    textSp = 9.5f,
                    marginTop = 4,
                )
                addGridRow(
                    outer,
                    listOf(RotationMode.REVERSE_PORTRAIT, RotationMode.REVERSE_LANDSCAPE),
                    iconDp = 16,
                    textSp = 9.5f,
                    marginTop = 4,
                )
            }

            WidgetVariant.GRID_4X2 -> {
                outer.addView(
                    gridHeader(),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(28))
                )
                addGridRow(
                    outer,
                    listOf(
                        RotationMode.PORTRAIT,
                        RotationMode.LANDSCAPE,
                        RotationMode.REVERSE_PORTRAIT,
                        RotationMode.REVERSE_LANDSCAPE,
                    ),
                    iconDp = 20,
                    textSp = 10f,
                    marginTop = 4,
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

    private fun gridHeader(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(2), 0)
        }
        val tv = TextView(this).apply {
            text = getString(
                R.string.widget_status_active_short,
                getString(R.string.widget_preview_portrait),
            )
            setTextColor(ContextCompat.getColor(this@WidgetsActivity, R.color.text_primary))
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val powerWrap = FrameLayout(this)
        val power = ImageView(this).apply {
            setImageResource(R.drawable.ic_power)
            imageTintList = ColorStateList.valueOf(
                ContextCompat.getColor(this@WidgetsActivity, R.color.accent)
            )
        }
        powerWrap.addView(
            power,
            FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
        )
        row.addView(powerWrap, LinearLayout.LayoutParams(dp(28), dp(28)))
        return row
    }

    private fun addGridRow(
        parent: LinearLayout,
        modes: List<RotationMode>,
        iconDp: Int,
        textSp: Float,
        marginTop: Int,
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        modes.forEachIndexed { index, mode ->
            if (index > 0) {
                row.addView(View(this), LinearLayout.LayoutParams(dp(4), 1))
            }
            row.addView(
                modeButton(mode, mode == RotationMode.PORTRAIT, iconDp, textSp),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            )
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        lp.topMargin = dp(marginTop)
        parent.addView(row, lp)
    }

    private fun horizontalModes(
        modes: List<RotationMode>,
        iconDp: Int,
        textSp: Float,
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        modes.forEachIndexed { index, mode ->
            if (index > 0) {
                row.addView(View(this), LinearLayout.LayoutParams(dp(4), 1))
            }
            row.addView(
                modeButton(mode, mode == RotationMode.PORTRAIT, iconDp, textSp),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            )
        }
        return row
    }

    private fun modeButton(
        mode: RotationMode,
        selected: Boolean,
        iconDp: Int,
        textSp: Float,
    ): LinearLayout {
        @DrawableRes val iconRes =
            if (mode == RotationMode.AUTO) R.drawable.ic_rotation_off else mode.tileIconRes
        val label = getString(modePreviewLabelRes(mode))
        val bgColor = ContextCompat.getColor(
            this,
            if (selected) R.color.accent else R.color.surface_variant
        )
        val fgColor = ContextCompat.getColor(
            this,
            if (selected) R.color.on_accent else R.color.text_primary
        )

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(1), 0, dp(1), 0)
            background = if (selected) {
                roundedRect(bgColor, 14f)
            } else {
                roundedRect(bgColor, 14f, color(R.color.stroke))
            }

            val icon = ImageView(this@WidgetsActivity).apply {
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(fgColor)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            addView(icon, LinearLayout.LayoutParams(dp(iconDp), dp(iconDp)))

            val labelView = TextView(this@WidgetsActivity).apply {
                text = label
                setTextColor(fgColor)
                textSize = textSp
                gravity = Gravity.CENTER
                maxLines = 2
                setLineSpacing(0f, 0.9f)
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(2) }
            addView(labelView, lp)
        }
    }

    @StringRes
    private fun modePreviewLabelRes(mode: RotationMode): Int = when (mode) {
        RotationMode.AUTO -> R.string.widget_mode_off
        RotationMode.PORTRAIT -> R.string.widget_preview_portrait
        RotationMode.LANDSCAPE -> R.string.widget_preview_landscape
        RotationMode.REVERSE_PORTRAIT -> R.string.widget_reverse_portrait
        RotationMode.REVERSE_LANDSCAPE -> R.string.widget_reverse_landscape
    }

    private fun color(@ColorRes id: Int): Int = ContextCompat.getColor(this, id)

    private fun roundedRect(
        fillColor: Int,
        radiusDp: Float,
        strokeColor: Int? = null,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp * resources.displayMetrics.density
        setColor(fillColor)
        if (strokeColor != null) {
            setStroke(dp(1), strokeColor)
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
