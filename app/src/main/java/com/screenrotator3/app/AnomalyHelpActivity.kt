package com.screenrotator3.app

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.WindowInsets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.ActivityAnomalyHelpBinding

/**
 * 「可能遇到的问题」页：集中解释所有「看起来像应用故障、其实不是本应用 Bug」的系统性异常。
 *
 * 目前有两条：锁屏闲置后悬浮球点不动（系统省电策略冻结后台进程，HyperOS / MIUI 的
 * Greeze 实测）；关掉通知栏控制条后通知仍常驻（Android 前台服务必须挂通知）。
 * 以后遇到新的同类异常，在 [activity_anomaly_help] 的内容容器里按
 * 「标签 + 标题 + 现象 + 原因 + 解决方法」追加一张卡片，并在 strings 补文案即可。
 *
 * 只在用户从「关于」弹窗的「可能遇到的问题」入口主动点进来时打开，不做检测、弹窗或自动跳转。
 */
class AnomalyHelpActivity : Activity() {

    private lateinit var binding: ActivityAnomalyHelpBinding

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(DisplayContext.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 与 MainActivity 同款：关闭三键导航栏对比度纱罩，系统栏透明交给主题与 insets
        window.isNavigationBarContrastEnforced = false

        binding = ActivityAnomalyHelpBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyInsets()
        binding.btnBack.setOnClickListener { closePage() }
        binding.btnDone.setOnClickListener { closePage() }
    }

    /**
     * 关闭说明页：这是独立 Activity，「知道了」与返回箭头、返回键都直接结束本页并回到主界面。
     * 主题没有自定义 Activity 动画，默认关闭过渡会拖在这页上让「知道了」显得点完要等一会儿；
     * 这里显式清掉关闭过渡，与弹窗 dismiss 一样即时收起。
     */
    private fun closePage() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        closePage()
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
