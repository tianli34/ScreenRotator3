package com.screenrotator3.app.widget

import android.content.Context
import android.content.SharedPreferences

/**
 * 桌面小部件外观风格（应用内「桌面小部件」页可切换）：
 *
 * - [DEFAULT]：默认风格——跟随**应用主题**：底盘 / 未选中键帽用应用的 surface 色，选中整键
 *   填充应用主题色、图标转白，与主界面 Bento 方向卡同一套语言；深浅色由应用外观偏好决定
 *   （色板见 [WidgetThemePalette]）。新装、从未切过外观的用户默认看到这一套；
 * - [NEON]：main 分支的「霓虹键帽」——深空渐变底盘 + 金属/能量键帽（方向网格也是一行四键）+ 反应堆 1×1 开关；
 * - [HUD]：36c34b88 分支的「HUD 面板」——切角霓虹九宫格底板 + 径向柔光图标 + 一行四键方向网格。
 *
 * 三套风格共用同一份旋转状态与点击链路，只切换视觉层。已经明确选过 NEON / HUD 的用户
 * 不受默认值变化影响（偏好里存的是显式 key，新默认值只作用于从未保存过的取值）。
 */
enum class WidgetAppearance(val key: String) {
    DEFAULT("default"),
    NEON("neon"),
    HUD("hud");

    companion object {
        /** 未知 / 未保存的取值回落到默认风格（跟随应用主题）；已保存的显式选择原样保留。 */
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
