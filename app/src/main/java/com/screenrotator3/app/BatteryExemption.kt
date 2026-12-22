package com.screenrotator3.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.util.Log

/**
 * 电池优化白名单的查询与申请入口。
 *
 * 悬浮球 / 通知栏控制条靠前台服务常驻，但部分定制系统（HyperOS / MIUI 的 Greeze
 * 应用冻结、ColorOS / OriginOS 等）仍会在锁屏闲置一段时间后冻结后台进程：
 * 进程一冻，悬浮窗还在屏幕上、触摸事件却没人取，点球没有任何反应；直到用户点开
 * 本应用界面，进程被解冻才恢复。这是系统按 UID 做的冻结，应用内无法在冻结期间自救，
 * 唯一可靠的办法是让用户把本应用加入电池优化白名单（MIUI 里对应
 * 「省电策略 → 无限制」），系统便不再冻结它。
 *
 * 用标准 `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 带包名申请：AOSP 弹系统确认框，
 * HyperOS 3.0.5 实测直接落到该应用的「电量详情」页，由用户选「无限制」。
 */
object BatteryExemption {

    private const val TAG = "BatteryExemption"

    /** 是否已在电池优化白名单（系统不会因省电策略冻结本应用）。 */
    fun isExempt(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java) ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    /**
     * 拉起系统的电池优化申请页，让用户把本应用设为不受限制。
     *
     * 逐级兜底：标准申请页（带包名，直达本应用）→ 电池优化列表 → 应用详情页。
     * 返回是否成功打开某个系统页面。
     */
    @SuppressLint("BatteryLife")
    fun request(context: Context): Boolean {
        val appContext = context.applicationContext
        val packageUri = Uri.parse("package:${appContext.packageName}")
        val candidates = listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
        )
        for (intent in candidates) {
            val opened = runCatching {
                if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }.isSuccess
            if (opened) return true
        }
        Log.w(TAG, "无法打开电池优化设置页")
        return false
    }
}
