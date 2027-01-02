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
import kotlin.math.min

/**
 * 横屏主界面的缺权限提示浮窗：与竖屏的权限提示卡同一套 UI（警告横幅 + 「去授权」胶囊按钮），
 * 居中显示、宽度按正常弹窗收窄，不会像之前那样在横屏上拉满整屏。
 *
 * 竖屏把权限提示放在方向卡片下方（`activity_main.xml` 的 `cardPermission`）；
 * 横屏布局没有标题、状态胶囊和菜单，整屏只有五张卡片，所以缺权限时用这个
 * 居中浮窗承担提示职责，不占用卡片区域。
 *
 * 授权前不消失：点外部 / 返回键都不能关掉，只能点「去授权」跳系统授权页；
 * 授权后回到界面由 [MainActivity] 收起。
 */
class PermissionNoticeDialog(private val activity: Activity) {

    private var dialog: Dialog? = null

    val isShowing: Boolean get() = dialog?.isShowing == true

    fun show(onGrant: () -> Unit) {
        if (dialog?.isShowing == true) return

        val b = DialogPermissionNoticeBinding.inflate(activity.layoutInflater)
        val d = Dialog(activity, R.style.Theme_ScreenRotator_Privacy).apply {
            setContentView(b.root)
            // 授权前保持不消失：点提示以外 / 返回键都不关
            setCancelable(false)
            setCanceledOnTouchOutside(false)
        }
        dialog = d

        b.btnGrant.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            d.dismiss()
            onGrant()
        }
        DescriptionPrefs.apply(b.tvPermissionDesc)
        d.setOnDismissListener {
            dialog = null
        }

        d.show()
        d.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setGravity(Gravity.CENTER)
            val dm = activity.resources.displayMetrics
            // 正常弹窗宽度：不超过 360dp，两侧至少留 20dp，避免横屏上被拉成一条长条
            val margin = (20 * dm.density).toInt()
            val width = min(dm.widthPixels - margin * 2, (360 * dm.density).toInt())
            w.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)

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
