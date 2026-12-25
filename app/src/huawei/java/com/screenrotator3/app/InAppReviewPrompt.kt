package com.screenrotator3.app

import android.app.Activity

/**
 * 华为渠道没有应用内评价 API：自动评价提示为空实现。
 * 「给我们评分」按钮仍由 [openStoreRatingPage] 直接打开华为应用市场详情页。
 */
object InAppReviewPrompt {
    fun onMainScreenShown(activity: Activity) = Unit
    fun onScreenVisible(activity: Activity, canPrompt: () -> Boolean) = Unit
    fun onScreenHidden(activity: Activity) = Unit
}
