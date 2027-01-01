package com.screenrotator3.app.widget

import android.content.Context
import android.content.SharedPreferences

/**
 * 桌面小部件外观风格（应用内「桌面小部件」页可切换）：
 *
 * - [DEFAULT]：默认主题——底盘 / 选中填充跟随应用主题的浅色 / 深色（`ThemePrefs`），
 *   卡片高度对齐桌面应用图标（56dp），选中键填充主题色（accent），未选中键无边框无背景只留图标，
 *   图标固定 22dp（1×1 随键帽放大到 46dp 框），无赛博装饰；
 * - [NEON]：main 分支的「霓虹键帽」——深空渐变底盘 + 金属/能量键帽（方向网格也是一行四键）+ 反应堆 1×1 开关；
 * - [HUD]：36c34b88 分支的「HUD 面板」——切角霓虹九宫格底板 + 径向柔光图标 + 一行四键方向网格。
 *
 * 三种风格共用同一份旋转状态与点击链路，只切换视觉层。
 */
enum class WidgetAppearance(val key: String) {
    DEFAULT("default"),
    NEON("neon"),
    HUD("hud");

    companion object {
        /**
         * 未知 / 未保存的取值回落到默认主题外观 [DEFAULT]。
         *
         * 已保存过的 `"neon"` / `"hud"` 不受影响：老用户升级后仍保留自己选的外观，
         * 只有从未在小部件页选过外观（偏好文件里没有该键）的新用户才落到 [DEFAULT]。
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
