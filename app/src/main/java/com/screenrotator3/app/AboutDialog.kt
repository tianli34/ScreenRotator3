package com.screenrotator3.app

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.DialogAboutBinding
import java.util.Locale

/**
 * 菜单「关于」弹窗：应用名、「给我们评分」、「给我们发邮件」、「可能遇到的问题」、「上滑呼出设置面板」、「隐私政策」入口、「检查更新」、版本号，最后是关闭按钮。
 *
 * 面板上只留一个纯文本按钮「关于」，点开后才看到这些入口；
 * 「检查更新」Play 渠道走 Play 应用内更新（[UpdateChecker]），其它渠道打开当前渠道商店详情页；
 * 检查中标题临时改为「检查中」且不可点击，检查结果（已是最新版本 / 未找到应用商店）显示在「检查更新」同一行右侧，
 * 不弹 Toast，关闭弹窗后再次打开恢复为只有「检查更新」；
 * 「给我们评分」直接打开当前渠道的应用商店详情页（不用应用内评价，避免配额用完后点击无反应）。
 * 隐私政策全文仍由 [PrivacyDialog] 的 review 模式展示。整条路径
 * 主界面 → 菜单 → 关于 → 隐私政策 共 3 次点击，满足商店「≤4 次点击可达」的要求。
 *
 * 弹窗关闭容易、打开难（主界面 → 菜单 → 关于）：除「上滑呼出设置面板」必须先把弹窗收掉
 * （引导浮层挂在主界面窗口上，会被弹窗窗口压住）外，其余入口都不收起弹窗——
 * 隐私政策以 review 模式的 [PrivacyDialog] 叠在弹窗之上，关闭后回到关于；
 * 可能遇到的问题、给开发者发邮件、去商店评分、检查更新跳转后返回应用，关于弹窗仍在原处。
 * 用户随时可点外部 / 返回键 / 关闭按钮收起。
 *
 * 与隐私查看弹窗同款：居中卡片、点外部 / 返回键可关，不拦返回键（只有首次征询才必须二选一）。
 */
class AboutDialog(private val activity: Activity) {

    var binding: DialogAboutBinding? = null
        private set
    private var dialog: Dialog? = null
    private var checkingUpdate = false
    private var replayGuideOnDismiss = false

    fun show(
        onOpenPrivacyPolicy: () -> Unit,
        onOpenIssues: () -> Unit,
        onReplayGuide: () -> Unit
    ) {
        if (dialog?.isShowing == true) return

        val b = DialogAboutBinding.inflate(activity.layoutInflater)
        binding = b
        checkingUpdate = false
        replayGuideOnDismiss = false
        // 顶部应用名与底部关闭按钮占位较多，横屏时入口区只取半屏多一点，保证整张卡片留在屏幕内
        b.scrollAboutActions.maxHeightFraction = 0.55f

        val d = Dialog(activity, R.style.Theme_ScreenRotator_Privacy).apply {
            setContentView(b.root)
            setCanceledOnTouchOutside(true)
        }
        dialog = d

        b.tvAboutVersion.text = activity.getString(
            R.string.version_label,
            AppInfo.displayVersionName(activity)
        )
        b.btnAboutUpdate.setText(R.string.update_check_title)
        b.tvAboutUpdateResult.visibility = View.GONE
        b.rowAboutUpdate.setOnClickListener { startUpdateCheck(b) }
        b.btnAboutPrivacy.setOnClickListener {
            // 不收起关于弹窗：隐私弹窗叠在它上面，关闭隐私后直接回到关于
            onOpenPrivacyPolicy()
        }
        b.btnAboutIssues.setOnClickListener {
            // 不收起关于弹窗：说明页是独立 Activity，返回后关于弹窗仍在原处
            onOpenIssues()
        }
        b.btnAboutGuide.setOnClickListener {
            // 引导浮层挂在主界面窗口上，不先收起弹窗会被弹窗窗口压住看不见；
            // 等弹窗窗口真正移除后（onDismiss）再重播引导
            replayGuideOnDismiss = true
            d.dismiss()
        }
        b.btnAboutEmail.setOnClickListener { sendEmail() }
        b.btnAboutRate.setOnClickListener {
            // 不收起关于弹窗：评分按钮必须每次都有反馈，直接跳商店详情页（不接应用内评价，配额用完后会没反应），
            // 返回应用后关于弹窗仍在原处
            openStoreRatingPage(activity)
        }
        b.btnAboutClose.setOnClickListener { d.dismiss() }

        d.setOnDismissListener {
            checkingUpdate = false
            dialog = null
            binding = null
            if (replayGuideOnDismiss) {
                replayGuideOnDismiss = false
                onReplayGuide()
            }
        }

        d.show()
        d.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setGravity(Gravity.CENTER)
            w.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            // 左右留白：卡片不顶到屏幕边缘（与 PrivacyDialog 同款）
            val lp = w.attributes
            val margin = (20 * activity.resources.displayMetrics.density).toInt()
            lp.horizontalMargin = margin.toFloat()
            w.attributes = lp

            // 系统栏图标明暗与主界面、隐私弹窗保持同一套
            val night = (activity.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val controller = WindowCompat.getInsetsController(w, w.decorView)
            controller.isAppearanceLightStatusBars = !night
            controller.isAppearanceLightNavigationBars = !night
        }
    }

    /**
     * 「检查更新」：检查中标题临时改为「检查中」且不可点击，检查结果在按钮同一行右侧显示，不弹 Toast。
     * 拉起 Play 更新界面或跳商店页时不收起关于弹窗：只把「检查中」复位成可再次点击的「检查更新」，
     * 用户返回应用后关于弹窗仍在原处；弹窗关闭后迟到的回调直接丢弃，再次打开弹窗时恢复为只有「检查更新」。
     */
    private fun startUpdateCheck(b: DialogAboutBinding) {
        if (checkingUpdate) return
        checkingUpdate = true
        b.rowAboutUpdate.isEnabled = false
        b.btnAboutUpdate.setText(R.string.update_check_checking)
        b.tvAboutUpdateResult.visibility = View.GONE
        UpdateChecker.check(
            activity,
            onResult = { message ->
                if (binding === b && dialog?.isShowing == true) {
                    resetCheckingState(b)
                    b.tvAboutUpdateResult.text = message
                    b.tvAboutUpdateResult.visibility = View.VISIBLE
                }
            },
            onBeforeExternal = {
                // 交出界面（Play 即时更新 / 商店页）前复位按钮，返回后弹窗保留且可再次检查
                if (binding === b && dialog?.isShowing == true) resetCheckingState(b)
            }
        )
    }

    /** 把「检查中」复位为可点击的「检查更新」，保留弹窗本身。 */
    private fun resetCheckingState(b: DialogAboutBinding) {
        checkingUpdate = false
        b.rowAboutUpdate.isEnabled = true
        b.btnAboutUpdate.setText(R.string.update_check_title)
    }

    /**
     * 拉起系统邮件客户端给开发者发邮件：主题只写应用名 + 反馈，正文预填几个引导问题和
     * 应用版本、设备型号、Android 版本，用户只需补充自己的描述。
     * 应用本身不申请 INTERNET 权限，邮件完全由外部邮件客户端发送；没有邮件客户端时
     * 退化为复制邮箱地址并提示，避免点了没反应。
     */
    private fun sendEmail() {
        val appName = activity.getString(R.string.app_name)
        val subject = activity.getString(R.string.email_subject, appName)
        val body = activity.getString(
            R.string.email_body,
            appName,
            AppInfo.displayVersionName(activity),
            deviceName(),
            androidVersion()
        )
        // 手工拼 mailto URI：对不透明 URI 调 appendQueryParameter 会弄丢收件人，
        // 这里显式拼成 mailto:收件人?subject=...&body=... 并逐段百分号编码。
        val uri = Uri.parse(
            "mailto:${Uri.encode(CONTACT_EMAIL)}" +
                "?subject=${Uri.encode(subject)}" +
                "&body=${Uri.encode(body)}"
        )
        try {
            activity.startActivity(Intent(Intent.ACTION_SENDTO, uri))
        } catch (_: ActivityNotFoundException) {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(
                ClipData.newPlainText(activity.getString(R.string.email_us_title), CONTACT_EMAIL)
            )
            Toast.makeText(
                activity,
                activity.getString(R.string.email_no_app, CONTACT_EMAIL),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    /** 厂商 + 型号，如「Xiaomi 23049RAD8C」；型号里已带厂商名时不重复拼接。 */
    private fun deviceName(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim().replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
        }
        val model = Build.MODEL.orEmpty().trim()
        return when {
            manufacturer.isEmpty() -> model
            model.isEmpty() -> manufacturer
            model.startsWith(manufacturer, ignoreCase = true) -> model
            else -> "$manufacturer $model"
        }
    }

    /** 如「Android 15 (API 35)」。 */
    private fun androidVersion(): String =
        "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

    fun dismiss() {
        dialog?.dismiss()
    }

    private companion object {
        /** 与隐私政策「八、联系我们」中的邮箱保持一致。 */
        const val CONTACT_EMAIL = "409854721@qq.com"
    }
}
