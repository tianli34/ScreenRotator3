package com.screenrotator3.app

import android.content.Context
import android.os.SystemClock

/**
 * 方向切换请求的全局顺序号，解决「旧命令晚到覆盖新选择」的竞态。
 *
 * 每个入口都在**用户做出选择的那一刻**（主线程）调用 [issue] 领号，随 Intent 或回调
 * 带进 [RotationService]；服务只在 [accept] 通过时才改变方向与落盘。三条规则：
 * - 悬浮球收起动画结束后的提交、快捷方式转交主界面/等授权后的延迟补做，都沿用点击当下领的号；
 * - 未带序号的外部命令（通知栏 PendingIntent 点击）在服务收到这一刻补号；
 * - 新进程启动后序号从持久化的已保存序号与开机时钟的较大值续起，不会回绕到旧请求之前。
 */
object ModeOrder {

    /** 已发放的最大序号（含尚未被服务执行的请求）。 */
    @Volatile
    private var issued = 0L

    /** 已被服务接受的最大序号；小于等于它的请求一律视为过期。 */
    @Volatile
    private var applied = 0L

    private var seeded = false

    fun issue(context: Context): Long {
        seed(context)
        issued += 1
        return issued
    }

    /** 服务接受一个请求：序号必须比已接受的更新，否则说明是晚到的旧命令。 */
    fun accept(seq: Long): Boolean {
        if (seq <= applied) return false
        applied = seq
        return true
    }

    /** [seq] 是否已经落后于服务已接受的最新请求（延迟补做前用来判断是否还该执行）。 */
    fun isStale(seq: Long): Boolean = seq <= applied

    /** 当前已发放的最大序号，供没有独立领号的内部重放沿用它。 */
    fun latestIssued(): Long = issued

    private fun seed(context: Context) {
        if (seeded) return
        seeded = true
        val persisted = RotationPrefs.loadSeq(context)
        // 同一次开机内 elapsedRealtime 只增不减，保证大于旧进程发出的任何号；
        // 重启后开机时钟可能比持久化的序号小，用 persisted 兜底。
        issued = maxOf(issued, applied, persisted, SystemClock.elapsedRealtime())
        // 已落盘但尚未被服务应用的请求（prefs 序号比 applied 新）重新送达时仍要能被接受；
        // 若服务已先处理过带序号的外部请求，保留其更高的 applied，不能倒退
        applied = maxOf(applied, if (persisted > 0) persisted - 1 else 0)
    }
}
