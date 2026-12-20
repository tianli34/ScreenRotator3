package com.screenrotator3.app

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration

/**
 * 进程内唯一的「界面外观」包装器：把外观模式（uiMode）写进 Configuration。
 *
 * 语言不在这里处理：界面语言始终跟随系统，系统语言没有对应翻译资源时
 * 由 Android 资源解析自动回落到默认的 values/（英文）。
 *
 * 两条铁律：
 * 1. **返回的 Context 没有主题**。它只用来取字符串与颜色；布局必须继续用
 *    `Activity.layoutInflater`，Dialog 必须用 Activity 作 context，否则会丢样式。
 * 2. **不要放进热路径**。每次调用都会在 ResourcesManager 里生成一套 Resources，
 *    只在 Activity 创建时、或切换主题时就地刷新时调用。
 *
 * 只接受「原始 Context」：Activity 的 attachBaseContext 参数，或 applicationContext。
 * 重复传入包装结果也不会叠成多层——内部会先剥回原始 base 再重新算。
 */
object DisplayContext {

    /** 标记层：只为识别「已经包过一次」，不承载任何逻辑。 */
    private class Wrapped(base: Context) : ContextWrapper(base)

    /**
     * 给 Activity 用：按外观偏好覆写 uiMode，语言沿用系统配置。
     */
    fun wrap(base: Context): Context {
        val raw = if (base is Wrapped) base.baseContext else base
        val baseConfig = raw.resources.configuration
        val config = applyThemeMode(raw, baseConfig, baseConfig.uiMode)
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
}
