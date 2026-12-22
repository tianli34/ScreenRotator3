package com.screenrotator3.app

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.view.WindowInsets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.ActivityFreezeHelpBinding

/**
 * 「悬浮球点不动？」说明页。
 *
 * 锁屏闲置一段时间后悬浮球点不动，是系统省电策略冻结了后台进程（HyperOS / MIUI 的
 * Greeze 实测），并非悬浮球或本应用的 Bug；冻结期间应用代码无法自救。这里只做两件事：
 * 解释原因，并教用户把省电策略设为「无限制」。
 *
 * 只在用户从设置面板的「悬浮球点不动？」入口主动点进来时打开，不做检测、弹窗或自动跳转。
 */
class FreezeHelpActivity : Activity() {

    private lateinit var binding: ActivityFreezeHelpBinding

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(DisplayContext.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 与 MainActivity 同款：关闭三键导航栏对比度纱罩，系统栏透明交给主题与 insets
        window.isNavigationBarContrastEnforced = false

        binding = ActivityFreezeHelpBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyInsets()
        binding.btnBack.setOnClickListener { finish() }
        binding.btnDone.setOnClickListener { finish() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateSystemBarAppearance()
    }

    override fun onPostResume() {
        super.onPostResume()
        if (window.decorView.isAttachedToWindow) updateSystemBarAppearance()
    }

    private fun applyInsets() {
        binding.root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    /** 状态栏 / 导航栏图标明暗跟随应用内主题，与主界面和其它弹窗保持同一套。 */
    private fun updateSystemBarAppearance() {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !night
        controller.isAppearanceLightNavigationBars = !night
    }
}
