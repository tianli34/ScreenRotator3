package com.screenrotator3.app.widget

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.screenrotator3.app.DisplayContext
import com.screenrotator3.app.MainActivity
import com.screenrotator3.app.PrivacyConsent
import com.screenrotator3.app.R
import com.screenrotator3.app.RotationMode
import com.screenrotator3.app.RotationPrefs
import com.screenrotator3.app.RotationService

/**
 * 桌面小部件按钮的透明中转 Activity：无界面、无动画，收到点击后把同一条服务命令
 * （[RotationService.widgetSetIntent] / [RotationService.widgetToggleIntent]）拉起前台服务后立即 `finish()`。
 *
 * 为什么不让小部件的 PendingIntent 直接 `getForegroundService`：Android 15 起，桌面进程通过
 * PendingIntent 转发的前台服务启动在应用进程处于 cached 状态时会被系统拦下
 * （`Background start not allowed ... startFg?=true`），点小部件没有任何反应。
 * 改为先启动一个透明 Activity，应用进程短暂进入前台后再启动服务——这正是桌面小部件
 * 点击的标准路径（Glance 的 `actionStartActivity`），也是 [com.screenrotator3.app.ShortcutActionActivity]
 * 对静态快捷方式使用的同一套办法。
 *
 * 注意：本 Activity 以独立任务启动（清单里单独指定了 taskAffinity，不能复用主界面任务栈，
 * 否则中转页结束后会把后台的 MainActivity 顶到前台）；`finish()` 后空任务被系统回收会回调服务的
 * `onTaskRemoved`（语义是用户划卡释放方向）；[com.screenrotator3.app.RotationService] 已在
 * `isTransientTask` 白名单里放行本类，避免刚锁定的方向被立刻释放。
 */
class WidgetActionActivity : Activity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(DisplayContext.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handle(intent)
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(actionIntent: Intent?) {
        actionIntent ?: return
        val serviceIntent = Intent(actionIntent).setClass(this, RotationService::class.java).apply {
            // 启动服务的 Intent 不需要桌面跳转标志，避免把 Activity 标志带进 startForegroundService
            flags = 0
        }
        val isToggle = actionIntent.action == RotationService.ACTION_TOGGLE
        val mode = RotationMode.fromKey(actionIntent.getStringExtra(RotationService.EXTRA_MODE))
        val wantsLock = if (isToggle) {
            // 点按此刻是否会把锁定打开：当前未在强制某方向时才需要悬浮窗权限
            val current = RotationPrefs.load(this)
            val paused = RotationPrefs.loadPaused(this)
            paused || current == RotationMode.AUTO
        } else {
            mode != RotationMode.AUTO
        }
        if (isPrivacyGatePending() || (wantsLock && !Settings.canDrawOverlays(this))) {
            // 缺权限 / 未同意隐私政策时不绕过主界面引导，保留与静态快捷方式一致的兜底
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        val started = runCatching { ContextCompat.startForegroundService(this, serviceIntent) }
            .isSuccess
        if (!started) {
            // 极少见：启动前台服务被系统拒绝时回到主界面，由主界面给出提示
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    private fun isPrivacyGatePending(): Boolean =
        resources.getBoolean(R.bool.privacy_gate_enabled) && !PrivacyConsent.isAccepted(this)
}
