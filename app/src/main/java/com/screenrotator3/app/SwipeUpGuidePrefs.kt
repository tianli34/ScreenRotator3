package com.screenrotator3.app

import android.content.Context

/**
 * 「底部上滑呼出设置面板」新手引导的持久化计数。
 *
 * 只在引导真正展示到屏幕上时才累加 [KEY_SHOWN_COUNT]（[markShown]），
 * 避免用户还没看到引导（例如首启隐私弹窗期间退出）就把两次机会消耗掉。
 * 旋转 / 主题刷新导致的 Activity 重建由 [MainActivity] 拦截，不会重复计数。
 */
object SwipeUpGuidePrefs {
    private const val FILE = "swipe_up_guide"
    private const val KEY_SHOWN_COUNT = "shown_count"

    /** 最多展示次数：前两次进入主界面时触发。 */
    const val MAX_SHOWS = 2

    fun shownCount(context: Context): Int =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getInt(KEY_SHOWN_COUNT, 0)

    fun shouldShow(context: Context): Boolean = shownCount(context) < MAX_SHOWS

    /** 引导开始展示时立即落盘一次展示计数。 */
    fun markShown(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_SHOWN_COUNT, shownCount(context) + 1)
            .apply()
    }
}
