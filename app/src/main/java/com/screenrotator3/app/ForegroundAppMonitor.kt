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
import android.util.Log
import android.view.inputmethod.InputMethodManager
import androidx.core.content.ContextCompat

/**
 * 基于 [UsageStatsManager] 的前台应用切换监听器。
 *
 * 设计要点：
 * - 轮询间隔 650ms，只在亮屏期间运行，息屏时自动暂停以节省电量；
 * - 使用 `ACTIVITY_RESUMED` 增量查询（本项目 minSdk=31），没有新事件时保持上次包名，不误恢复方向；
 * - 过滤输入法、系统界面（通知栏/音量条/锁屏）、权限弹窗以及本应用的透明中转页，减少误判；
 * - 对桌面（HOME）应用的 `ACTIVITY_RESUMED` 做二次确认：全面屏手势上滑悬停或取消时，
 *   系统（如 HyperOS / Quickstep）会在当前应用未暂停、未停止的情况下提前发送桌面 RESUMED；
 *   只有当前应用真正发出 `ACTIVITY_PAUSED` / `ACTIVITY_STOPPED` 后，才确认已离开当前应用；
 * - 同一包名重复触发（如屏幕旋转导致 Activity 重建）自动去重，避免反复翻转。
 */
class ForegroundAppMonitor(
    context: Context,
    private val onAppChanged: (String, Boolean) -> Unit
) {
    private val appContext = context.applicationContext
    private val usageStatsManager = appContext.getSystemService(UsageStatsManager::class.java)
    private val powerManager = appContext.getSystemService(PowerManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val tracker = ForegroundAppTracker()

    private var running = false
    private var receiverRegistered = false
    private var lastQueryTime = 0L
    private var lastReportedPackage: String? = null
    /**
     * 本应用（主界面 / 规则页 / 磁贴选择窗 / 快捷方式中转页）刚出现在前台。
     *
     * 本应用自己的包名被忽略、不参与前台判定，但这会导致「从本应用回到进入前那个应用
     * （包括桌面）」被去重逻辑吞掉：tracker 里的 activePackage 与 [lastReportedPackage]
     * 都没变，于是不会回调 [onAppChanged]。若用户在本应用里改过全局方向 / 规则（会清空
     * 规则接管上下文），回到原应用后规则就再也补不回来。
     */
    private var selfInForeground = false

    /** 本应用之后首个回到前台的非忽略应用需要强制复评一次，即使它与上次上报的包名相同。 */
    private var returnedFromSelf = false
    private var ignoredPackages: Set<String> = emptySet()
    private var homeComponents: Set<String> = emptySet()
    private var homePackages: Set<String> = emptySet()
    private var lastEnvRefreshAt = 0L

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
        selfInForeground = false
        returnedFromSelf = false
        tracker.reset()
        refreshEnvironment(force = true)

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
        selfInForeground = false
        returnedFromSelf = false
        tracker.reset()
        if (receiverRegistered) {
            runCatching { appContext.unregisterReceiver(screenReceiver) }
            receiverRegistered = false
        }
    }

    /** 当前真实前台是否为本应用自己的界面（主界面 / 规则页等）。 */
    fun isSelfInForeground(): Boolean = running && selfInForeground

    /** 重置最近一次上报的包名，使下一次规则刷新能重新评估当前前台应用。 */
    fun reevaluateNow() {
        if (!running) return
        if (selfInForeground) {
            // 用户正在本应用内改规则/恢复暂停：不拿进入本应用前的旧接管上下文去旋屏，
            // 保留 selfInForeground，离开本应用时由 returnedFromSelf 路径按最新规则重新接管
            Log.d(TAG, "reevaluateNow skip: self in foreground")
            return
        }
        Log.d(TAG, "reevaluateNow reset tracker")
        lastReportedPackage = null
        selfInForeground = false
        returnedFromSelf = false
        tracker.reset()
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
     * 同样使用 [ForegroundAppTracker] 过滤上滑手势触发的临时桌面 RESUMED。
     * 没有可识别的其它应用（例如最近只在用本应用）时返回 null，由调用方按已有接管上下文兜底。
     */
    fun readCurrentPackage(): String? {
        val manager = usageStatsManager ?: return null
        if (!UsageAccessPermissionPage.hasPermission(appContext)) return null
        val now = System.currentTimeMillis()
        refreshEnvironment(force = false)
        val events = runCatching { manager.queryEvents(now - READ_LOOKBACK_MS, now) }.getOrNull()
            ?: return null
        val event = UsageEvents.Event()
        val localTracker = ForegroundAppTracker()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            processEvent(localTracker, event, trackSelfReturn = false)
        }
        return localTracker.activePackage
    }

    private fun pollNow() {
        val manager = usageStatsManager ?: return
        if (!UsageAccessPermissionPage.hasPermission(appContext)) return

        val now = System.currentTimeMillis()
        val start = if (lastQueryTime <= 0L) now - INITIAL_LOOKBACK_MS else lastQueryTime
        if (now <= start) return

        refreshEnvironment(force = false)

        val events = runCatching { manager.queryEvents(start, now) }.getOrNull() ?: return
        val event = UsageEvents.Event()
        var latestEventTime = 0L

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.timeStamp > latestEventTime) {
                latestEventTime = event.timeStamp
            }
            processEvent(tracker, event, trackSelfReturn = true)
        }

        // 仅在真正读到事件时推进游标，避免无新事件期间把查询窗口推空或漏掉临界事件
        if (latestEventTime > 0L) {
            lastQueryTime = (latestEventTime + 1L).coerceAtMost(now)
        } else if (now - start > MAX_IDLE_WINDOW_MS) {
            lastQueryTime = now - INITIAL_LOOKBACK_MS
        }

        // 没有出现有效的新前台应用时保留上一次包名，绝不误判为退出规则应用
        val candidate = tracker.activePackage
        if (candidate == null) {
            if (returnedFromSelf) {
                Log.d(TAG, "poll drop returnedFromSelf: candidate=null")
            }
            returnedFromSelf = false
            return
        }
        // 本应用之后首次回到的同一个应用（含桌面）也要复评：去重只针对「同一应用内重建」等噪音，
        // 不能吞掉「去本应用转一圈又回来」——期间用户可能已在主界面改过全局方向或规则
        val mustReevaluate = returnedFromSelf
        returnedFromSelf = false
        if (candidate == lastReportedPackage && !mustReevaluate) return
        Log.d(
            TAG,
            "poll report candidate=$candidate last=$lastReportedPackage mustReevaluate=$mustReevaluate " +
                "self=$selfInForeground pending=${tracker.pendingDebug()}"
        )
        lastReportedPackage = candidate
        // mustReevaluate 即「刚离开本应用回到该应用」：带出去供服务清掉上一次停留的手动覆盖，
        // 否则在那个应用（含桌面）里用通知栏/悬浮球/磁贴手选过方向后，经本应用中转再回来
        // 桌面规则会被当成「仍在手动覆盖停留期」而被跳过
        onAppChanged(candidate, mustReevaluate)
    }

    private fun processEvent(
        target: ForegroundAppTracker,
        event: UsageEvents.Event,
        trackSelfReturn: Boolean
    ) {
        val pkg = event.packageName ?: return
        val cls = event.className
        when (event.eventType) {
            UsageEvents.Event.ACTIVITY_RESUMED -> {
                // 本应用不参与前台判定，但要记住「用户正在本应用里」，供回到原应用时强制复评
                if (pkg == appContext.packageName) {
                    if (trackSelfReturn && !selfInForeground) {
                        selfInForeground = true
                        Log.d(TAG, "SELF RESUMED $cls -> selfInForeground=true")
                    }
                    return
                }
                if (shouldIgnore(pkg, cls)) return
                val fromSelf = trackSelfReturn && selfInForeground
                if (fromSelf) {
                    selfInForeground = false
                    returnedFromSelf = true
                }
                Log.d(
                    TAG,
                    "RESUMED $pkg/$cls home=${isHomeActivity(pkg, cls)} self=$selfInForeground " +
                        "fromSelf=$fromSelf active=${target.activePackage} left=${target.activeLeftDebug()} " +
                        "pending=${target.pendingDebug()}"
                )
                target.onResumed(pkg, cls, isHomeActivity(pkg, cls))
            }
            UsageEvents.Event.ACTIVITY_PAUSED,
            UsageEvents.Event.ACTIVITY_STOPPED -> {
                val pendingBefore = target.pendingDebug()
                val activeBefore = target.activePackage
                target.onPausedOrStopped(pkg, cls)
                if (pendingBefore != target.pendingDebug() || activeBefore != target.activePackage) {
                    Log.d(
                        TAG,
                        "PAUSED/STOPPED $pkg/$cls active=${target.activePackage} " +
                            "left=${target.activeLeftDebug()} pending=${target.pendingDebug()}"
                    )
                }
            }
        }
    }

    private fun isHomeActivity(packageName: String, className: String?): Boolean {
        if (className != null && "$packageName/$className" in homeComponents) return true
        return packageName in homePackages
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

    private fun refreshEnvironment(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastEnvRefreshAt < ENV_REFRESH_INTERVAL_MS) return
        lastEnvRefreshAt = now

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

        // 读取所有桌面（HOME）组件与包名，识别全面屏上滑手势期间提前触发的桌面 RESUMED
        val components = HashSet<String>()
        val packages = HashSet<String>()
        runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val matches = appContext.packageManager.queryIntentActivities(homeIntent, 0)
            for (info in matches) {
                val pkg = info.activityInfo?.packageName ?: continue
                val cls = info.activityInfo?.name ?: continue
                if (pkg in BASE_IGNORED_PACKAGES) continue
                components.add("$pkg/$cls")
                // 排除 FallbackHome（如 com.android.settings/.FallbackHome），避免把系统设置误判为桌面
                if (!cls.endsWith("FallbackHome")) {
                    packages.add(pkg)
                }
            }
        }
        homeComponents = components
        homePackages = packages
    }

    /**
     * 前台应用切换状态机。
     *
     * 全面屏手势导航从屏幕底部上滑（悬停预览或滑回取消）时，桌面会在当前应用尚未发出
     * `ACTIVITY_PAUSED` / `ACTIVITY_STOPPED` 的情况下提前收到 `ACTIVITY_RESUMED`；
     * 若直接按桌面切换处理，会导致应用方向立刻回弹，且取消手势后应用不再补发 RESUMED，
     * 方向会一直卡在默认方向。
     *
     * 因此当当前应用仍处于活跃态（未收到对应 Activity 的 PAUSED / STOPPED）时，
     * 桌面 RESUMED 仅记为待确认（[pendingHomePackage]）：
     * - 若桌面先 PAUSED / STOPPED，视为手势取消，保留当前应用不变；
     * - 若当前应用真正 PAUSED / STOPPED，再提交切换至桌面；
     * - 若期间出现其它非桌面应用的 RESUMED，则直接切换到新应用。
     */
    private class ForegroundAppTracker {
        var activePackage: String? = null
            private set
        private var activeClassName: String? = null
        private var activeLeft: Boolean = false
        private var pendingHomePackage: String? = null
        private var pendingHomeClassName: String? = null

        fun reset() {
            activePackage = null
            activeClassName = null
            activeLeft = false
            pendingHomePackage = null
            pendingHomeClassName = null
        }

        fun activeLeftDebug(): Boolean = activeLeft

        fun pendingDebug(): String? = pendingHomePackage

        fun onResumed(pkg: String, cls: String?, isHome: Boolean) {
            if (pkg == activePackage) {
                activeClassName = cls
                activeLeft = false
                clearPendingHome()
                return
            }
            if (isHome && activePackage != null && !activeLeft) {
                pendingHomePackage = pkg
                pendingHomeClassName = cls
                return
            }
            activePackage = pkg
            activeClassName = cls
            activeLeft = false
            clearPendingHome()
        }

        fun onPausedOrStopped(pkg: String, cls: String?) {
            val pendingPkg = pendingHomePackage
            if (pkg == pendingPkg && matchesActivity(cls, pendingHomeClassName)) {
                clearPendingHome()
                return
            }
            if (pkg == activePackage && matchesActivity(cls, activeClassName)) {
                if (pendingPkg != null) {
                    activePackage = pendingPkg
                    activeClassName = pendingHomeClassName
                    activeLeft = false
                    clearPendingHome()
                } else {
                    activeLeft = true
                }
            }
        }

        private fun clearPendingHome() {
            pendingHomePackage = null
            pendingHomeClassName = null
        }

        private fun matchesActivity(eventClass: String?, trackedClass: String?): Boolean =
            trackedClass == null || eventClass == null || eventClass == trackedClass
    }

    private companion object {
        const val TAG = "FgMonitor"

        /** 轮询间隔（毫秒）。 */
        const val POLL_INTERVAL_MS = 650L

        /** 首次启动监听时的回看时间窗，尽量覆盖启动前的当前前台应用。 */
        const val INITIAL_LOOKBACK_MS = 60_000L

        /** 长时间无事件时限制回看窗口上限，减少 queryEvents 扫描开销。 */
        const val MAX_IDLE_WINDOW_MS = 300_000L

        /** 从暂停恢复时现查前台应用的回看窗口：要跨过在本应用里停留的那几秒到几分钟。 */
        const val READ_LOOKBACK_MS = 600_000L

        /** 定期刷新输入法与桌面列表的间隔。 */
        const val ENV_REFRESH_INTERVAL_MS = 30_000L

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
