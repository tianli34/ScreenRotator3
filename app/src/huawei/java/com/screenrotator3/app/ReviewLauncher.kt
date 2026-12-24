package com.screenrotator3.app

import android.app.Activity

/**
 * 华为渠道的「给我们评分」：华为应用市场没有统一的应用内评价 API，直接打开
 * 应用市场详情页（由 [openStoreRatingPage] 按 `rate_store_*` 资源定位商店）。
 */
object ReviewLauncher {
    fun launch(activity: Activity) {
        openStoreRatingPage(activity)
    }
}
