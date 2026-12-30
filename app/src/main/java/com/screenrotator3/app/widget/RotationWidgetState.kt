package com.screenrotator3.app.widget

import android.app.AppOpsManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import android.util.Log
import androidx.glance.appwidget.AppWidgetId
import com.screenrotator3.app.BuildConfig
import com.screenrotator3.app.RotationMode
import com.screenrotator3.app.RotationPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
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

/** 1×1 电源符号的两种一次性过渡：点亮（关 → 开）与熄灭（开 → 关）。 */
enum class WidgetTogglePhase {
    IGNITE,
    RELEASE,
}

/**
 * 「刚刚切换过开 / 关」这件事，只在切换后的一小段时间里成立。
 *
 * 1×1 小部件的过渡不是持续动画：切换后的第一次渲染里，ViewFlipper 就地翻一页播完
 * 点亮 / 熄灭的 in、out Animation（0.32~0.38s），800ms 后的兜底刷新再换成稳态外观
 * （呼吸 / 静置）。这两次渲染由 [RotationWidgetUpdater.requestUpdate] 现成提供，
 * 这里只需要回答「切换是不是刚发生」—— 不必为了动画额外增加任何高频刷新。
 *
 * 判断依据是 [RotationPrefs] 在状态**真的翻转**时写下的时间戳：
 * 进程刚被拉起（甚至服务是由这次点击才启动的）也能读到，不会漏掉第一下动画。
 */
object WidgetTogglePulse {

    /**
     * 窗口只需覆盖「点击 → 第一次渲染」这段延迟（实测几十到两百毫秒），留一点余量即可；
     * 同时必须明显短于 800ms 的兜底刷新 —— 否则兜底那次会把已经播完的过渡再播一遍。
     */
    private const val IGNITE_WINDOW_MS = 460L
    private const val RELEASE_WINDOW_MS = 420L

    /** 此刻该播哪段过渡；窗口之外（或系统时间被调过）返回 null，直接用稳态外观。 */
    fun phase(context: Context, active: Boolean): WidgetTogglePhase? {
        val stamp = RotationPrefs.loadToggleStamp(context)
        val age = System.currentTimeMillis() - stamp
        if (stamp <= 0L || age < 0L) return null
        return when {
            active && age <= IGNITE_WINDOW_MS -> WidgetTogglePhase.IGNITE
            !active && age <= RELEASE_WINDOW_MS -> WidgetTogglePhase.RELEASE
            else -> null
        }
    }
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

    /** 进程内共享的方向状态；所有 Glance 会话观察同一份最新值，新会话也能立刻拿到当前状态。 */
    @Volatile
    private var sharedState: MutableStateFlow<RotationWidgetState>? = null

    /** 持有监听器强引用：SharedPreferences 内部只弱引用监听器，交给进程级变量保存最稳妥。 */
    private var stateListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    internal fun notifyRefresh(context: Context) {
        // 同步把最新偏好写入共享状态流：即使回调滞后或会话刚重建，下一次重组也能读到最新值
        val app = context.applicationContext
        sharedState?.value = read(app)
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
     * 观察状态变化：同一进程内 App / 通知栏 / 悬浮球 / 磁贴改动偏好时立即更新共享状态流，
     * 供 Glance 会话存活期间 `collectAsState` 订阅。进程被杀或会话刚重建时，由服务端的
     * [RotationWidgetUpdater.requestUpdate] 主动推刷新。
     */
    fun observe(context: Context): StateFlow<RotationWidgetState> {
        sharedState?.let { return it }
        synchronized(this) {
            sharedState?.let { return it }
            val app = context.applicationContext
            val prefs: SharedPreferences = RotationPrefs.observed(app)
            val state = MutableStateFlow(read(app))
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
                state.value = read(app)
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            stateListener = listener
            sharedState = state
            return state
        }
    }

    private const val TAG_LOG = "RotationWidget"

    /** 权限轮询兜底间隔：只在有小部件会话订阅时运行。 */
    private const val PERMISSION_POLL_MS = 3_000L

    private val permissionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var sharedPermissionFlow: Flow<Boolean>? = null

    /**
     * 观察悬浮窗权限（SYSTEM_ALERT_WINDOW）变化：
     * 1. AppOps 监听器负责用户在系统设置里授权/撤销后的即时刷新；
     * 2. [refreshSignals] 覆盖 App onResume、服务状态变化（[RotationWidgetUpdater.requestUpdate]）；
     * 3. 低频轮询兜底：实测 HyperOS 上 `appops set` 改变授权时 OnOpChangedListener 经常收不到回调，
     *    只靠回调小部件会一直停在旧状态，直到用户下次打开 App 才刷新。
     *
     * 返回进程内共享、按订阅计数启停的 StateFlow：Glance 会为每个响应式尺寸各组合一次，
     * 若让每个尺寸各自订阅，AppOps 监听器与轮询都会重复 5 份。
     */
    fun observeOverlayPermission(context: Context): Flow<Boolean> {
        sharedPermissionFlow?.let { return it }
        synchronized(this) {
            sharedPermissionFlow?.let { return it }
            val app = context.applicationContext
            val appOpsEvents = callbackFlow {
                val appOps = app.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                if (appOps == null) {
                    awaitClose { }
                    return@callbackFlow
                }
                val listener = AppOpsManager.OnOpChangedListener { _, _ ->
                    val granted = Settings.canDrawOverlays(app)
                    Log.d(TAG_LOG, "AppOps 回调 → canDrawOverlays=$granted")
                    trySend(granted)
                }
                appOps.startWatchingMode(
                    AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                    app.packageName,
                    listener,
                )
                awaitClose { appOps.stopWatchingMode(listener) }
            }
            val polls = flow {
                while (true) {
                    emit(Settings.canDrawOverlays(app))
                    delay(PERMISSION_POLL_MS)
                }
            }
            val shared = merge(
                appOpsEvents,
                refreshSignals.map { Settings.canDrawOverlays(app) },
                polls,
            )
                .distinctUntilChanged()
                .stateIn(
                    permissionScope,
                    SharingStarted.WhileSubscribed(5_000),
                    Settings.canDrawOverlays(app),
                )
            sharedPermissionFlow = shared
            return shared
        }
    }
}

/** 请求刷新所有桌面小部件实例；不阻塞调用方（服务回调 / Activity 生命周期均可调用）。 */
object RotationWidgetUpdater {

    private const val TAG = "RotationWidget"

    /**
     * 尾随刷新延迟：首次刷新紧跟在状态变更之后，可能正好落在屏幕旋转过渡或 Glance 上一次
     * 发布尚未结束时（真机复现过桌面小部件停留在旧方向），等过渡结束后再以最新状态补刷一次。
     */
    private const val SETTLE_DELAY_MS = 800L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 合并连续刷新请求：处理期间新到的请求只保留最新一个，由单一协程顺序消化。 */
    private val requests = Channel<Context>(Channel.CONFLATED)

    init {
        scope.launch {
            for (context in requests) {
                val appContext = context
                refreshAll(appContext)
                delay(SETTLE_DELAY_MS)
                refreshAll(appContext)
            }
        }
    }

    fun requestUpdate(context: Context) {
        // 小部件功能被屏蔽时不触发任何刷新（Receiver 均已禁用，没有实例可更新）
        if (!BuildConfig.WIDGETS_ENABLED) return
        val appContext = context.applicationContext
        // 先同步更新共享状态并唤醒存活中的小部件会话重新读取外部状态（权限），再排队刷新
        RotationWidgetRepository.notifyRefresh(appContext)
        requests.trySend(appContext)
    }

    private suspend fun refreshAll(appContext: Context) {
        RotationWidgetRepository.notifyRefresh(appContext)
        val appWidgetManager = AppWidgetManager.getInstance(appContext)
        // 五个固定尺寸对应五个不同的 Receiver：逐个按 ComponentName 取实例并 update，
        // 避免 Glance updateAll 只按单一 provider 查找而漏掉其它尺寸的桌面实例。
        WidgetCatalog.entries.forEach { entry ->
            runCatching {
                val widget = RotationWidget(entry.variant)
                val ids = appWidgetManager.getAppWidgetIds(
                    ComponentName(appContext, entry.receiverClass)
                )
                ids.forEach { appWidgetId ->
                    widget.update(appContext, AppWidgetId(appWidgetId))
                }
            }.onFailure { Log.w(TAG, "更新桌面小部件失败: ${entry.variant}", it) }
        }
    }
}
