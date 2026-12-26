package com.screenrotator3.app

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.core.content.ContextCompat

/**
 * 基于 [UsageStatsManager] 的前台应用切换监听器。
 *
 * 设计要点：
 * - 轮询间隔 650ms，只在亮屏期间运行，息屏时自动暂停以节省电量；
 * - 使用 `ACTIVITY_RESUMED` 增量查询（本项目 minSdk=31），没有新事件时保持上次包名，不误恢复方向；
 * - 过滤输入法、系统界面（通知栏/音量条/锁屏）、权限弹窗以及本应用的透明中转页，减少误判；
 * - 同一包名重复触发（如屏幕旋转导致 Activity 重建）自动去重，避免反复翻转。
 */
class ForegroundAppMonitor(
    context: Context,
    private val onAppChanged: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private val usageStatsManager = appContext.getSystemService(UsageStatsManager::class.java)
    private val powerManager = appContext.getSystemService(PowerManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    private var running = false
    private var receiverRegistered = false
    private var lastQueryTime = 0L
    private var lastReportedPackage: String? = null
    private var ignoredPackages: Set<String> = emptySet()
    private var lastImeRefreshAt = 0L

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!running) return
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> handler.removeCallbacks(pollTask)
                Intent.ACTION_SCREEN_ON -> {
                    handler.removeCallbacks(pollTask)
                    // 亮屏时立刻补查一次，再恢复定时轮询
                    pollNow()
                    handler.postDelayed(pollTask, POLL_INTERVAL_MS)
                }
            }
        }
    }

    private val pollTask = object : Runnable {
        override fun run() {
            if (!running) return
            if (powerManager?.isInteractive == true) {
                pollNow()
                handler.postDelayed(this, POLL_INTERVAL_MS)
            }
        }
    }

    /** 启动监听；若已在运行则立即补查一次当前前台应用。 */
    fun start() {
        if (running) {
            if (powerManager?.isInteractive == true) {
                pollNow()
            }
            return
        }
        running = true
        lastQueryTime = System.currentTimeMillis() - INITIAL_LOOKBACK_MS
        lastReportedPackage = null
        refreshIgnoredPackages(force = true)

        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            ContextCompat.registerReceiver(
                appContext,
                screenReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }

        if (powerManager?.isInteractive == true) {
            pollNow()
            handler.postDelayed(pollTask, POLL_INTERVAL_MS)
        }
    }

    /** 停止监听并清理回调与广播接收器。 */
    fun stop() {
        running = false
        handler.removeCallbacks(pollTask)
        lastReportedPackage = null
        if (receiverRegistered) {
            runCatching { appContext.unregisterReceiver(screenReceiver) }
            receiverRegistered = false
        }
    }

    /** 重置最近一次上报的包名，使下一次规则刷新能重新评估当前前台应用。 */
    fun reevaluateNow() {
        if (!running) return
        lastReportedPackage = null
        lastQueryTime = (System.currentTimeMillis() - INITIAL_LOOKBACK_MS).coerceAtLeast(0L)
        if (powerManager?.isInteractive == true) {
            pollNow()
        }
    }

    /**
     * 立即读取最近一个前台应用包名，不触发回调、也不改动轮询游标。
     *
     * 用于从暂停恢复时判断当前前台应用该套哪条规则：暂停期间进程可能被杀过，
     * 内存里的 lastReportedPackage 不可靠；查询窗口放宽到数分钟，覆盖用户打开本应用前所在的界面。
     * 没有可识别的其它应用（例如最近只在用本应用）时返回 null，由调用方按已有接管上下文兜底。
     */
    fun readCurrentPackage(): String? {
        val manager = usageStatsManager ?: return null
        if (!UsageAccessPermissionPage.hasPermission(appContext)) return null
        val now = System.currentTimeMillis()
        refreshIgnoredPackages(force = false)
        val events = runCatching { manager.queryEvents(now - READ_LOOKBACK_MS, now) }.getOrNull()
            ?: return null
        val event = UsageEvents.Event()
        var latestTime = 0L
        var latestPkg: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType != UsageEvents.Event.ACTIVITY_RESUMED) continue
            val pkg = event.packageName ?: continue
            if (shouldIgnore(pkg, event.className)) continue
            if (event.timeStamp >= latestTime) {
                latestTime = event.timeStamp
                latestPkg = pkg
            }
        }
        return latestPkg
    }

    private fun pollNow() {
        val manager = usageStatsManager ?: return
        if (!UsageAccessPermissionPage.hasPermission(appContext)) return

        val now = System.currentTimeMillis()
        val start = if (lastQueryTime <= 0L) now - INITIAL_LOOKBACK_MS else lastQueryTime
        if (now <= start) return

        refreshIgnoredPackages(force = false)

        val events = runCatching { manager.queryEvents(start, now) }.getOrNull() ?: return
        val event = UsageEvents.Event()
        var latestEventTime = 0L
        var latestPkg: String? = null

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.timeStamp > latestEventTime) {
                latestEventTime = event.timeStamp
            }
            if (event.eventType != UsageEvents.Event.ACTIVITY_RESUMED) continue
            val pkg = event.packageName ?: continue
            val cls = event.className
            if (shouldIgnore(pkg, cls)) continue
            latestPkg = pkg
        }

        // 仅在真正读到事件时推进游标，避免无新事件期间把查询窗口推空或漏掉临界事件
        if (latestEventTime > 0L) {
            lastQueryTime = (latestEventTime + 1L).coerceAtMost(now)
        } else if (now - start > MAX_IDLE_WINDOW_MS) {
            lastQueryTime = now - INITIAL_LOOKBACK_MS
        }

        // 没有出现有效的新前台应用时保留上一次包名，绝不误判为退出规则应用
        val candidate = latestPkg ?: return
        if (candidate == lastReportedPackage) return
        lastReportedPackage = candidate
        onAppChanged(candidate)
    }

    private fun shouldIgnore(packageName: String, className: String?): Boolean {
        if (packageName in ignoredPackages) return true
        // 忽略本应用自己（包括透明快捷方式中转页、磁贴菜单和主界面）：
        // 用户在横屏 B 站里临时打开本应用看设置再返回时，不会引发「横→竖→横」的反复闪烁；
        // 主界面里的开关与方向按钮会直接通过 RotationService 主动更新状态。
        if (packageName == appContext.packageName) return true
        // 兜底过滤常见临时弹窗类名
        if (className != null && (
                className.contains("GrantPermissionsActivity") ||
                    className.contains("ResolverActivity") ||
                    className.contains("ChooserActivity")
                )
        ) {
            return true
        }
        return false
    }

    private fun refreshIgnoredPackages(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastImeRefreshAt < IME_REFRESH_INTERVAL_MS) return
        lastImeRefreshAt = now

        val set = HashSet<String>(BASE_IGNORED_PACKAGES)
        // 读取当前默认输入法包名
        val defaultIme = runCatching {
            Settings.Secure.getString(appContext.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        }.getOrNull()
        defaultIme?.substringBefore('/')?.takeIf { it.isNotBlank() }?.let { set.add(it) }

        // 读取所有已启用输入法包名，防止切输入法或弹出键盘时误切方向
        runCatching {
            val imm = appContext.getSystemService(InputMethodManager::class.java)
            imm?.enabledInputMethodList?.forEach { info ->
                info.packageName?.takeIf { it.isNotBlank() }?.let { set.add(it) }
            }
        }
        ignoredPackages = set
    }

    private companion object {
        /** 轮询间隔（毫秒）。 */
        const val POLL_INTERVAL_MS = 650L

        /** 首次启动监听时的回看时间窗，尽量覆盖启动前的当前前台应用。 */
        const val INITIAL_LOOKBACK_MS = 60_000L

        /** 长时间无事件时限制回看窗口上限，减少 queryEvents 扫描开销。 */
        const val MAX_IDLE_WINDOW_MS = 300_000L

        /** 从暂停恢复时现查前台应用的回看窗口：要跨过在本应用里停留的那几秒到几分钟。 */
        const val READ_LOOKBACK_MS = 600_000L

        /** 定期刷新输入法列表的间隔。 */
        const val IME_REFRESH_INTERVAL_MS = 30_000L

        /** 常见的系统临时界面与权限弹窗包名。 */
        val BASE_IGNORED_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.miui.securitycenter",
            "com.lbe.security.miui"
        )
    }
}
