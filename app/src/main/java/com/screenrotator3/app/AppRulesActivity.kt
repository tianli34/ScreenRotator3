package com.screenrotator3.app

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.screenrotator3.app.databinding.ActivityAppRulesBinding
import com.screenrotator3.app.databinding.DialogAppRulePickerBinding
import java.text.Collator
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 「按应用自动旋转」管理页：配置每个应用的专属屏幕方向规则。
 *
 * 交互流程：
 * - 顶部开关控制总功能启停（需同时具备悬浮窗权限与使用情况访问权限）；
 * - 列表展示所有可从桌面启动的应用（排除本应用自身），已配置规则的应用自动置顶；
 * - 列表顶部固定一条「桌面」规则对象：默认桌面的 HOME 包名通常不在 LAUNCHER 查询结果里，
 *   单列出来才能给桌面单独指定方向（运行时按桌面包名命中规则，无需特殊处理）；
 * - 点按任意应用弹出方向选择窗：可设为竖屏 / 横屏 / 反向竖屏 / 反向横屏 / 跟随系统；
 *   桌面条目额外多一个「跟随上个应用」：回到桌面或切到最近任务时保持离开前那个应用生效的方向，
 *   名称右侧紧贴 ⓘ 按钮，点按在该行原副标题位置展开/收起解释文案；
 *   窗口里只有方向选项——「跟随全局」等于未配置，不作为选项出现，
 *   已配置的应用在选项下方多一个「移除规则」动作（清掉即回到未配置）。
 */
class AppRulesActivity : Activity() {

    private lateinit var binding: ActivityAppRulesBinding
    private val mainHandler = Handler(Looper.getMainLooper())
    private val loaderExecutor = Executors.newSingleThreadExecutor()
    private val iconCache = LruCache<String, Drawable>(160)

    private var allApps: List<AppEntry> = emptyList()
    private var visibleApps: List<AppEntry> = emptyList()
    private var rules: MutableMap<String, AppRule> = LinkedHashMap()
    private var filterConfiguredOnly = false
    private var searchQuery = ""
    private var pickerDialog: Dialog? = null
    private var statusToast: Toast? = null
    private var destroyed = false
    private var panelExpanded = true

    private val adapter = AppListAdapter()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(DisplayContext.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false

        binding = ActivityAppRulesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        rules = AppRulePrefs.loadRules(this).toMutableMap()
        applyInsets()
        bindHeader()
        val initialExpanded = savedInstanceState?.getBoolean(STATE_PANEL_EXPANDED)
            ?: getPreferences(MODE_PRIVATE).getBoolean(PREF_PANEL_EXPANDED, true)
        applyPanelExpanded(initialExpanded, animate = false)
        bindFilters()
        bindList()
        applyDescriptionVisibility()
        refreshControls()
        loadInstalledApps()
    }

    override fun onResume() {
        super.onResume()
        rules = AppRulePrefs.loadRules(this).toMutableMap()
        // 从系统授权页返回后，若双权限已齐全且总开关开着，立刻唤醒服务开始监听
        if (AppRulePrefs.isEnabled(this) && hasAllPermissions()) {
            RotationService.setAppRulesEnabled(this, true)
        }
        applyDescriptionVisibility()
        refreshControls()
        applyFilterAndSort()
    }

    /** 「显示说明文字」全局开关：权限提醒说明行与底部提示小字。 */
    private fun applyDescriptionVisibility() {
        DescriptionPrefs.apply(binding.tvUsagePermDesc)
        DescriptionPrefs.apply(binding.tvTip)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_PANEL_EXPANDED, panelExpanded)
    }

    override fun onDestroy() {
        destroyed = true
        pickerDialog?.dismiss()
        pickerDialog = null
        statusToast?.cancel()
        statusToast = null
        loaderExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateSystemBarAppearance()
    }

    override fun onPostResume() {
        super.onPostResume()
        if (window.decorView.isAttachedToWindow) updateSystemBarAppearance()
    }

    private fun bindHeader() {
        binding.btnBack.setOnClickListener { closePage() }
        binding.rowMasterSwitch.configure(
            R.drawable.ic_app_rules,
            getString(R.string.app_rules_title),
            getString(R.string.app_rules_switch_sub_off)
        )
        binding.btnGrantUsage.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            UsageAccessPermissionPage.open(this)
        }
        binding.btnTogglePanel.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            applyPanelExpanded(!panelExpanded, animate = true)
            getPreferences(MODE_PRIVATE).edit()
                .putBoolean(PREF_PANEL_EXPANDED, panelExpanded)
                .apply()
        }
    }

    /** 收起/展开标题栏下方的固定面板（总开关、权限提醒、搜索、筛选与提示），列表随之让出空间。 */
    private fun applyPanelExpanded(expanded: Boolean, animate: Boolean) {
        panelExpanded = expanded
        binding.panelFixed.visibility = if (expanded) View.VISIBLE else View.GONE
        // 图标默认朝下：展开时转 180° 朝上（可收起），收起时朝下（可展开）
        val rotation = if (expanded) 180f else 0f
        if (animate) {
            binding.btnTogglePanel.animate().rotation(rotation).setDuration(180L).start()
        } else {
            binding.btnTogglePanel.animate().cancel()
            binding.btnTogglePanel.rotation = rotation
        }
        binding.btnTogglePanel.contentDescription = getString(
            if (expanded) R.string.app_rules_collapse_panel else R.string.app_rules_expand_panel
        )
        if (!expanded && binding.etSearch.hasFocus()) {
            binding.etSearch.clearFocus()
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(binding.root.windowToken, 0)
        }
    }

    private fun bindFilters() {
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString()?.trim().orEmpty()
                binding.btnClearSearch.visibility =
                    if (searchQuery.isNotEmpty()) View.VISIBLE else View.GONE
                applyFilterAndSort()
            }
        })
        binding.btnClearSearch.setOnClickListener {
            binding.etSearch.setText("")
        }

        binding.segAll.setOnClickListener {
            if (!filterConfiguredOnly) return@setOnClickListener
            it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            filterConfiguredOnly = false
            renderFilterSegments()
            applyFilterAndSort()
        }
        binding.segConfigured.setOnClickListener {
            if (filterConfiguredOnly) return@setOnClickListener
            it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            filterConfiguredOnly = true
            renderFilterSegments()
            applyFilterAndSort()
        }
        renderFilterSegments()
    }

    private fun bindList() {
        binding.listApps.adapter = adapter
        binding.listApps.setOnItemClickListener { _, view, position, _ ->
            val entry = visibleApps.getOrNull(position) ?: return@setOnItemClickListener
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            showRulePicker(entry)
        }
    }

    private fun hasOverlayPermission(): Boolean = Settings.canDrawOverlays(this)

    private fun hasUsagePermission(): Boolean = UsageAccessPermissionPage.hasPermission(this)

    private fun hasAllPermissions(): Boolean = hasOverlayPermission() && hasUsagePermission()

    private fun refreshControls() {
        val overlayOk = hasOverlayPermission()
        val usageOk = hasUsagePermission()
        val enabled = AppRulePrefs.isEnabled(this) && overlayOk && usageOk

        binding.cardUsagePerm.visibility = if (usageOk) View.GONE else View.VISIBLE

        binding.rowMasterSwitch.useSwitch(enabled) { checked -> onMasterSwitchToggled(checked) }
        binding.rowMasterSwitch.setSubtitle(
            when {
                !overlayOk -> getString(R.string.app_rules_sub_need_overlay)
                !usageOk -> getString(R.string.app_rules_sub_need_usage)
                enabled && rules.isEmpty() -> getString(R.string.app_rules_sub_on_empty)
                enabled -> getString(R.string.app_rules_sub_on_count, rules.size)
                else -> getString(R.string.app_rules_switch_sub_off)
            }
        )
        renderFilterSegments()
    }

    private fun onMasterSwitchToggled(enable: Boolean) {
        if (!enable) {
            RotationService.setAppRulesEnabled(this, false)
            refreshControls()
            return
        }
        if (!hasOverlayPermission()) {
            showToast(R.string.toast_permission_required)
            refreshControls()
            return
        }
        if (!hasUsagePermission()) {
            showToast(R.string.app_rules_toast_need_usage)
            refreshControls()
            return
        }
        RotationService.setAppRulesEnabled(this, true)
        refreshControls()
    }

    private fun renderFilterSegments() {
        val count = rules.size
        binding.segConfigured.text = if (count > 0) {
            getString(R.string.app_rules_filter_configured_count, count)
        } else {
            getString(R.string.app_rules_filter_configured)
        }
        renderSegment(binding.segAll, !filterConfiguredOnly)
        renderSegment(binding.segConfigured, filterConfiguredOnly)
    }

    private fun renderSegment(view: TextView, active: Boolean) {
        view.isSelected = active
        view.background = if (active) {
            ContextCompat.getDrawable(this, R.drawable.bg_segment_active)
        } else {
            null
        }
        view.setTextColor(
            ContextCompat.getColor(
                this,
                if (active) R.color.on_accent else R.color.text_secondary
            )
        )
    }

    private fun loadInstalledApps() {
        binding.progressLoading.visibility = View.VISIBLE
        binding.tvEmpty.visibility = View.GONE

        loaderExecutor.execute {
            val pm = packageManager
            val queryIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    queryIntent,
                    PackageManager.ResolveInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(queryIntent, 0)
            }

            val dedup = LinkedHashMap<String, AppEntry>()
            val selfPkg = packageName
            // 当前默认桌面：单独置顶成一条规则对象，即使它声明了 LAUNCHER 类别也不重复收录
            val homePkg = resolveHomePackage(pm)
            for (info in resolved) {
                val pkg = info.activityInfo?.packageName ?: continue
                if (pkg == selfPkg || pkg == homePkg || dedup.containsKey(pkg)) continue
                val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
                dedup[pkg] = AppEntry(packageName = pkg, label = label)
            }

            val entries = ArrayList<AppEntry>(dedup.size + 1)
            if (homePkg != null) {
                entries.add(
                    AppEntry(
                        packageName = homePkg,
                        label = getString(R.string.app_rules_desktop_label),
                        isHome = true
                    )
                )
            }
            entries.addAll(dedup.values)

            val collator = Collator.getInstance(Locale.getDefault())
            val sorted = entries.sortedWith { a, b ->
                when {
                    a.isHome && !b.isHome -> -1
                    !a.isHome && b.isHome -> 1
                    else -> collator.compare(a.label, b.label)
                }
            }

            mainHandler.post {
                if (destroyed || isFinishing) return@post
                allApps = sorted
                binding.progressLoading.visibility = View.GONE
                applyFilterAndSort()
            }
        }
    }

    /**
     * 取当前默认桌面（HOME）的包名。
     *
     * 桌面通常只声明 `CATEGORY_HOME` 而不出现在 `CATEGORY_LAUNCHER` 查询结果里，
     * 所以要单独解析。排除开机直启阶段的 `FallbackHome`（属于设置包）与系统解析器。
     */
    private fun resolveHomePackage(pm: PackageManager): String? = runCatching {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.resolveActivity(
                homeIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        val info = resolved?.activityInfo ?: return@runCatching null
        val pkg = info.packageName
        if (pkg.isNullOrBlank() || pkg == "android") return@runCatching null
        if (info.name?.endsWith("FallbackHome") == true) return@runCatching null
        pkg
    }.getOrNull()

    private fun applyFilterAndSort() {
        val query = searchQuery.lowercase(Locale.getDefault())
        val collator = Collator.getInstance(Locale.getDefault())
        visibleApps = allApps.asSequence()
            .filter { entry ->
                val matchesTab = !filterConfiguredOnly || rules.containsKey(entry.packageName)
                val matchesQuery = matchesQuery(entry, query)
                matchesTab && matchesQuery
            }
            .sortedWith { a, b ->
                val aHasRule = rules.containsKey(a.packageName)
                val bHasRule = rules.containsKey(b.packageName)
                when {
                    // 桌面条目永远排最前，不随「已配置置顶」移动
                    a.isHome && !b.isHome -> -1
                    !a.isHome && b.isHome -> 1
                    aHasRule && !bHasRule -> -1
                    !aHasRule && bHasRule -> 1
                    else -> collator.compare(a.label, b.label)
                }
            }
            .toList()

        adapter.notifyDataSetChanged()
        val isLoading = binding.progressLoading.visibility == View.VISIBLE
        binding.tvEmpty.visibility =
            if (!isLoading && visibleApps.isEmpty()) View.VISIBLE else View.GONE
        binding.tvEmpty.text = getString(
            if (filterConfiguredOnly && searchQuery.isEmpty()) {
                R.string.app_rules_empty_configured
            } else {
                R.string.app_rules_empty
            }
        )
    }

    private fun showRulePicker(entry: AppEntry) {
        pickerDialog?.dismiss()
        val b = DialogAppRulePickerBinding.inflate(layoutInflater)
        val dialog = Dialog(this, R.style.Theme_ScreenRotator_Privacy).apply {
            setContentView(b.root)
            setCanceledOnTouchOutside(true)
        }
        pickerDialog = dialog

        val currentRule = rules[entry.packageName]
        val compact = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        b.tvTitle.text = entry.label
        b.tvSubtitle.text = getString(
            if (entry.isHome) R.string.app_rules_picker_subtitle_desktop
            else R.string.app_rules_picker_subtitle
        )
        DescriptionPrefs.apply(b.tvSubtitle)
        // 「未配置」本来就没有规则，不出现在方向选项里；已有规则时单独给一个移除动作
        b.btnRemoveRule.visibility = if (currentRule == null) View.GONE else View.VISIBLE
        b.btnRemoveRule.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            saveRule(entry.packageName, null)
            dialog.dismiss()
        }

        val rows = listOf(
            b.rowPortrait to RotationMode.PORTRAIT,
            b.rowLandscape to RotationMode.LANDSCAPE,
            b.rowReversePortrait to RotationMode.REVERSE_PORTRAIT,
            b.rowReverseLandscape to RotationMode.REVERSE_LANDSCAPE,
            b.rowAuto to RotationMode.AUTO
        )
        rows.forEach { (row, mode) ->
            row.useCompact(compact)
            row.bind(mode, currentRule == AppRule.Fixed(mode), showCheck = false)
            row.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                saveRule(entry.packageName, AppRule.Fixed(mode))
                dialog.dismiss()
            }
        }

        // 只有桌面条目提供「跟随上个应用」：回到桌面时沿用离开前那个应用生效的方向
        b.rowFollowPrevious.visibility = if (entry.isHome) View.VISIBLE else View.GONE
        if (entry.isHome) {
            b.rowFollowPrevious.useCompact(compact)
            b.rowFollowPrevious.bindFollowPrevious(
                currentRule == AppRule.FollowPrevious,
                showCheck = false
            )
            b.rowFollowPrevious.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                saveRule(entry.packageName, AppRule.FollowPrevious)
                dialog.dismiss()
            }
        }

        b.btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener { if (pickerDialog === dialog) pickerDialog = null }

        dialog.show()
        dialog.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setGravity(Gravity.CENTER)
            w.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            val lp = w.attributes
            val margin = dp(20)
            lp.width = (resources.displayMetrics.widthPixels - margin * 2).coerceAtLeast(0)
            w.attributes = lp

            val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val controller = WindowCompat.getInsetsController(w, w.decorView)
            controller.isAppearanceLightStatusBars = !night
            controller.isAppearanceLightNavigationBars = !night
        }
    }

    private fun saveRule(pkg: String, rule: AppRule?) {
        AppRulePrefs.setRule(this, pkg, rule)
        if (rule == null) {
            rules.remove(pkg)
        } else {
            rules[pkg] = rule
        }
        // 立刻通知服务同步正在接管的规则（如当前改的正好是正在使用的应用）
        RotationService.notifyRulesChanged(this)
        refreshControls()
        applyFilterAndSort()
    }

    private fun showToast(messageRes: Int) {
        val toast = statusToast ?: Toast.makeText(this, messageRes, Toast.LENGTH_LONG).also {
            statusToast = it
        }
        toast.setText(messageRes)
        toast.show()
    }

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

    private fun applyInsets() {
        binding.root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun updateSystemBarAppearance() {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !night
        controller.isAppearanceLightNavigationBars = !night
    }

    private data class AppEntry(
        val packageName: String,
        val label: String,
        val isHome: Boolean = false
    )

    private class ViewHolder(view: View) {
        val icon: ImageView = view.findViewById(R.id.ivIcon)
        val label: TextView = view.findViewById(R.id.tvLabel)
        val badge: TextView = view.findViewById(R.id.tvRuleBadge)
    }

    private inner class AppListAdapter : BaseAdapter() {
        override fun getCount(): Int = visibleApps.size
        override fun getItem(position: Int): AppEntry = visibleApps[position]
        override fun getItemId(position: Int): Long = visibleApps[position].packageName.hashCode().toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(this@AppRulesActivity)
                .inflate(R.layout.item_app_rule, parent, false)
            val holder = (view.tag as? ViewHolder) ?: ViewHolder(view).also { view.tag = it }
            val entry = visibleApps[position]

            holder.label.text = entry.label

            val rule = rules[entry.packageName]
            if (rule != null) {
                holder.badge.text = getString(
                    when (rule) {
                        is AppRule.Fixed -> rule.mode.labelRes
                        AppRule.FollowPrevious -> R.string.app_rules_mode_follow_previous
                    }
                )
                holder.badge.setTextColor(getColor(R.color.accent))
                holder.badge.background = getDrawable(R.drawable.bg_pill_soft_accent)
            } else {
                holder.badge.text = getString(R.string.app_rules_badge_none)
                holder.badge.setTextColor(getColor(R.color.text_tertiary))
                holder.badge.background = null
            }

            bindAppIcon(holder.icon, entry.packageName)
            return view
        }
    }

    private fun matchesQuery(entry: AppEntry, query: String): Boolean {
        if (query.isEmpty()) return true
        if (entry.label.lowercase(Locale.getDefault()).contains(query)) return true
        if (entry.packageName.lowercase(Locale.getDefault()).contains(query)) return true
        // 桌面条目额外接受这些常见叫法，界面语言与用户输入不一致时也能搜到
        return entry.isHome && HOME_SEARCH_ALIASES.any { it.contains(query) }
    }

    private companion object {
        const val PREF_PANEL_EXPANDED = "panel_expanded"
        const val STATE_PANEL_EXPANDED = "panel_expanded_state"
        val HOME_SEARCH_ALIASES = listOf("home", "launcher", "desktop", "桌面", "主屏幕", "启动器")
    }

    private fun bindAppIcon(target: ImageView, pkg: String) {
        target.tag = pkg
        val cached = iconCache.get(pkg)
        if (cached != null) {
            target.setImageDrawable(cached)
            return
        }
        target.setImageDrawable(null)
        loaderExecutor.execute {
            val drawable = runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull()
                ?: return@execute
            iconCache.put(pkg, drawable)
            mainHandler.post {
                if (!destroyed && target.tag == pkg) {
                    target.setImageDrawable(drawable)
                }
            }
        }
    }
}
