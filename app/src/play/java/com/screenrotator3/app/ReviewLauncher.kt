package com.screenrotator3.app

import android.app.Activity
import android.util.Log
import com.google.android.play.core.review.ReviewInfo
import com.google.android.play.core.review.ReviewManager
import com.google.android.play.core.review.ReviewManagerFactory

/**
 * Google Play 渠道的「给我们评分」：优先调 Play 应用内评价（In-App Review）。
 *
 * 流程：`requestReviewFlow()` 拿到 [ReviewInfo]，再 `launchReviewFlow()` 交给 Play 商店
 * 决定是否弹评价卡片（有频率配额，系统可能不弹，且不会告知是否已评价——这是 API 设计）。
 * 请求或拉起失败（非 Play 安装、Play 商店不可用、服务被裁剪等）时回退到打开 Play 商店
 * 详情页，保证用户点了「给我们评分」一定有响应。
 *
 * 这里用 Task 监听而不是 `review-ktx` 的协程封装：MainActivity 直接继承系统的
 * [Activity]，项目也没有引入协程依赖，Task 回调更贴合现有代码。
 */
object ReviewLauncher {
    private const val TAG = "ReviewLauncher"

    fun launch(activity: Activity) {
        val manager = try {
            ReviewManagerFactory.create(activity)
        } catch (e: Exception) {
            Log.w(TAG, "Play 评价服务不可用，回退到商店页", e)
            fallback(activity)
            return
        }
        manager.requestReviewFlow()
            .addOnSuccessListener { reviewInfo -> launchFlow(activity, manager, reviewInfo) }
            .addOnFailureListener { e ->
                Log.w(TAG, "请求应用内评价失败，回退到商店页", e)
                fallback(activity)
            }
    }

    private fun launchFlow(activity: Activity, manager: ReviewManager, reviewInfo: ReviewInfo) {
        manager.launchReviewFlow(activity, reviewInfo)
            .addOnSuccessListener {
                // 评价流程结束（用户评价与否由系统决定），无需再跳商店页
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "拉起应用内评价失败，回退到商店页", e)
                fallback(activity)
            }
    }

    private fun fallback(activity: Activity) {
        // 回退是异步到达的，界面可能已经关闭，避免对已销毁的 Activity 弹 Toast / 跳转
        if (activity.isFinishing || activity.isDestroyed) return
        openStoreRatingPage(activity)
    }
}
