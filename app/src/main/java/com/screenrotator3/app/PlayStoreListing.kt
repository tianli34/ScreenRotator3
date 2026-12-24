package com.screenrotator3.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/**
 * 打开 Google Play 里本应用的详情页。
 *
 * 与「给我们评分」不同，这里固定指向 Play 渠道（不随当前构建渠道的 `rate_store_*` 资源变化）：
 * 先限定包名拉起 Play 商店（避免多商店设备弹出选择器），未安装 Play 时退到 play.google.com
 * 网页，都失败再 Toast 提示。应用不申请 INTERNET 权限，页面加载完全由外部 Play 商店或浏览器完成。
 *
 * 作为「检查更新」的兜底：Play 渠道在应用内更新不可用、流程失败或渠道没有 Play 更新 API 时
 * （华为 / 应用宝）都跳到这里，由 Play 商品页提供更新按钮。
 */
internal fun openPlayStoreListing(activity: Activity) {
    val pkg = activity.packageName
    val storePackage = activity.getString(R.string.update_store_package)
    val storeUri = activity.getString(R.string.update_store_uri, pkg)
    val webUrl = activity.getString(R.string.update_store_web_url, pkg)

    val candidates = listOf(
        Intent(Intent.ACTION_VIEW, Uri.parse(storeUri)).setPackage(storePackage),
        Intent(Intent.ACTION_VIEW, Uri.parse(webUrl))
    )
    for (intent in candidates) {
        try {
            activity.startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
            // Play 商店 / 浏览器未安装，换下一种方式
        } catch (_: SecurityException) {
            // 商店被禁用或不可见，换下一种方式
        }
    }
    Toast.makeText(
        activity,
        activity.getString(
            R.string.update_store_not_found,
            activity.getString(R.string.app_name)
        ),
        Toast.LENGTH_LONG
    ).show()
}
