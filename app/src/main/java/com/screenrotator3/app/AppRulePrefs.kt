package com.screenrotator3.app

import android.content.Context
import org.json.JSONObject

/**
 * 单条按应用规则的目标：
 * - [Fixed]：固定方向，或 [RotationMode.AUTO]（即规则里的「跟随系统」）；
 * - [FollowPrevious]：进入该应用时沿用上一个应用此刻生效的方向（只对桌面条目提供此选项）。
 */
sealed class AppRule {
    data class Fixed(val mode: RotationMode) : AppRule()
    object FollowPrevious : AppRule()
}

/**
 * 「按应用自动旋转」功能开关、应用方向规则以及规则接管前的原始方向持久化。
 *
 * 与 [RotationPrefs]、[FloatingBallPrefs]、[NotificationBarPrefs] 保持同一套轻量存储方案，
 * 不额外引入数据库或第三方依赖。
 */
object AppRulePrefs {
    private const val FILE = "app_rules"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_RULES = "rules_json"
    private const val KEY_ACTIVE_PACKAGE = "active_rule_package"
    private const val KEY_BASELINE_MODE = "baseline_mode"
    private const val KEY_FOLLOW_PREVIOUS_MODE = "follow_previous_mode"

    /** 规则里「跟随上个应用」的存储值；其余值都是 [RotationMode.key]。 */
    private const val VALUE_FOLLOW_PREVIOUS = "follow_previous"

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** 读取全部「包名 → 规则」映射。 */
    fun loadRules(context: Context): Map<String, AppRule> {
        val raw = prefs(context).getString(KEY_RULES, null) ?: return emptyMap()
        return runCatching {
            val json = JSONObject(raw)
            val result = LinkedHashMap<String, AppRule>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                val value = json.optString(pkg, "")
                val rule = parseRule(value) ?: continue
                if (pkg.isNotBlank()) {
                    result[pkg] = rule
                }
            }
            result
        }.getOrDefault(emptyMap())
    }

    /** 获取指定包名的方向规则；未配置则返回 null。 */
    fun getRule(context: Context, packageName: String): AppRule? =
        loadRules(context)[packageName]

    /** 设置或清除指定包名的规则（[rule] 为 null 表示移除规则）。 */
    fun setRule(context: Context, packageName: String, rule: AppRule?) {
        val map = loadRules(context).toMutableMap()
        if (rule == null) {
            map.remove(packageName)
        } else {
            map[packageName] = rule
        }
        val json = JSONObject()
        for ((pkg, ruleValue) in map) {
            json.put(pkg, ruleKey(ruleValue))
        }
        prefs(context).edit().putString(KEY_RULES, json.toString()).apply()
    }

    /** 获取当前已配置的规则数量。 */
    fun ruleCount(context: Context): Int = loadRules(context).size

    /** 记录当前正由哪一个应用的规则接管方向；null 表示未处于规则接管状态。 */
    fun loadActiveRulePackage(context: Context): String? =
        prefs(context).getString(KEY_ACTIVE_PACKAGE, null)?.takeIf { it.isNotBlank() }

    /** 读取进入规则应用前保存的原始方向（退出规则应用时恢复到这里）。 */
    fun loadBaselineMode(context: Context): RotationMode =
        RotationMode.fromKey(prefs(context).getString(KEY_BASELINE_MODE, null))

    /**
     * 「桌面跟随上个应用」在进入桌面那一刻定下的方向；没有记录时返回 null。
     *
     * 与接管上下文一起落盘，进程被杀后恢复桌面规则时仍能回到同一个方向，
     * 而不会因为内存里的上一个应用已丢失而退回全局基线。
     */
    fun loadFollowPreviousMode(context: Context): RotationMode? {
        val prefs = prefs(context)
        if (!prefs.contains(KEY_FOLLOW_PREVIOUS_MODE)) return null
        val key = prefs.getString(KEY_FOLLOW_PREVIOUS_MODE, null)
        return RotationMode.entries.firstOrNull { it.key == key }
    }

    /** 持久化当前的规则接管上下文，防止服务进程重建后丢失「原来的方向」。 */
    fun saveTakeoverState(
        context: Context,
        activePackage: String?,
        baselineMode: RotationMode,
        followPreviousMode: RotationMode? = null
    ) {
        prefs(context).edit().apply {
            if (activePackage.isNullOrBlank()) {
                remove(KEY_ACTIVE_PACKAGE)
            } else {
                putString(KEY_ACTIVE_PACKAGE, activePackage)
            }
            putString(KEY_BASELINE_MODE, baselineMode.key)
            if (followPreviousMode == null) {
                remove(KEY_FOLLOW_PREVIOUS_MODE)
            } else {
                putString(KEY_FOLLOW_PREVIOUS_MODE, followPreviousMode.key)
            }
        }.apply()
    }

    /** 清空规则接管上下文（例如关闭总开关、划卡释放或手动接管）。 */
    fun clearTakeoverState(context: Context) {
        prefs(context).edit()
            .remove(KEY_ACTIVE_PACKAGE)
            .remove(KEY_BASELINE_MODE)
            .remove(KEY_FOLLOW_PREVIOUS_MODE)
            .apply()
    }

    private fun parseRule(value: String): AppRule? = when (value) {
        VALUE_FOLLOW_PREVIOUS -> AppRule.FollowPrevious
        else -> RotationMode.entries.firstOrNull { it.key == value }?.let { AppRule.Fixed(it) }
    }

    private fun ruleKey(rule: AppRule): String = when (rule) {
        is AppRule.Fixed -> rule.mode.key
        AppRule.FollowPrevious -> VALUE_FOLLOW_PREVIOUS
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
