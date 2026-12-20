package com.screenrotator3.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast

/**
 * 桌面图标快捷方式的中转 Activity：无内容、透明主题，点快捷方式后直接切换方向，不打开主界面。
 *
 * Android 的静态快捷方式只能指向一个 Activity（见 `res/xml/shortcuts.xml`），所以用一个
 * 不绘制任何界面的透明 Activity 承接点击：落盘并拉起服务后立即 `finish()`，用一条 Toast
 * 确认方向。它与 `TileMenuActivity` 一样不留最近任务、不占主界面任务栈。
 *
 * 三种情况不能静默完成，把原来的快捷方式 intent 转交 [MainActivity] 走现有流程：
 * - 应用宝渠道首次启动尚未同意隐私政策：必须先弹出隐私征询弹窗；
 * - 固定方向缺少悬浮窗权限：无法锁定，回主界面自动展开设置面板引导授权（授权后补做选择）；
 * - 后台启动前台服务被系统拦下（`setMode` 返回 false）：与磁贴的兜底一致，回主界面重试。
 */
class ShortcutActionActivity : Activity() {

    private var handled = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(DisplayContext.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 重建只可能来自配置变化：方向已经提交过，不重复执行
        if (savedInstanceState != null) {
            finish()
            return
        }
        intent?.let(::handleShortcut)
    }

    /** 极短生命周期内连点两次快捷方式时，`singleTop` 会把新 intent 送到这里。 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // 同一个实例被复用只可能是用户又点了一次快捷方式：按新点击重新处理，
        // 否则连点两次不同方向时第二次会被静默吞掉；新点击会领到新序号，覆盖上一次。
        handled = false
        handleShortcut(intent)
    }

    private fun handleShortcut(shortcutIntent: Intent) {
        if (handled) return
        if (shortcutIntent.action != ACTION_SHORTCUT_MODE) {
            finish()
            return
        }
        val key = shortcutIntent.getStringExtra(EXTRA_SHORTCUT_MODE) ?: run {
            finish()
            return
        }
        val mode = RotationMode.fromKey(key)
        // 序号在点击这一刻领：之后无论直接提交、等授权后补做还是转交主界面，都沿用这个顺序
        val seq = ModeOrder.issue(this)

        if (isPrivacyGatePending()) {
            forwardToMain(mode, seq)
            return
        }
        if (!mode.isAuto && !Settings.canDrawOverlays(this)) {
            forwardToMain(mode, seq)
            return
        }

        handled = true
        val submitted = RotationService.setMode(this, mode, seq)
        // 方向停在「自动」且服务随之退出时，没有别的地方会刷新磁贴（与 TileMenuActivity 一致）
        RotationTileService.requestRefresh(this)
        if (!submitted) {
            forwardToMain(mode, seq)
            return
        }

        val ui = DisplayContext.wrapLocale(this)
        val text = ui.getString(R.string.toast_shortcut_switched, ui.getString(mode.labelRes))
        Toast.makeText(ui, text, Toast.LENGTH_SHORT).show()
        finish()
    }

    /**
     * 把快捷方式的选择交回主界面：保留 action 与选项 extra，[MainActivity.handleModeLaunch]
     * 会识别并继续处理（隐私政策同意后补做、缺权限时挂到授权返回后补做）。
     */
    private fun forwardToMain(mode: RotationMode, seq: Long) {
        handled = true
        val forward = Intent(this, MainActivity::class.java)
            .setAction(ACTION_SHORTCUT_MODE)
            .putExtra(EXTRA_SHORTCUT_MODE, mode.key)
            .putExtra(RotationService.EXTRA_SEQ, seq)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(forward)
        finish()
    }

    private fun isPrivacyGatePending(): Boolean =
        resources.getBoolean(R.bool.privacy_gate_enabled) && !PrivacyConsent.isAccepted(this)

    companion object {
        /** 与 `res/xml/shortcuts.xml` 及 [MainActivity] 的快捷方式入口约定保持一致。 */
        const val ACTION_SHORTCUT_MODE = "com.screenrotator3.app.action.SET_MODE"
        const val EXTRA_SHORTCUT_MODE = "extra_launcher_mode"
    }
}
