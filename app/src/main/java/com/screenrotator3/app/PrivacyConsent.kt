package com.screenrotator3.app

import android.content.Context

/**
 * 隐私政策是否已被用户接受。
 *
 * 应用宝、华为等国内商店要求首次启动必须先弹隐私政策、得到明确的「同意」后才能继续，
 * 同意之前不得申请任何权限。该首启门禁只在 flavor 资源 `privacy_gate_enabled=true`
 * 的渠道生效（当前为 huawei、yingyongbao）；Google Play 渠道不弹首启弹窗，只保留
 * 「关于 → 隐私政策」应用内入口，因此不会写入这个标记。
 * 这个标记只记「用户是否已同意」，与方向、外观等偏好无关，单独一个文件，避免与其它偏好耦合。
 *
 * 注意：这里不收集、不上传任何信息，标记只存在本机 SharedPreferences。
 */
object PrivacyConsent {
    private const val FILE = "privacy"
    private const val KEY_ACCEPTED = "accepted"

    fun isAccepted(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getBoolean(KEY_ACCEPTED, false)

    fun accept(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ACCEPTED, true)
            .apply()
    }
}
