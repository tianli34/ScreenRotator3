package com.screenrotator3.app

import android.app.Activity
import android.app.Dialog
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.WindowManager
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.DialogWidgetHelpBinding

/**
 * 桌面不支持从应用内一键添加小部件时的引导弹窗。
 *
 * 列出桌面手动添加的路径、各尺寸的含义与缺少悬浮窗权限时的表现。
 * 与「添加磁贴确认框不再弹出」引导同款：居中卡片、点外部 / 返回键可关。
 */
class WidgetHelpDialog(private val activity: Activity) {

    var binding: DialogWidgetHelpBinding? = null
        private set
    private var dialog: Dialog? = null

    fun show() {
        if (dialog?.isShowing == true) return

        val b = DialogWidgetHelpBinding.inflate(activity.layoutInflater)
        binding = b

        val d = Dialog(activity, R.style.Theme_ScreenRotator_Privacy).apply {
            setContentView(b.root)
            setCanceledOnTouchOutside(true)
        }
        dialog = d

        // 路径里的应用名按当前渠道的 app_name 填入，避免各渠道/语言应用名不同时写死出错
        b.tvWidgetHelpManualBody.text =
            activity.getString(R.string.widget_help_manual_body, activity.getString(R.string.app_name))
        b.btnWidgetHelpClose.setOnClickListener { d.dismiss() }

        d.setOnDismissListener {
            dialog = null
            binding = null
        }

        d.show()
        d.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setGravity(Gravity.CENTER)
            w.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            // 左右留白：卡片不顶到屏幕边缘（与 PrivacyDialog / AboutDialog 同款）
            val lp = w.attributes
            val margin = (20 * activity.resources.displayMetrics.density).toInt()
            lp.horizontalMargin = margin.toFloat()
            w.attributes = lp

            // 系统栏图标明暗与主界面、其它弹窗保持同一套
            val night = (activity.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val controller = WindowCompat.getInsetsController(w, w.decorView)
            controller.isAppearanceLightStatusBars = !night
            controller.isAppearanceLightNavigationBars = !night
        }
    }

    fun dismiss() {
        dialog?.dismiss()
    }
}
