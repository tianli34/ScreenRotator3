package com.screenrotator3.app

import android.app.Activity

/**
 * 应用宝渠道没有 Google Play 应用内更新 API：点「检查更新」直接打开 Play 商品页，
 * 由 Play 详情页提供更新按钮（见 [openPlayStoreListing]）。
 */
object UpdateChecker {
    fun check(activity: Activity) = openPlayStoreListing(activity)
}
