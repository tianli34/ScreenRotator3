package com.screenrotator3.app

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.LocaleList
import java.util.Locale

/**
 * 进程内唯一的「界面外观 / 语言」包装器：把外观模式（uiMode）与语言模式写进 Configuration。
 *
 * - 外观由 [ThemePrefs] 决定：跟随系统 / 浅色 / 深色。
 * - 语言由 [LanguagePrefs] 决定：默认跟随系统，系统语言有对应 values-xx 资源就用它；
 *   用户也可选择「默认语言（[LanguageMode.DEFAULT]）」，此时把语言换成
 *   [FALLBACK_LOCALE]（一个 APK 里不存在的语言），让所有字符串都跳过 values-xx、
 *   回落到没有语言限定符的 values/ 默认英文原文——包括机器翻译目录覆盖了默认值的场景。
 *
 * 三条铁律：
 * 1. **返回的 Context 没有主题**。它只用来取字符串与颜色；布局必须继续用
 *    `Activity.layoutInflater`，Dialog 必须用 Activity 作 context，否则会丢样式。
 * 2. **不要放进热路径**。每次调用都会在 ResourcesManager 里生成一套 Resources，
 *    只在 Activity 创建时、或切换主题 / 语言时就地刷新时调用。
 * 3. **语言回退不改 Locale.getDefault()**：只改资源解析用的 Configuration，
 *    系统层面的数字 / 日期格式仍按系统语言走，也不影响布局方向（回退后仍是 LTR）。
 *
 * 只接受「原始 Context」：Activity 的 attachBaseContext 参数，或 applicationContext。
 * 重复传入包装结果也不会叠成多层——内部会先剥回原始 base 再重新算。
 */
object DisplayContext {

    /** 标记层：只为识别「已经包过一次」，不承载任何逻辑。 */
    private class Wrapped(base: Context) : ContextWrapper(base)

    /**
     * 默认语言模式使用的哨兵语言：APK 里没有任何该语言的 values-xx 目录，
     * 资源解析无语言可匹配，只能落到默认 values/（英文原文）。
     * 用 Locale.ROOT（无语言 / 无地区）而不是某个真实语种，
     * 避免把真实语种的数字、日期格式习惯套进资源。
     */
    private val FALLBACK_LOCALE: Locale = Locale.ROOT

    /**
     * 给 Activity / Service 用：按外观偏好覆写 uiMode，按语言偏好覆写语言。
     */
    fun wrap(base: Context): Context {
        val raw = if (base is Wrapped) base.baseContext else base
        val baseConfig = raw.resources.configuration
        val config = applyThemeMode(raw, baseConfig, baseConfig.uiMode)
        applyLanguageMode(raw, config, baseConfig.locales)
        return Wrapped(raw.createConfigurationContext(config))
    }

    /**
     * 按外观偏好覆写 [base] 的夜间位，不改动传入的 Configuration，也不动语言与布局方向。
     *
     * [systemUiMode] 是系统当前的 uiMode：「跟随系统」时要靠它还原夜间位——
     * Activity 里已经应用过一次显式主题的 Configuration 会带着旧的 night 位，不能拿来判断系统当前是亮还是暗。
     * 保留 [base] 里屏幕尺寸 / 方向等窗口相关字段，供 Activity 就地刷新资源时使用。
     */
    fun applyThemeMode(context: Context, base: Configuration, systemUiMode: Int): Configuration {
        val config = Configuration(base)
        when (ThemePrefs.load(context)) {
            ThemeMode.SYSTEM -> {
                val systemNight = systemUiMode and Configuration.UI_MODE_NIGHT_MASK
                config.uiMode =
                    (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or systemNight
            }

            ThemeMode.LIGHT -> config.uiMode =
                (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    Configuration.UI_MODE_NIGHT_NO

            ThemeMode.DARK -> config.uiMode =
                (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    Configuration.UI_MODE_NIGHT_YES
        }
        return config
    }

    /**
     * 按语言偏好覆写 [config] 的 LocaleList。
     *
     * [systemLocales] 是系统当前的语言列表：切回「跟随系统」时要靠它还原，
     * 因为 [config] 可能正带着上一次就地应用过的回退语言。
     * 选「默认语言」时把语言换成 [FALLBACK_LOCALE]，所有资源都落到 values/ 默认值。
     */
    fun applyLanguageMode(context: Context, config: Configuration, systemLocales: LocaleList) {
        when (LanguagePrefs.load(context)) {
            LanguageMode.SYSTEM -> config.setLocales(systemLocales)
            LanguageMode.DEFAULT -> config.setLocale(FALLBACK_LOCALE)
        }
    }
}
