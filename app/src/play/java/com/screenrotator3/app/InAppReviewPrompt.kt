package com.screenrotator3.app

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.google.android.play.core.review.ReviewManagerFactory

/**
 * Google Play 渠道的「使用 5 次后再用满 5 分钟」自动应用内评价（In-App Review）。
 *
 * 与「关于 → 给我们评分」按钮互不干扰：按钮始终直接跳商店详情页（保证点击有反馈），
 * 这里只在第 [THRESHOLD_LAUNCHES] 次打开主界面之后、前台累计使用满
 * [REQUIRED_USE_MS]（5 分钟）时尝试一次评价流程，由 Play 商店决定是否弹卡片。
 * 启动次数与前台使用时长按版本独立累计：发现当前 versionName 与计数所属版本不同
 * （安装新版本）时清零重计，新版本必须重新满足「5 次打开 + 前台 5 分钟」。
 * 本地控制再加一层「每个版本只请求一次」：请求成功后记录 `requested_version`（versionName），
 * 同一版本内不管系统弹没弹、成功与否都不再重试，避免反复请求消耗配额或打扰用户。
 * 华为、应用宝渠道没有该 API，对应源集里是空实现。
 */
object InAppReviewPrompt {
    private const val TAG = "InAppReviewPrompt"
    private const val FILE = "in_app_review"
    private const val KEY_LAUNCH_COUNT = "launch_count"
    private const val KEY_USE_MS = "use_ms"

    /** 已请求过评价的版本（versionName）；等于当前版本则本版本不再请求。 */
    private const val KEY_REQUESTED_VERSION = "requested_version"

    /** 当前 [KEY_LAUNCH_COUNT] / [KEY_USE_MS] 计数所属的版本（versionName）；与当前版本不同则清零重计。 */
    private const val KEY_COUNTED_VERSION = "counted_version"

    /** 旧版的全局「已请求」布尔标记，仅用于升级迁移到 [KEY_REQUESTED_VERSION]。 */
    private const val KEY_REQUESTED_LEGACY = "requested"

    /** 第几次打开主界面后才开始计入使用时长。 */
    private const val THRESHOLD_LAUNCHES = 5

    /** 达到第 5 次之后，前台累计使用满 5 分钟才尝试请求评价卡片。 */
    private const val REQUIRED_USE_MS = 5 * 60 * 1000L

    /** 每次回到前台至少等首屏入场动画（约 0.6s）放完、界面稳定后再请求。 */
    private const val PROMPT_SETTLE_MS = 1200L

    /** 到点时菜单/系统弹窗正开着（或窗口还没拿到焦点）：过一会儿再看，不消耗唯一一次请求机会。 */
    private const val BUSY_RETRY_MS = 15_000L

    private val mainHandler = Handler(Looper.getMainLooper())

    private var activeActivity: Activity? = null
    private var activeCanPrompt: (() -> Boolean)? = null

    /** 本次前台区间开始时刻（elapsedRealtime）；0 表示不在前台。 */
    private var visibleSince = 0L

    private val triggerRunnable = Runnable { maybePrompt() }

    /**
     * 当前版本是否已经请求过评价（本地控制：每个版本只请求一次）。
     *
     * 用 versionName 定位版本（正式版即三段版本号；个人测试包带内部序号与分支哈希，
     * 每次安装视为该测试版本独立计数）。计数按版本独立：安装新版本后打开次数与使用时长
     * 清零重计，仍需重新满足门槛才能再请求一次。
     *
     * 旧版只写过布尔 `requested`：发现没有版本标记但旧标记为 true 时，迁移记成当前版本
     * 已请求，避免升级代码后在同一版本内再弹一次。
     */
    private fun isRequestedForCurrentVersion(prefs: SharedPreferences, activity: Activity): Boolean {
        val currentVersion = AppInfo.versionName(activity)
        val requestedVersion = prefs.getString(KEY_REQUESTED_VERSION, null)
        if (requestedVersion == null && prefs.getBoolean(KEY_REQUESTED_LEGACY, false)) {
            prefs.edit().putString(KEY_REQUESTED_VERSION, currentVersion).apply()
            return true
        }
        return requestedVersion == currentVersion
    }

    /**
     * 保证 [KEY_LAUNCH_COUNT] / [KEY_USE_MS] 只统计当前版本：版本变化（含旧版无计数版本记录）
     * 时清零并记下当前 versionName，让新版本重新累计「5 次打开 + 前台 5 分钟」。
     */
    private fun resetCountersIfVersionChanged(prefs: SharedPreferences, activity: Activity) {
        val currentVersion = AppInfo.versionName(activity)
        if (prefs.getString(KEY_COUNTED_VERSION, null) == currentVersion) return
        prefs.edit()
            .putString(KEY_COUNTED_VERSION, currentVersion)
            .putInt(KEY_LAUNCH_COUNT, 0)
            .putLong(KEY_USE_MS, 0L)
            .apply()
    }

    /**
     * 每次新打开主界面时调用（隐私门禁已通过、非重建的启动，旋转 / recreate 不计数）：
     * 累加启动次数，第 5 次起才允许开始累计使用时长。
     */
    fun onMainScreenShown(activity: Activity) {
        val prefs = activity.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        resetCountersIfVersionChanged(prefs, activity)
        if (isRequestedForCurrentVersion(prefs, activity)) return
        val count = prefs.getInt(KEY_LAUNCH_COUNT, 0) + 1
        prefs.edit().putInt(KEY_LAUNCH_COUNT, count).apply()
    }

    /**
     * 主界面回到前台（onResume，隐私门禁通过后）时调用：记录当前 Activity 与「此刻能否弹」
     * 的判断，并累计前台使用时长；满 5 分钟且界面空闲时请求评价。
     *
     * 计时跨 Activity 重建与前后台切换累计（已用时长存在 SharedPreferences），
     * 只有真正发起请求时才会写入 [KEY_REQUESTED_VERSION]，同一版本内不再重复请求。
     */
    fun onScreenVisible(activity: Activity, canPrompt: () -> Boolean) {
        val prefs = activity.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        resetCountersIfVersionChanged(prefs, activity)
        if (isRequestedForCurrentVersion(prefs, activity)) return
        if (prefs.getInt(KEY_LAUNCH_COUNT, 0) < THRESHOLD_LAUNCHES) return

        activeActivity = activity
        activeCanPrompt = canPrompt
        if (visibleSince == 0L) visibleSince = SystemClock.elapsedRealtime()
        scheduleCheck(activity)
    }

    /** 主界面离开前台（onPause）时调用：把这一段时间计入累计使用时长并撤掉待触发的检查。 */
    fun onScreenHidden(activity: Activity) {
        if (activeActivity !== activity) return
        mainHandler.removeCallbacks(triggerRunnable)
        val prefs = activity.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (!isRequestedForCurrentVersion(prefs, activity) &&
            prefs.getInt(KEY_LAUNCH_COUNT, 0) >= THRESHOLD_LAUNCHES &&
            visibleSince > 0L
        ) {
            val elapsed = (SystemClock.elapsedRealtime() - visibleSince).coerceAtLeast(0L)
            val total = (prefs.getLong(KEY_USE_MS, 0L) + elapsed).coerceAtMost(REQUIRED_USE_MS)
            prefs.edit().putLong(KEY_USE_MS, total).apply()
        }
        visibleSince = 0L
        activeActivity = null
        activeCanPrompt = null
    }

    /** 按「前台已用时长」计算距满 5 分钟还差多久，同时保证本次回到前台后界面已稳定。 */
    private fun scheduleCheck(activity: Activity) {
        mainHandler.removeCallbacks(triggerRunnable)
        if (visibleSince == 0L) return
        val prefs = activity.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val now = SystemClock.elapsedRealtime()
        val inThisSession = (now - visibleSince).coerceAtLeast(0L)
        val used = prefs.getLong(KEY_USE_MS, 0L) + inThisSession
        val remaining = (REQUIRED_USE_MS - used).coerceAtLeast(0L)
        val settleRemaining = (PROMPT_SETTLE_MS - inThisSession).coerceAtLeast(0L)
        mainHandler.postDelayed(triggerRunnable, maxOf(remaining, settleRemaining))
    }

    private fun maybePrompt() {
        val activity = activeActivity ?: return
        val canPrompt = activeCanPrompt ?: return
        if (visibleSince == 0L) return
        if (activity.isFinishing || activity.isDestroyed) return

        val prefs = activity.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (isRequestedForCurrentVersion(prefs, activity)) return

        val elapsed = (SystemClock.elapsedRealtime() - visibleSince).coerceAtLeast(0L)
        val used = prefs.getLong(KEY_USE_MS, 0L) + elapsed
        if (used < REQUIRED_USE_MS) {
            scheduleCheck(activity)
            return
        }
        if (!canPrompt()) {
            // 用户正在看菜单 / 弹窗或窗口还没焦点：稍后再试，不消耗请求机会
            mainHandler.postDelayed(triggerRunnable, BUSY_RETRY_MS)
            return
        }

        // 真正发起请求前落标记：不管系统最终弹不弹，都只尝试这一次；
        // 记录当前版本，本版本内不再请求，升级到新版本后可再请求一次。
        prefs.edit()
            .putString(KEY_REQUESTED_VERSION, AppInfo.versionName(activity))
            .putLong(KEY_USE_MS, REQUIRED_USE_MS)
            .apply()
        mainHandler.removeCallbacks(triggerRunnable)
        visibleSince = 0L
        activeActivity = null
        activeCanPrompt = null
        requestReview(activity)
    }

    private fun requestReview(activity: Activity) {
        val manager = try {
            ReviewManagerFactory.create(activity)
        } catch (e: Exception) {
            Log.w(TAG, "Play 评价服务不可用，跳过应用内评价", e)
            return
        }
        manager.requestReviewFlow()
            .addOnSuccessListener { reviewInfo ->
                manager.launchReviewFlow(activity, reviewInfo)
                    .addOnFailureListener { e -> Log.w(TAG, "拉起应用内评价失败", e) }
            }
            .addOnFailureListener { e -> Log.w(TAG, "请求应用内评价失败", e) }
    }
}
