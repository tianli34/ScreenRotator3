package com.screenrotator3.app

import android.content.Context

/** 记录用户最后一次选择的方向与全局暂停标记，供服务被系统重启后恢复。 */
object RotationPrefs {
    private const val FILE = "rotation"
    private const val KEY_MODE = "mode"
    private const val KEY_PAUSED = "paused"
    private const val KEY_SEQ = "seq"
    private const val KEY_GLOBAL_BASELINE = "global_baseline"

    /**
     * 保存方向及写入它的请求序号。
     *
     * 序号只增不减：晚到的旧请求（包括服务回放的历史命令）不允许覆盖更新的选择，
     * 所以写入前与已保存序号比较，更小则直接丢弃。
     *
     * [paused] 与方向一起落盘：用户选定某个方向等同「退出暂停并应用该方向」，所以默认 false；
     * 暂停/恢复命令只改暂停标记、不覆盖方向，走 [savePaused]。
     */
    fun save(context: Context, mode: RotationMode, seq: Long, paused: Boolean = false) {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val saved = prefs.getLong(KEY_SEQ, 0L)
        if (seq < saved) return
        prefs.edit()
            .putString(KEY_MODE, mode.key)
            .putBoolean(KEY_PAUSED, paused)
            .putLong(KEY_SEQ, maxOf(seq, saved))
            .apply()
    }

    /**
     * 只更新暂停标记，保留当前方向不动。
     *
     * 暂停/恢复也是用户动作，必须和方向点击共用同一套序号保护：
     * 否则快速连点通知栏按钮时，晚到的旧暂停/恢复会覆盖更新的选择。
     */
    fun savePaused(context: Context, paused: Boolean, seq: Long) {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val saved = prefs.getLong(KEY_SEQ, 0L)
        if (seq < saved) return
        prefs.edit()
            .putBoolean(KEY_PAUSED, paused)
            .putLong(KEY_SEQ, maxOf(seq, saved))
            .apply()
    }

    fun load(context: Context): RotationMode =
        RotationMode.fromKey(
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_MODE, null)
        )

    /**
     * 全局暂停标记。
     *
     * 持久化的原因：暂停后进程被杀、重开应用仍应显示「已暂停」，
     * 不能因为悬浮窗随进程消失就自动按旧方向补锁（见 MainActivity.ensureApplied）。
     */
    fun loadPaused(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_PAUSED, false)

    /**
     * 用户主动选择的全局基线方向（不含规则/条件接管）。
     *
     * 不能拿 [load] 当基线：规则或条件生效期间，[load] 存的是当时显示的方向
     * （例如桌面规则的横屏）。进程被杀后重开界面时若把那个方向当作用户基线恢复，
     * 会把临时方向永久写进全局默认。没有记录（旧版本升级）返回 null，由调用方按旧逻辑推导。
     */
    fun loadGlobalBaseline(context: Context): RotationMode? {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY_GLOBAL_BASELINE)) return null
        return RotationMode.fromKey(prefs.getString(KEY_GLOBAL_BASELINE, null))
    }

    /** 记录用户全局基线；只应在用户手选方向或释放锁定时调用，规则/条件接管不得改写。 */
    fun saveGlobalBaseline(context: Context, mode: RotationMode) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GLOBAL_BASELINE, mode.key)
            .apply()
    }

    /** 最近一次落盘请求的序号，新进程给 [ModeOrder] 续号用。 */
    fun loadSeq(context: Context): Long =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getLong(KEY_SEQ, 0L)
}
