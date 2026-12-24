package com.screenrotator3.app

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.android.play.core.review.ReviewManagerFactory

/**
 * Google Play 渠道的「使用 5 次后」自动应用内评价（In-App Review）。
 *
 * 与「关于 → 给我们评分」按钮互不干扰：按钮始终直接跳商店详情页（保证点击有反馈），
 * 这里只在用户第 5 次打开主界面后尝试一次评价流程，由 Play 商店决定是否弹卡片。
 * 只请求一次（记在独立 SharedPreferences），不管系统弹没弹、成功与否都不再重试，
 * 避免反复请求消耗配额或打扰用户。华为、应用宝渠道没有该 API，对应源集里是空实现。
 */
object InAppReviewPrompt {
    private const val TAG = "InAppReviewPrompt"
    private const val FILE = "in_app_review"
    private const val KEY_LAUNCH_COUNT = "launch_count"
    private const val KEY_REQUESTED = "requested"

    /** 第几次打开主界面后触发（仅触发一次）。 */
    private const val THRESHOLD = 5

    /** 等首屏入场动画（约 0.6s）放完、界面稳定后再请求评价卡片。 */
    private const val PROMPT_DELAY_MS = 1200L

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * 每次新打开主界面时调用（隐私门禁已通过、非重建的启动）：
     * 累加使用次数；达到第 [THRESHOLD] 次且从未请求过时，延迟后请求应用内评价。
     *
     * [canPrompt] 在延迟结束后再判断，用来确认此刻没有打开菜单/弹窗；
     * 条件不满足就留到下次启动再试，不消耗唯一一次请求机会。
     */
    fun onMainScreenShown(activity: Activity, canPrompt: () -> Boolean) {
        val prefs = activity.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_REQUESTED, false)) return
        val count = prefs.getInt(KEY_LAUNCH_COUNT, 0) + 1
        prefs.edit().putInt(KEY_LAUNCH_COUNT, count).apply()
        if (count < THRESHOLD) return

        mainHandler.postDelayed({
            if (prefs.getBoolean(KEY_REQUESTED, false)) return@postDelayed
            if (activity.isFinishing || activity.isDestroyed) return@postDelayed
            if (!canPrompt()) return@postDelayed
            // 真正发起请求前落标记：不管系统最终弹不弹，都只尝试这一次
            prefs.edit().putBoolean(KEY_REQUESTED, true).apply()
            requestReview(activity)
        }, PROMPT_DELAY_MS)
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
