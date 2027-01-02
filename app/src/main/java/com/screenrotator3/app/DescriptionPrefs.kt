package com.screenrotator3.app

import android.content.Context
import android.view.View

/**
 * 「显示说明文字」全局开关。
 *
 * 控制各页面里的说明性小字（副标题、卡片说明、提示语、选择弹窗副标题等）是否显示；
 * 只影响界面文案的显隐，不改变任何功能开关、状态与按钮，
 * 帮助页（可能遇到的问题 / 磁贴与手动添加小部件引导）、隐私政策、Toast 与无障碍描述不受影响。
 */
object DescriptionPrefs {

    private const val PREFS = "display_text_prefs"
    private const val KEY_SHOW_DESCRIPTIONS = "show_descriptions"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isVisible(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHOW_DESCRIPTIONS, true)

    fun setVisible(context: Context, visible: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_DESCRIPTIONS, visible).apply()
    }

    /**
     * 按开关把说明性视图切到 VISIBLE / GONE。
     *
     * 仅用于显隐完全由本开关决定的说明视图；本身还承担状态显隐（权限卡、展开说明）的视图
     * 由各自调用方结合 [isVisible] 处理。
     */
    fun apply(view: View?) {
        if (view == null) return
        view.visibility = if (isVisible(view.context)) View.VISIBLE else View.GONE
    }
}
