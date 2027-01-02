package com.screenrotator3.app

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.ActivityAutoTriggersBinding
import com.screenrotator3.app.databinding.DialogTriggerTargetPickerBinding

/**
 * 「自动触发」设置页：充电时 / 耳机时两个条件各自的开关与目标方向。
 *
 * 与 [AppRulesActivity] 保持同一套页面风格（返回栏、卡片列表、方向选择弹窗）。
 * 目标方向只允许四个固定方向（默认横屏），不提供「跟随系统」。
 * 缺悬浮窗权限时开关不显示为开着，并弹提示、让开关回弹。
 */
class AutoTriggersActivity : Activity() {

    private lateinit var binding: ActivityAutoTriggersBinding
    private var pickerDialog: Dialog? = null
    private var chargingSwitchBound = false
    private var headsetSwitchBound = false
    private var permissionToast: Toast? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(DisplayContext.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false

        binding = ActivityAutoTriggersBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyInsets()
        bindHeader()
        bindCards()
        applyDescriptionVisibility()
        refreshControls()
    }

    override fun onResume() {
        super.onResume()
        // 从系统授权页返回后若已具备权限且开着条件，立刻拉起服务按真实状态重新评估
        if (AutoTriggerPrefs.isAnyEnabled(this) && hasOverlayPermission()) {
            RotationService.notifyAutoTriggersChanged(this)
        }
        applyDescriptionVisibility()
        refreshControls()
    }

    /** 「显示说明文字」全局开关：两个条件下的说明、耳机限制说明与底部提示小字。 */
    private fun applyDescriptionVisibility() {
        DescriptionPrefs.apply(binding.tvChargingSub)
        DescriptionPrefs.apply(binding.tvHeadsetSub)
        DescriptionPrefs.apply(binding.tvHeadsetNote)
        DescriptionPrefs.apply(binding.tvTip)
    }

    override fun onDestroy() {
        pickerDialog?.dismiss()
        pickerDialog = null
        permissionToast?.cancel()
        permissionToast = null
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

    private fun hasOverlayPermission(): Boolean = Settings.canDrawOverlays(this)

    private fun bindHeader() {
        binding.btnBack.setOnClickListener { closePage() }
    }

    private fun bindCards() {
        binding.rowChargingTarget.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            showTargetPicker(TriggerCondition.CHARGING)
        }
        binding.rowHeadsetTarget.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            showTargetPicker(TriggerCondition.HEADSET)
        }
    }

    private fun refreshControls() {
        val overlayOk = hasOverlayPermission()

        syncSwitch(
            binding.switchCharging,
            chargingSwitchBound,
            AutoTriggerPrefs.isEnabled(this, TriggerCondition.CHARGING) && overlayOk,
            R.string.trigger_charging_title
        ) { checked -> onSwitchChanged(TriggerCondition.CHARGING, checked) }
        chargingSwitchBound = true

        syncSwitch(
            binding.switchHeadset,
            headsetSwitchBound,
            AutoTriggerPrefs.isEnabled(this, TriggerCondition.HEADSET) && overlayOk,
            R.string.trigger_headset_title
        ) { checked -> onSwitchChanged(TriggerCondition.HEADSET, checked) }
        headsetSwitchBound = true

        renderTarget(
            TriggerCondition.CHARGING,
            binding.glyphChargingTarget,
            binding.tvChargingTarget,
            binding.rowChargingTarget
        )
        renderTarget(
            TriggerCondition.HEADSET,
            binding.glyphHeadsetTarget,
            binding.tvHeadsetTarget,
            binding.rowHeadsetTarget
        )
    }

    private fun syncSwitch(
        switchView: PillSwitch,
        bound: Boolean,
        checked: Boolean,
        @androidx.annotation.StringRes titleRes: Int,
        onChange: (Boolean) -> Unit
    ) {
        if (bound) {
            switchView.checked = checked
        } else {
            // 首次绑定直接就位，不播放滑块动画
            switchView.setCheckedImmediate(checked)
        }
        switchView.contentDescription = getString(titleRes)
        switchView.onCheckedChange = onChange
    }

    private fun onSwitchChanged(condition: TriggerCondition, checked: Boolean) {
        if (checked && !hasOverlayPermission()) {
            // 缺权限不显示为开着，只提示并让开关回弹
            showPermissionToast()
            refreshControls()
            return
        }
        AutoTriggerPrefs.setEnabled(this, condition, checked)
        RotationService.notifyAutoTriggersChanged(this)
        refreshControls()
    }

    private fun renderTarget(
        condition: TriggerCondition,
        glyph: RotationGlyphView,
        label: TextView,
        row: View
    ) {
        val mode = AutoTriggerPrefs.targetMode(this, condition)
        glyph.mode = mode
        glyph.outlineColor = getColor(R.color.text_secondary)
        glyph.anchorColor = getColor(R.color.accent)
        val modeLabel = getString(mode.labelRes)
        label.text = modeLabel
        row.contentDescription = getString(R.string.trigger_target_change_desc, modeLabel)
    }

    private fun showTargetPicker(condition: TriggerCondition) {
        pickerDialog?.dismiss()
        val b = DialogTriggerTargetPickerBinding.inflate(layoutInflater)
        val dialog = Dialog(this, R.style.Theme_ScreenRotator_Privacy).apply {
            setContentView(b.root)
            setCanceledOnTouchOutside(true)
        }
        pickerDialog = dialog

        val currentTarget = AutoTriggerPrefs.targetMode(this, condition)
        b.tvTitle.text = getString(
            when (condition) {
                TriggerCondition.CHARGING -> R.string.trigger_charging_title
                TriggerCondition.HEADSET -> R.string.trigger_headset_title
            }
        )
        DescriptionPrefs.apply(b.tvSubtitle)
        val compact = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val rows = listOf(
            b.rowPortrait to RotationMode.PORTRAIT,
            b.rowLandscape to RotationMode.LANDSCAPE,
            b.rowReversePortrait to RotationMode.REVERSE_PORTRAIT,
            b.rowReverseLandscape to RotationMode.REVERSE_LANDSCAPE
        )
        rows.forEach { (row, mode) ->
            row.useCompact(compact)
            row.bind(mode, currentTarget == mode)
            row.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                if (AutoTriggerPrefs.targetMode(this, condition) != mode) {
                    AutoTriggerPrefs.setTargetMode(this, condition, mode)
                    RotationService.notifyAutoTriggersChanged(this)
                }
                refreshControls()
                dialog.dismiss()
            }
        }

        b.btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener { if (pickerDialog === dialog) pickerDialog = null }

        dialog.show()
        dialog.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setGravity(Gravity.CENTER)
            w.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            val lp = w.attributes
            val margin = dp(20)
            lp.width = (resources.displayMetrics.widthPixels - margin * 2).coerceAtLeast(0)
            w.attributes = lp

            val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val controller = WindowCompat.getInsetsController(w, w.decorView)
            controller.isAppearanceLightStatusBars = !night
            controller.isAppearanceLightNavigationBars = !night
        }
    }

    private fun showPermissionToast() {
        val toast = permissionToast ?: Toast.makeText(
            this,
            R.string.toast_permission_required,
            Toast.LENGTH_LONG
        ).also { permissionToast = it }
        toast.setText(R.string.toast_permission_required)
        toast.show()
    }

    private fun closePage() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        finish()
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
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
