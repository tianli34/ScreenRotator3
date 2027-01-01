package com.screenrotator3.app.widget

import android.content.Context
import android.content.SharedPreferences

/**
 * 桌面小部件外观风格（应用内「桌面小部件」页可切换）：
 *
 * - [NEON]：main 分支的「霓虹键帽」——深空渐变底盘 + 金属/能量键帽（方向网格也是一行四键）+ 反应堆 1×1 开关；
 * - [HUD]：36c34b88 分支的「HUD 面板」——切角霓虹九宫格底板 + 径向柔光图标 + 一行四键方向网格。
 *
 * 两种风格共用同一份旋转状态与点击链路，只切换视觉层。
 */
enum class WidgetAppearance(val key: String) {
    NEON("neon"),
    HUD("hud");

    companion object {
        /** 未知 / 未保存的取值回落到 main 分支的默认霓虹键帽外观。 */
        fun fromKey(key: String?): WidgetAppearance =
            entries.firstOrNull { it.key == key } ?: NEON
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
