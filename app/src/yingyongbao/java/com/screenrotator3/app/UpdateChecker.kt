package com.screenrotator3.app

import android.app.Activity

/**
 * 应用宝渠道没有 Google Play 应用内更新 API：点「检查更新」直接打开应用宝里
 * 本应用的详情页，由商店提供更新按钮（见 [openStoreListingPage]）。
 */
object UpdateChecker {
    fun check(activity: Activity) =
        openStoreListingPage(activity, R.string.update_store_not_found)
}
