package com.screenrotator3.app

import android.content.Context

/** 记录用户最后一次选择的方向，供服务被系统重启后恢复。 */
object RotationPrefs {
    private const val FILE = "rotation"
    private const val KEY_MODE = "mode"
    private const val KEY_SEQ = "seq"

    /**
     * 保存方向及写入它的请求序号。
     *
     * 序号只增不减：晚到的旧请求（包括服务回放的历史命令）不允许覆盖更新的选择，
     * 所以写入前与已保存序号比较，更小则直接丢弃。
     */
    fun save(context: Context, mode: RotationMode, seq: Long) {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val saved = prefs.getLong(KEY_SEQ, 0L)
        if (seq < saved) return
        prefs.edit()
            .putString(KEY_MODE, mode.key)
            .putLong(KEY_SEQ, maxOf(seq, saved))
            .apply()
    }

    fun load(context: Context): RotationMode =
        RotationMode.fromKey(
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_MODE, null)
        )

    /** 最近一次落盘请求的序号，新进程给 [ModeOrder] 续号用。 */
    fun loadSeq(context: Context): Long =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getLong(KEY_SEQ, 0L)
}
