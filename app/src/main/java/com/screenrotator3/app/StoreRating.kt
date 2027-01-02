package com.screenrotator3.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/**
 * 打开当前渠道应用商店里本应用的详情页。
 *
 * 依次尝试：① 渠道专属商店（由各 flavor 的 `rate_store_*` 资源指定 scheme 与包名，
 * 限定包名可避免多商店设备弹出选择器）；② 通用 `market://details?id=` 交给系统
 * 默认市场；③ 商店网页（华为无包名直达网页，资源为空时跳过）；打开成功返回 true，
 * 全部失败返回 false，由调用方决定提示方式（不在这里弹 Toast）。应用不申请 INTERNET
 * 权限，跳转只拉起外部商店或浏览器完成。
 *
 * 同时作为「关于」弹窗「给我们评分」与「检查更新」的商店跳转实现：
 * 评分失败时 [openStoreRatingPage] 弹 Toast；检查更新失败时由 [UpdateChecker] 回传文案，
 * 在「检查更新」同一行显示，不弹 Toast。
 */
internal fun openStoreListingPage(activity: Activity): Boolean {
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
            return true
        } catch (_: ActivityNotFoundException) {
            // 该商店 / 浏览器未安装，换下一种方式
        } catch (_: SecurityException) {
            // 商店被禁用或不可见，换下一种方式
        }
    }
    return false
}

/**
 * 「关于 → 给我们评分」：打开当前渠道商店详情页。
 * 与检查更新不同，评分按钮失败时仍用 Toast 告知可搜索应用名。
 */
internal fun openStoreRatingPage(activity: Activity) {
    if (openStoreListingPage(activity)) return
    Toast.makeText(
        activity,
        activity.getString(R.string.rate_store_not_found, activity.getString(R.string.app_name)),
        Toast.LENGTH_LONG
    ).show()
}

/**
 * 「检查更新」打开当前渠道商店详情页：打开成功通知关于弹窗复位「检查中」状态（[onBeforeExternal]，
 * 不收起关于弹窗，返回应用后弹窗仍在）；
 * 打不开商店时把「未找到应用商店」文案回传给关于弹窗在同一行显示（[onResult]），不弹 Toast。
 */
internal fun openStoreListingForUpdate(
    activity: Activity,
    onResult: (String) -> Unit,
    onBeforeExternal: () -> Unit
) {
    if (openStoreListingPage(activity)) {
        onBeforeExternal()
    } else {
        onResult(
            activity.getString(
                R.string.update_store_not_found,
                activity.getString(R.string.app_name)
            )
        )
    }
}
