package com.screenrotator3.app

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.Log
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
 * - 有可用更新且允许即时更新 → 拉起 Play 的全屏即时更新流程（[onBeforeExternal] 只复位弹窗的检查状态，不收起关于弹窗）；
 * - 已是最新版本 → 通过 [onResult] 回传文案，在「检查更新」同一行显示，不弹 Toast；
 * - 更新服务不可用 / 查询失败 / 拉起失败 → 退到当前渠道商店详情页（[onBeforeExternal] 同样只复位检查状态，保留关于弹窗）；
 *   连商店页也打不开时同样通过 [onResult] 在同行显示提示，不弹 Toast；
 * - 查询超时（[QUERY_TIMEOUT_MS] 内无回调）→ 在同行显示超时原因（[R.string.update_check_timeout]），
 *   不再等待/采用迟到回调；超时只限查询，拉起更新界面后的交互等待不加超时；
 * - 用户在更新界面主动取消 → 不做任何事。
 *
 * 只查询更新状态，应用本身仍不申请 INTERNET 权限（查询与下载都由 Play 商店 App 完成）。
 */
object UpdateChecker {
    private const val TAG = "UpdateChecker"

    /** appUpdateInfo 查询等待上限：只读本地 Play 商店状态，正常 1~2 秒内返回。 */
    private const val QUERY_TIMEOUT_MS = 4_000L

    fun check(
        activity: Activity,
        onResult: (String) -> Unit,
        onBeforeExternal: () -> Unit
    ) {
        val manager = try {
            AppUpdateManagerFactory.create(activity)
        } catch (e: Exception) {
            Log.w(TAG, "Play 更新服务不可用，改为打开应用商店页", e)
            openStoreListingForUpdate(activity, onResult, onBeforeExternal)
            return
        }
        val mainHandler = Handler(Looper.getMainLooper())
        // 超时与任务回调都在主线程执行：先到者生效，后到者丢弃
        var settled = false
        val timeout = Runnable {
            if (settled) return@Runnable
            settled = true
            Log.w(TAG, "查询 Play 更新信息超时（${QUERY_TIMEOUT_MS}ms）")
            if (!activity.isFinishing && !activity.isDestroyed) {
                onResult(activity.getString(R.string.update_check_timeout))
            }
        }
        mainHandler.postDelayed(timeout, QUERY_TIMEOUT_MS)
        manager.appUpdateInfo
            .addOnSuccessListener { info ->
                if (settled) return@addOnSuccessListener
                settled = true
                mainHandler.removeCallbacks(timeout)
                if (activity.isFinishing || activity.isDestroyed) return@addOnSuccessListener
                onUpdateInfo(activity, manager, info, onResult, onBeforeExternal)
            }
            .addOnFailureListener { e ->
                if (settled) return@addOnFailureListener
                settled = true
                mainHandler.removeCallbacks(timeout)
                Log.w(TAG, "查询 Play 更新信息失败，改为打开应用商店页", e)
                if (!activity.isFinishing && !activity.isDestroyed) {
                    openStoreListingForUpdate(activity, onResult, onBeforeExternal)
                }
            }
    }

    private fun onUpdateInfo(
        activity: Activity,
        manager: AppUpdateManager,
        info: AppUpdateInfo,
        onResult: (String) -> Unit,
        onBeforeExternal: () -> Unit
    ) {
        val options = AppUpdateOptions.defaultOptions(AppUpdateType.IMMEDIATE)
        val availability = info.updateAvailability()
        val canStart = availability == UpdateAvailability.UPDATE_AVAILABLE ||
            availability == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS
        if (!canStart) {
            if (availability == UpdateAvailability.UPDATE_NOT_AVAILABLE) {
                onResult(activity.getString(R.string.update_check_up_to_date))
            } else {
                // 状态未知：交给商店页，保证点击有明确反馈
                openStoreListingForUpdate(activity, onResult, onBeforeExternal)
            }
            return
        }
        if (!info.isUpdateTypeAllowed(options)) {
            // 当前状态不允许即时更新：由商店页提供更新按钮
            openStoreListingForUpdate(activity, onResult, onBeforeExternal)
            return
        }
        // 拉起 Play 即时更新（Play 商店全屏界面覆盖本应用），关于弹窗保留在后台：
        // 回调只复位弹窗里的「检查中」状态，用户取消更新返回时弹窗仍在且可再次检查
        onBeforeExternal()
        manager.startUpdateFlow(info, activity, options)
            .addOnSuccessListener { result ->
                when (result) {
                    // 即时更新流程已启动 / 用户主动取消：交由 Play 界面继续，无需额外提示
                    Activity.RESULT_OK, Activity.RESULT_CANCELED -> Unit
                    // RESULT_IN_APP_UPDATE_FAILED 或未知结果：退到商店页
                    else -> openStoreListingForUpdate(activity, onResult, onBeforeExternal)
                }
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "拉起 Play 应用内更新失败，改为打开应用商店页", e)
                if (!activity.isFinishing && !activity.isDestroyed) {
                    openStoreListingForUpdate(activity, onResult, onBeforeExternal)
                }
            }
    }
}
