package com.screenrotator3.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/**
 * 打开当前渠道应用商店里本应用的详情页，让用户直接评分。
 *
 * 依次尝试：① 渠道专属商店（由各 flavor 的 `rate_store_*` 资源指定 scheme 与包名，
 * 限定包名可避免多商店设备弹出选择器）；② 通用 `market://details?id=` 交给系统
 * 默认市场；③ 商店网页（华为无包名直达网页，资源为空时跳过）；都失败才提示手动
 * 去应用商店搜索。应用不申请 INTERNET 权限，跳转只拉起外部商店或浏览器完成。
 *
 * 作为「给我们评分」的公共回退入口：Google Play 渠道先尝试应用内评价
 * （见 play 源集的 [ReviewLauncher]），不可用或失败时落回这里；
 * 华为 / 应用宝渠道没有应用内评价 API，直接走这里。
 */
internal fun openStoreRatingPage(activity: Activity) {
    val pkg = activity.packageName
    val storePackage = activity.getString(R.string.rate_store_package)
    val storeUri = activity.getString(R.string.rate_store_uri, pkg)
    val webUrl = activity.getString(R.string.rate_store_web_url, pkg)

    val candidates = buildList {
        add(Intent(Intent.ACTION_VIEW, Uri.parse(storeUri)).setPackage(storePackage))
        add(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")))
        if (webUrl.isNotEmpty()) {
            add(Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)))
        }
    }
    for (intent in candidates) {
        try {
            activity.startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
            // 该商店 / 浏览器未安装，换下一种方式
        } catch (_: SecurityException) {
            // 商店被禁用或不可见，换下一种方式
        }
    }
    Toast.makeText(
        activity,
        activity.getString(
            R.string.rate_store_not_found,
            activity.getString(R.string.app_name)
        ),
        Toast.LENGTH_LONG
    ).show()
}
