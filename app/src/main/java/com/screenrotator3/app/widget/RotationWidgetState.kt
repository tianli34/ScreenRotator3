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
import com.screenrotator3.app.ThemeMode
import com.screenrotator3.app.ThemePrefs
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

    /** 当前处于存活组合中的 1×1 小部件会话数量（用于避免对存活会话做冗余 widget.update 重推 RemoteViews）。 */
    private val activeTinySessions = java.util.concurrent.atomic.AtomicInteger(0)

    /** 最近一次 active 翻转前的状态与时间（用于 1×1 组合恰在点击后被 Glance 重建时补上首轮过渡）。 */
    @Volatile
    private var lastTinySwitchFrom: Boolean? = null

    @Volatile
    private var lastTinySwitchAtMs: Long = 0L

    internal fun onTinySessionStarted() {
        val n = activeTinySessions.incrementAndGet()
        Log.d(TAG_LOG, "1x1 会话组合开始，存活计数=$n")
    }

    internal fun onTinySessionStopped() {
        val n = activeTinySessions.updateAndGet { current -> maxOf(0, current - 1) }
        Log.d(TAG_LOG, "1x1 会话组合结束，存活计数=$n")
    }

    internal fun hasActiveTinySession(): Boolean = activeTinySessions.get() > 0

    /** 若当前状态翻转发生在最近 3 秒内（用户点击开关引发的冷启动过渡），返回翻转前的 active 值，否则返回 null。 */
    internal fun recentTinySwitchFrom(currentActive: Boolean): Boolean? {
        val from = lastTinySwitchFrom ?: return null
        if (from == currentActive) return null
        val age = android.os.SystemClock.elapsedRealtime() - lastTinySwitchAtMs
        return if (age in 0..3_000L) from else null
    }

    private fun recordActiveSwitch(newState: RotationWidgetState) {
        val old = sharedState?.value ?: return
        if (old.active != newState.active) {
            lastTinySwitchFrom = old.active
            lastTinySwitchAtMs = android.os.SystemClock.elapsedRealtime()
        }
    }

    /** 持有监听器强引用：SharedPreferences 内部只弱引用监听器，交给进程级变量保存最稳妥。 */
    private var stateListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    /** 进程内共享的小部件外观风格；切换外观时已存活的小部件会话立即重组，不必等外部刷新。 */
    @Volatile
    private var sharedAppearanceFlow: MutableStateFlow<WidgetAppearance>? = null

    private var appearanceListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    fun observeAppearance(context: Context): StateFlow<WidgetAppearance> {
        sharedAppearanceFlow?.let { return it }
        synchronized(this) {
            sharedAppearanceFlow?.let { return it }
            val app = context.applicationContext
            val prefs = WidgetAppearancePrefs.observed(app)
            val flow = MutableStateFlow(WidgetAppearancePrefs.load(app))
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
                val next = WidgetAppearancePrefs.load(app)
                Log.d(TAG_LOG, "外观偏好回调 -> $next")
                flow.value = next
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            appearanceListener = listener
            sharedAppearanceFlow = flow
            return flow
        }
    }

    /** 进程内共享的「应用主题解析结果（深色为 true）」；仅默认主题外观使用，赛博两套外观不订阅它的变化效果。 */
    @Volatile
    private var sharedThemeDarkFlow: MutableStateFlow<Boolean>? = null

    private var themeListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    /**
     * 按应用外观偏好解析当前深浅：强制深色 / 强制浅色直接由 [ThemePrefs] 决定，
     * 跟随系统时读系统 uiMode 的夜间位。[context] 必须是原始 Context（不能是 `DisplayContext` 包装结果），
     * 否则包装后的 uiMode 已被偏好覆写，系统分支会读到旧值。
     */
    fun resolveIsDark(context: Context): Boolean =
        when (ThemePrefs.load(context)) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SYSTEM ->
                (context.applicationContext.resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
        }

    /**
     * 观察应用主题深浅（默认主题小部件的浅 / 深色板来源）：主题偏好变化时立刻推新值，
     * 存活中的默认主题会话随之重组换色，不必等下一次完整刷新。
     * 「跟随系统」下系统深浅变化不经本偏好文件，靠会话冷启动与 [notifyRefresh] 的同步写入追上。
     */
    fun observeAppTheme(context: Context): StateFlow<Boolean> {
        sharedThemeDarkFlow?.let { return it }
        synchronized(this) {
            sharedThemeDarkFlow?.let { return it }
            val app = context.applicationContext
            val prefs = ThemePrefs.observed(app)
            val flow = MutableStateFlow(resolveIsDark(app))
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
                val next = resolveIsDark(app)
                Log.d(TAG_LOG, "主题偏好回调 -> dark=$next")
                flow.value = next
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            themeListener = listener
            sharedThemeDarkFlow = flow
            return flow
        }
    }

    internal fun notifyRefresh(context: Context) {
        // 同步把最新偏好写入共享状态流：即使回调滞后或会话刚重建，下一次重组也能读到最新值
        val app = context.applicationContext
        val newState = read(app)
        recordActiveSwitch(newState)
        sharedState?.value = newState
        // 外观切换与方向状态一样走 notifyRefresh：同步写进共享流，保证存活中的会话立刻读到最新值
        sharedAppearanceFlow?.let { flow ->
            val next = WidgetAppearancePrefs.load(app)
            if (flow.value != next) {
                Log.d(TAG_LOG, "刷新信号更新外观 -> $next")
                flow.value = next
            }
        }
        // 应用主题深浅同理：默认主题小部件在App内切主题后立刻换色（回调可能滞后，先同步写共享流）
        sharedThemeDarkFlow?.let { flow ->
            val next = resolveIsDark(app)
            if (flow.value != next) {
                Log.d(TAG_LOG, "刷新信号更新主题深浅 -> dark=$next")
                flow.value = next
            }
        }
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
                val next = read(app)
                recordActiveSwitch(next)
                state.value = next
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

    /** 开关一次可能触发多处连续 requestUpdate（间隔百毫秒级），合并为一轮刷新避免重复推 RemoteViews。 */
    private const val DEBOUNCE_MS = 120L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 合并连续刷新请求：处理期间新到的请求只保留最新一个，由单一协程顺序消化。 */
    private val requests = Channel<Context>(Channel.CONFLATED)

    init {
        scope.launch {
            for (context in requests) {
                val appContext = context
                delay(DEBOUNCE_MS)
                while (requests.tryReceive().isSuccess) {
                    // 清空防抖窗口内积压的重复请求
                }
                refreshAll(appContext)
                delay(SETTLE_DELAY_MS)
                while (requests.tryReceive().isSuccess) {
                    // 尾随补刷已包含最新状态，其前积压的同批次请求一并消化，避免连续重刷
                }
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
        val tinyAlive = RotationWidgetRepository.hasActiveTinySession()
        Log.d(TAG, "refreshAll 开始，1x1 存活会话标记=$tinyAlive")
        WidgetCatalog.entries.forEach { entry ->
            // 存活的 1×1 会话已通过 sharedState 与 refreshSignals 实时订阅状态/权限；再调 widget.update()
            // 会让 Glance 重推全量 RemoteViews 并重载 ImageView Drawable，打断 RenderThread 过渡/呼吸动画。
            if (entry.variant == WidgetVariant.TINY_1X1 && tinyAlive) return@forEach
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
