package com.screenrotator3.app.widget

import android.app.AppOpsManager
import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import android.util.Log
import androidx.glance.appwidget.updateAll
import com.screenrotator3.app.RotationMode
import com.screenrotator3.app.RotationPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/**
 * 桌面小部件观察到的屏幕方向状态。
 *
 * 与 App、通知栏控制条、快捷设置磁贴共用 [RotationPrefs] 这一份数据（唯一写入方是
 * [com.screenrotator3.app.RotationService]），不另建第二套状态源。
 *
 * [mode] 为「跟随系统」时表示没有锁定任何方向（小部件上显示为「关闭」）；
 * [paused] 是应用的全局暂停：方向交还系统但仍保留上次选择，小部件按未锁定呈现。
 */
data class RotationWidgetState(
    val mode: RotationMode = RotationMode.AUTO,
    val lastActive: RotationMode = RotationMode.LANDSCAPE,
    val paused: Boolean = false,
) {
    /** 此刻是否真的在强制某个方向（跟随系统 / 全局暂停时为 false）。 */
    val active: Boolean get() = !paused && mode != RotationMode.AUTO
}

object RotationWidgetRepository {

    /**
     * 进程内刷新信号：`provideGlance` 里的会话会因持续订阅状态流而常驻，`updateAll()` 不一定重新执行
     * `provideGlance`，因此由 [RotationWidgetUpdater.requestUpdate] 主动推一次信号，让已存活的会话重新读取
     * 依赖外部状态的数据（如悬浮窗权限）。
     */
    private val refreshSignals = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    internal fun notifyRefresh() {
        refreshSignals.tryEmit(Unit)
    }

    fun read(context: Context): RotationWidgetState {
        val app = context.applicationContext
        return RotationWidgetState(
            mode = RotationPrefs.load(app),
            lastActive = RotationPrefs.loadLastActive(app),
            paused = RotationPrefs.loadPaused(app),
        )
    }

    /**
     * 观察状态变化：同一进程内 App / 通知栏 / 悬浮球 / 磁贴改动偏好时立即发出新值，
     * 供 Glance 会话存活期间 `collectAsState` 订阅。进程被杀或会话结束后的刷新
     * 仍由服务端的 [RotationWidgetUpdater.requestUpdate] 主动触发。
     */
    fun observe(context: Context): Flow<RotationWidgetState> = callbackFlow {
        val app = context.applicationContext
        val prefs: SharedPreferences = RotationPrefs.observed(app)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            trySend(read(app))
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(read(app))
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    /**
     * 观察悬浮窗权限（SYSTEM_ALERT_WINDOW）变化：AppOps 监听器负责用户去系统设置授权/撤销后的即时刷新，
     * [refreshSignals] 兜底（App onResume、服务状态变化时由 [RotationWidgetUpdater.requestUpdate] 触发；
     * 部分 ROM 的 AppOps 回调不可靠，但 `Settings.canDrawOverlays` 的轮询读取总能拿到真实值）。
     */
    fun observeOverlayPermission(context: Context): Flow<Boolean> {
        val app = context.applicationContext
        val appOpsEvents = callbackFlow {
            val appOps = app.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
            if (appOps == null) {
                trySend(Settings.canDrawOverlays(app))
                awaitClose { }
                return@callbackFlow
            }
            val listener = AppOpsManager.OnOpChangedListener { _, _ ->
                trySend(Settings.canDrawOverlays(app))
            }
            appOps.startWatchingMode(
                AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                app.packageName,
                listener,
            )
            trySend(Settings.canDrawOverlays(app))
            awaitClose { appOps.stopWatchingMode(listener) }
        }
        return merge(
            appOpsEvents,
            refreshSignals.map { Settings.canDrawOverlays(app) },
        ).distinctUntilChanged()
    }
}

/** 请求刷新所有桌面小部件实例；不阻塞调用方（服务回调 / Activity 生命周期均可调用）。 */
object RotationWidgetUpdater {

    private const val TAG = "RotationWidget"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun requestUpdate(context: Context) {
        val appContext = context.applicationContext
        // 先唤醒存活中的小部件会话重新读取外部状态（权限），再触发一次常规更新
        RotationWidgetRepository.notifyRefresh()
        scope.launch {
            runCatching { RotationWidget().updateAll(appContext) }
                .onFailure { Log.w(TAG, "更新桌面小部件失败", it) }
        }
    }
}
