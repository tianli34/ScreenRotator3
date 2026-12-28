package com.screenrotator3.app.widget

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.glance.appwidget.updateAll
import com.screenrotator3.app.RotationMode
import com.screenrotator3.app.RotationPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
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
}

/** 请求刷新所有桌面小部件实例；不阻塞调用方（服务回调 / Activity 生命周期均可调用）。 */
object RotationWidgetUpdater {

    private const val TAG = "RotationWidget"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun requestUpdate(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            runCatching { RotationWidget().updateAll(appContext) }
                .onFailure { Log.w(TAG, "更新桌面小部件失败", it) }
        }
    }
}
