package com.screenrotator3.app

import android.content.Context
import org.json.JSONObject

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

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** 读取全部「包名 → 目标方向」规则。 */
    fun loadRules(context: Context): Map<String, RotationMode> {
        val raw = prefs(context).getString(KEY_RULES, null) ?: return emptyMap()
        return runCatching {
            val json = JSONObject(raw)
            val result = LinkedHashMap<String, RotationMode>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                val modeKey = json.optString(pkg, "")
                val mode = RotationMode.entries.firstOrNull { it.key == modeKey }
                if (pkg.isNotBlank() && mode != null) {
                    result[pkg] = mode
                }
            }
            result
        }.getOrDefault(emptyMap())
    }

    /** 获取指定包名的方向规则；未配置则返回 null。 */
    fun getRule(context: Context, packageName: String): RotationMode? =
        loadRules(context)[packageName]

    /** 设置或清除指定包名的方向规则（[mode] 为 null 表示移除规则）。 */
    fun setRule(context: Context, packageName: String, mode: RotationMode?) {
        val map = loadRules(context).toMutableMap()
        if (mode == null) {
            map.remove(packageName)
        } else {
            map[packageName] = mode
        }
        val json = JSONObject()
        for ((pkg, ruleMode) in map) {
            json.put(pkg, ruleMode.key)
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

    /** 持久化当前的规则接管上下文，防止服务进程重建后丢失「原来的方向」。 */
    fun saveTakeoverState(context: Context, activePackage: String?, baselineMode: RotationMode) {
        prefs(context).edit().apply {
            if (activePackage.isNullOrBlank()) {
                remove(KEY_ACTIVE_PACKAGE)
            } else {
                putString(KEY_ACTIVE_PACKAGE, activePackage)
            }
            putString(KEY_BASELINE_MODE, baselineMode.key)
        }.apply()
    }

    /** 清空规则接管上下文（例如关闭总开关、划卡释放或手动接管）。 */
    fun clearTakeoverState(context: Context) {
        prefs(context).edit()
            .remove(KEY_ACTIVE_PACKAGE)
            .remove(KEY_BASELINE_MODE)
            .apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
