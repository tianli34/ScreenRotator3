package com.screenrotator3.app

import android.app.Activity
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Process
import android.provider.Settings
import android.widget.Toast

/**
 * 「使用情况访问权限」（`PACKAGE_USAGE_STATS`）的检测与系统设置页跳转辅助类。
 *
 * 按应用自动旋转依赖 `UsageStatsManager.queryEvents()` 识别前台应用切换，
 * 必须由用户在系统设置中手动授予该特殊访问权限。
 */
object UsageAccessPermissionPage {

    /** 检查当前应用是否已获得「使用情况访问权限」。 */
    fun hasPermission(context: Context): Boolean {
        val appOps = context.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * 打开本应用的「使用情况访问权限」设置页。
     * 优先尝试携带 `package:` 数据直达单应用开关页，失败时回退到总列表并提示用户查找本应用。
     */
    fun open(activity: Activity): Boolean {
        val pkg = activity.packageName
        val candidates = listOf(
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$pkg")),
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        )
        candidates.forEachIndexed { index, intent ->
            if (runCatching { activity.startActivity(intent) }.isSuccess) {
                if (index > 0) showListHint(activity)
                return true
            }
        }
        return false
    }

    private fun showListHint(activity: Activity) {
        val label = runCatching {
            activity.applicationInfo.loadLabel(activity.packageManager).toString()
        }.getOrDefault(activity.getString(R.string.app_name))
        Toast.makeText(
            activity,
            activity.getString(R.string.toast_overlay_find_in_list, label),
            Toast.LENGTH_LONG
        ).show()
    }
}
