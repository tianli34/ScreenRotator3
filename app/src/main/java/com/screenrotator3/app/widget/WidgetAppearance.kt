package com.screenrotator3.app.widget

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import com.screenrotator3.app.ThemeMode
import com.screenrotator3.app.ThemePrefs

/**
 * 桌面小部件外观风格（应用内「桌面小部件」页可切换）：
 *
 * - [DEFAULT]：默认风格——底盘 / 键帽颜色取应用主题（`surface` / `surfaceVariant`，选中键为主题蓝），
 *   跟随应用的亮色 / 暗色设置；
 * - [NEON]：main 分支的「霓虹键帽」——深空渐变底盘 + 金属/能量键帽（方向网格也是一行四键）+ 反应堆 1×1 开关；
 * - [HUD]：36c34b88 分支的「HUD 面板」——切角霓虹九宫格底板 + 径向柔光图标 + 一行四键方向网格。
 *
 * 所有风格共用同一份旋转状态与点击链路，只切换视觉层。
 */
enum class WidgetAppearance(val key: String) {
    DEFAULT("default"),
    NEON("neon"),
    HUD("hud");

    companion object {
        /**
         * 未保存（新安装）或未知取值回落到默认风格。
         * 已经保存过的 `neon` / `hud` 取值不受影响，老用户升级后保持原来的选择。
         */
        fun fromKey(key: String?): WidgetAppearance =
            entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

/** 外观偏好：独立 SharedPreferences 文件，Glance 会话与设置页都观察这一份。 */
object WidgetAppearancePrefs {
    private const val FILE = "widget_appearance"
    private const val KEY_STYLE = "style"

    fun load(context: Context): WidgetAppearance =
        WidgetAppearance.fromKey(observed(context).getString(KEY_STYLE, null))

    fun save(context: Context, appearance: WidgetAppearance) {
        observed(context).edit().putString(KEY_STYLE, appearance.key).apply()
    }

    internal fun observed(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}

/**
 * 应用当前是否为深色主题：跟随应用自己的外观设置（[ThemePrefs]），而不是桌面的深浅色。
 * 「跟随系统」时读取应用 Context 的系统夜间位（应用 Context 不经过 [com.screenrotator3.app.DisplayContext] 覆写）。
 */
internal fun isAppThemeDark(context: Context): Boolean {
    val app = context.applicationContext
    return when (ThemePrefs.load(app)) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM ->
            (app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
    }
}
