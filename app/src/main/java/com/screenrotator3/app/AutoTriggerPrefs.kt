package com.screenrotator3.app

import android.content.Context

/**
 * 自动触发条件（「充电时」「耳机时」）的轻量持久化。
 *
 * 与 [AppRulePrefs] 保持同一套方案：每个条件独立保存开关与目标方向（只允许四个固定方向，
 * 默认横屏、默认关闭），并持久化条件接管上下文（进入条件前的基线、当前接管的条件集合、
 * 本次条件会话内是否已被用户手动覆盖），保证进程被杀、服务重建后不会丢失上下文，
 * 也不会把条件方向误当作用户全局方向永久留下。
 */
enum class TriggerCondition(val key: String) {
    CHARGING("charging"),
    HEADSET("headset")
}

object AutoTriggerPrefs {
    private const val FILE = "auto_triggers"

    private const val KEY_CHARGING_ENABLED = "charging_enabled"
    private const val KEY_CHARGING_TARGET = "charging_target"
    private const val KEY_HEADSET_ENABLED = "headset_enabled"
    private const val KEY_HEADSET_TARGET = "headset_target"

    private const val KEY_ACTIVE_CHARGING = "active_charging"
    private const val KEY_ACTIVE_HEADSET = "active_headset"
    private const val KEY_BASELINE_MODE = "baseline_mode"
    private const val KEY_MANUAL_OVERRIDE = "manual_override"

    private val defaultTarget = RotationMode.LANDSCAPE

    fun isEnabled(context: Context, condition: TriggerCondition): Boolean =
        prefs(context).getBoolean(enabledKey(condition), false)

    fun setEnabled(context: Context, condition: TriggerCondition, enabled: Boolean) {
        prefs(context).edit().putBoolean(enabledKey(condition), enabled).apply()
    }

    /** 任一条件开启即需要服务常驻监听条件变化。 */
    fun isAnyEnabled(context: Context): Boolean = enabledConditions(context).isNotEmpty()

    fun enabledConditions(context: Context): Set<TriggerCondition> {
        val p = prefs(context)
        return buildSet {
            if (p.getBoolean(KEY_CHARGING_ENABLED, false)) add(TriggerCondition.CHARGING)
            if (p.getBoolean(KEY_HEADSET_ENABLED, false)) add(TriggerCondition.HEADSET)
        }
    }

    /** 目标方向只允许四个固定方向；读到非法值（含历史残留的「跟随系统」）回落到默认横屏。 */
    fun targetMode(context: Context, condition: TriggerCondition): RotationMode {
        val saved = RotationMode.fromKey(prefs(context).getString(targetKey(condition), null))
        return saved.takeIf { it in RotationMode.fixedModes } ?: defaultTarget
    }

    fun setTargetMode(context: Context, condition: TriggerCondition, mode: RotationMode) {
        val target = mode.takeIf { it in RotationMode.fixedModes } ?: return
        prefs(context).edit().putString(targetKey(condition), target.key).apply()
    }

    /** 当前正在接管（已启用且条件真实成立）的条件集合，供进程重建后恢复会话。 */
    fun loadActiveConditions(context: Context): Set<TriggerCondition> {
        val p = prefs(context)
        return buildSet {
            if (p.getBoolean(KEY_ACTIVE_CHARGING, false)) add(TriggerCondition.CHARGING)
            if (p.getBoolean(KEY_ACTIVE_HEADSET, false)) add(TriggerCondition.HEADSET)
        }
    }

    /** 条件接管前保存的全局基线（条件全部解除后恢复到这里）。 */
    fun loadBaseline(context: Context): RotationMode =
        RotationMode.fromKey(prefs(context).getString(KEY_BASELINE_MODE, null))

    fun loadManualOverride(context: Context): Boolean =
        prefs(context).getBoolean(KEY_MANUAL_OVERRIDE, false)

    fun saveTakeover(
        context: Context,
        active: Set<TriggerCondition>,
        baseline: RotationMode,
        manualOverride: Boolean
    ) {
        prefs(context).edit()
            .putBoolean(KEY_ACTIVE_CHARGING, TriggerCondition.CHARGING in active)
            .putBoolean(KEY_ACTIVE_HEADSET, TriggerCondition.HEADSET in active)
            .putString(KEY_BASELINE_MODE, baseline.key)
            .putBoolean(KEY_MANUAL_OVERRIDE, manualOverride)
            .apply()
    }

    fun clearTakeover(context: Context) {
        prefs(context).edit()
            .remove(KEY_ACTIVE_CHARGING)
            .remove(KEY_ACTIVE_HEADSET)
            .remove(KEY_BASELINE_MODE)
            .remove(KEY_MANUAL_OVERRIDE)
            .apply()
    }

    private fun enabledKey(condition: TriggerCondition): String = when (condition) {
        TriggerCondition.CHARGING -> KEY_CHARGING_ENABLED
        TriggerCondition.HEADSET -> KEY_HEADSET_ENABLED
    }

    private fun targetKey(condition: TriggerCondition): String = when (condition) {
        TriggerCondition.CHARGING -> KEY_CHARGING_TARGET
        TriggerCondition.HEADSET -> KEY_HEADSET_TARGET
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
