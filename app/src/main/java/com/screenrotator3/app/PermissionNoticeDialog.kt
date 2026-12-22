package com.screenrotator3.app

import android.app.Activity
import android.app.Dialog
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.DialogPermissionNoticeBinding

/**
 * 横屏主界面的缺权限提示浮窗：居中的一张小卡片。
 *
 * 竖屏把权限提示放在方向卡片下方（`activity_main.xml` 的 `cardPermission`）；
 * 横屏布局没有标题、状态胶囊和菜单，整屏只有五张卡片，所以缺权限时用这个
 * 居中浮窗承担提示职责，不占用卡片区域。
 *
 * 与「关于」等弹窗同款：居中卡片、点外部 / 返回键可关；「去授权」跳系统授权页。
 */
class PermissionNoticeDialog(private val activity: Activity) {

    private var dialog: Dialog? = null

    val isShowing: Boolean get() = dialog?.isShowing == true

    fun show(onGrant: () -> Unit, onDismiss: () -> Unit) {
        if (dialog?.isShowing == true) return

        val b = DialogPermissionNoticeBinding.inflate(activity.layoutInflater)
        val d = Dialog(activity, R.style.Theme_ScreenRotator_Privacy).apply {
            setContentView(b.root)
            setCanceledOnTouchOutside(true)
        }
        dialog = d

        b.btnPermissionGrant.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            d.dismiss()
            onGrant()
        }
        d.setOnDismissListener {
            dialog = null
            onDismiss()
        }

        d.show()
        d.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setGravity(Gravity.CENTER)
            w.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            // 左右留白：卡片不顶到屏幕边缘（与其它居中弹窗同款）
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
