package com.screenrotator3.app

import android.app.Activity

/**
 * 应用宝渠道的「给我们评分」：应用宝没有接入应用内评价 API，直接打开
 * 应用宝详情页（由 [openStoreRatingPage] 按 `rate_store_*` 资源定位商店）。
 */
object ReviewLauncher {
    fun launch(activity: Activity) {
        openStoreRatingPage(activity)
    }
}
