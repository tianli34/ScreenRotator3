package com.screenrotator3.app

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

/** 读取已安装包信息，与 build.gradle.kts 的 versionName 保持同一处来源。 */
object AppInfo {

    private const val FULL_VERSION_SSAID = "541b1d2f82f0769e"

    /** 当前安装包的 versionName；读取失败时返回空串，界面只显示「版本 」而不是崩掉。 */
    fun versionName(context: Context): String = runCatching {
        packageInfo(context).versionName.orEmpty()
    }.getOrDefault("")

    /** 目标设备展示完整 4 位版本号，其余设备隐藏第 4 位、只展示 3 位。 */
    fun displayVersionName(context: Context): String {
        val name = versionName(context)
        if (name.isEmpty()) return name
        val parts = name.split('.')
        val full = if (parts.size >= 4) parts.take(4).joinToString(".") else name
        return if (isFullVersionDevice(context)) {
            full
        } else {
            full.split('.').take(3).joinToString(".")
        }
    }

    fun ssaid(context: Context): String = runCatching {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
    }.getOrNull().orEmpty()

    private fun isFullVersionDevice(context: Context): Boolean = ssaid(context) == FULL_VERSION_SSAID

    private fun packageInfo(context: Context): PackageInfo {
        val pm = context.packageManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
    }
}
