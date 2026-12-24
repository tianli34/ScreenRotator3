package com.screenrotator3.app

import android.app.Activity
import android.util.Log
import android.widget.Toast
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.UpdateAvailability

/**
 * Google Play 渠道的「检查更新」：走 Play 应用内更新（In-App Update）。
 *
 * 点击「关于 → 检查更新」时查询 Play 是否有新版本：
 * - 有可用更新且允许即时更新 → 拉起 Play 的全屏即时更新流程，下载完由 Play 重启应用；
 * - 已是最新版本 → Toast 告知；
 * - 更新服务不可用 / 查询失败 / 拉起失败 → 退到 [openStoreListingPage] 打开 Play 商品页；
 * - 用户在更新界面主动取消 → 不做任何事。
 *
 * 只查询更新状态，应用本身仍不申请 INTERNET 权限（查询与下载都由 Play 商店 App 完成）。
 */
object UpdateChecker {
    private const val TAG = "UpdateChecker"

    fun check(activity: Activity) {
        val manager = try {
            AppUpdateManagerFactory.create(activity)
        } catch (e: Exception) {
            Log.w(TAG, "Play 更新服务不可用，改为打开应用商店页", e)
            openStoreListingPage(activity, R.string.update_store_not_found)
            return
        }
        manager.appUpdateInfo
            .addOnSuccessListener { info ->
                if (activity.isFinishing || activity.isDestroyed) return@addOnSuccessListener
                onUpdateInfo(activity, manager, info)
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "查询 Play 更新信息失败，改为打开应用商店页", e)
                if (!activity.isFinishing && !activity.isDestroyed) {
                    openStoreListingPage(activity, R.string.update_store_not_found)
                }
            }
    }

    private fun onUpdateInfo(
        activity: Activity,
        manager: AppUpdateManager,
        info: AppUpdateInfo
    ) {
        val options = AppUpdateOptions.defaultOptions(AppUpdateType.IMMEDIATE)
        val availability = info.updateAvailability()
        val canStart = availability == UpdateAvailability.UPDATE_AVAILABLE ||
            availability == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS
        if (!canStart) {
            if (availability == UpdateAvailability.UPDATE_NOT_AVAILABLE) {
                Toast.makeText(activity, R.string.update_check_up_to_date, Toast.LENGTH_SHORT).show()
            } else {
                // 状态未知：交给商店页，保证点击有明确反馈
                openStoreListingPage(activity, R.string.update_store_not_found)
            }
            return
        }
        if (!info.isUpdateTypeAllowed(options)) {
            // 当前状态不允许即时更新：由商店页提供更新按钮
            openStoreListingPage(activity, R.string.update_store_not_found)
            return
        }
        manager.startUpdateFlow(info, activity, options)
            .addOnSuccessListener { result ->
                when (result) {
                    // 即时更新流程已启动 / 用户主动取消：交由 Play 界面继续，无需额外提示
                    Activity.RESULT_OK, Activity.RESULT_CANCELED -> Unit
                    // RESULT_IN_APP_UPDATE_FAILED 或未知结果：退到商店页
                    else -> openStoreListingPage(activity, R.string.update_store_not_found)
                }
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "拉起 Play 应用内更新失败，改为打开应用商店页", e)
                if (!activity.isFinishing && !activity.isDestroyed) {
                    openStoreListingPage(activity, R.string.update_store_not_found)
                }
            }
    }
}
