package com.screenrotator3.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** 读取已安装包信息，与 build.gradle.kts 的 versionName 保持同一处来源。 */
object AppInfo {

    /** 当前安装包的 versionName；读取失败时返回空串，界面只显示「版本 」而不是崩掉。 */
    fun versionName(context: Context): String = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
        info.versionName.orEmpty()
    }.getOrDefault("")
}
