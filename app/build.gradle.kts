import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

val channelNames = listOf("play", "huawei", "yingyongbao")
val appVersionPropertiesFile = rootProject.file("version.properties")
val appVersionProperties = Properties().apply {
    appVersionPropertiesFile.inputStream().use { load(it) }
}

fun channelVersionNameFromProps(channel: String): String {
    val raw = appVersionProperties.getProperty("$channel.versionName")?.trim()
        ?.takeIf { it.matches(Regex("\\d+\\.\\d+\\.\\d+")) }
        ?: error("version.properties $channel.versionName must use MAJOR.MINOR.PATCH (for example 1.0.2)")
    return raw
}

val channelVersionNames = channelNames.associateWith(::channelVersionNameFromProps)
val channelVersionCodes = channelNames.associateWith { channel ->
    appVersionProperties.getProperty("$channel.versionCode")?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        ?: error("version.properties must define a positive integer $channel.versionCode")
}
val channelBuildNumbers = channelNames.associateWith { channel ->
    appVersionProperties.getProperty("$channel.buildNumber")?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
        ?: error("version.properties must define a non-negative integer $channel.buildNumber")
}
val maxChannelVersionCode = channelVersionCodes.values.max()

// 构建时可用 -PversionCode=N（N 为正整数）强制指定本次产物的 versionCode，
// 不自增、不改动 version.properties；正式版与个人测试包均可用。
// 个人测试包未指定时仍取各渠道最高 versionCode，避免跨渠道降级安装失败。
val versionCodeOverride = providers.gradleProperty("versionCode").orNull?.trim()?.takeIf { it.isNotEmpty() }
val forcedVersionCode = versionCodeOverride?.let { raw ->
    raw.toIntOrNull()?.takeIf { it > 0 }
        ?: error("-PversionCode must be a positive integer, got '$raw'")
}

// 构建时可用 -PversionName=<name> 强制指定本次产物的 versionName，不改动 version.properties；
// 仅影响本次产物（正式版与个人测试包均可用）。
val forcedVersionName = providers.gradleProperty("versionName").orNull?.trim()?.takeIf { it.isNotEmpty() }
    ?.also { name ->
        require(name.length <= 100 && name.matches(Regex("[0-9A-Za-z][0-9A-Za-z._-]*"))) {
            "-PversionName must contain only letters, digits, '.', '_' or '-' (max 100 chars), got '$name'"
        }
    }

// 个人测试包：只有构建时显式传 -PpersonalBuild（或 -PpersonalBuild=true），才把分支短哈希拼到 versionName 末尾，
// 方便在个人手机上区分各分支安装包；商店发布构建不要传这个参数。
val personalBuildFlag = providers.gradleProperty("personalBuild").orNull
val personalBuild = personalBuildFlag != null && !personalBuildFlag.equals("false", ignoreCase = true)

// 桌面小部件功能开关：小部件尚未完成，正式发布包默认屏蔽（不注册桌面 Provider、不显示应用内入口、不触发刷新）。
// 需要继续开发/测试小部件时，构建加 -PwidgetsEnabled=true 单独打开。
val widgetsEnabled = providers.gradleProperty("widgetsEnabled").orNull
    ?.let { !it.equals("false", ignoreCase = true) } ?: false

// 按优先级列出可尝试的 git 可执行文件：显式环境变量、PATH 中的 git、各平台常见安装位置。
// 某些 IDE 启动的 Gradle 守护进程 PATH 可能不含 Git，这里做兜底。
val gitExecutableCandidates: List<String> by lazy {
    val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
    buildList {
        System.getenv("GIT_EXECUTABLE")?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
        System.getenv("GIT_HOME")?.trim()?.takeIf { it.isNotEmpty() }?.let { home ->
            add(if (isWindows) "$home\\cmd\\git.exe" else "$home/bin/git")
        }
        add("git")
        if (isWindows) {
            listOf(
                System.getenv("ProgramFiles")?.let { "$it\\Git\\cmd\\git.exe" },
                System.getenv("ProgramFiles(x86)")?.let { "$it\\Git\\cmd\\git.exe" },
                System.getenv("LOCALAPPDATA")?.let { "$it\\Programs\\Git\\cmd\\git.exe" }
            ).filterNotNull().forEach(::add)
        } else {
            add("/usr/bin/git")
            add("/usr/local/bin/git")
            add("/opt/homebrew/bin/git")
        }
    }.distinct()
}

fun gitOutput(vararg args: String): String? {
    for (executable in gitExecutableCandidates) {
        try {
            val process = ProcessBuilder(listOf(executable) + args)
                .directory(rootDir)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
            if (process.waitFor() == 0 && output.isNotEmpty()) return output
        } catch (_: Exception) {
            // 尝试下一个候选路径
        }
    }
    return null
}

// 当 git 命令不可用（PATH 缺失、safe.directory 校验失败等）时，直接读取 .git 目录解析当前分支与提交哈希。
// 返回 Pair(当前分支名（游离 HEAD 时为 null）, 8 位短哈希)；无法解析时返回 null。
fun readGitHeadFallback(): Pair<String?, String>? {
    val dotGit = File(rootDir, ".git")
    val gitDir: File? = when {
        dotGit.isDirectory -> dotGit
        dotGit.isFile -> dotGit.readText().trim().removePrefix("gitdir:").trim().let { raw ->
            if (raw.isEmpty()) null else File(raw).let { if (it.isAbsolute) it else File(rootDir, raw) }
        }
        else -> null
    } ?: return null
    val commonDir = File(gitDir, "commondir").takeIf { it.isFile }?.let { file ->
        val raw = file.readText().trim()
        if (raw.isEmpty()) gitDir else File(raw).let { if (it.isAbsolute) it else File(gitDir, raw) }
    } ?: gitDir

    fun resolveRef(refPath: String): String? {
        for (dir in listOf(gitDir, commonDir)) {
            val refFile = File(dir, refPath)
            if (refFile.isFile) {
                refFile.readText().trim().takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
        val packedRefs = File(commonDir, "packed-refs")
        if (packedRefs.isFile) {
            packedRefs.readLines().forEach { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("^")) return@forEach
                val parts = trimmed.split(" ", limit = 2)
                if (parts.size == 2 && parts[1].trim() == refPath) {
                    return parts[0].trim().takeIf { it.isNotEmpty() }
                }
            }
        }
        return null
    }

    val head = File(gitDir, "HEAD").takeIf { it.isFile }?.readText()?.trim().orEmpty()
    if (head.isEmpty()) return null
    val branch: String?
    val fullHash: String?
    if (head.startsWith("ref:")) {
        val refPath = head.removePrefix("ref:").trim()
        if (refPath.isEmpty()) return null
        branch = refPath.removePrefix("refs/heads/").takeIf { refPath.startsWith("refs/heads/") }
        fullHash = resolveRef(refPath)
    } else {
        branch = null
        fullHash = head.takeIf { it.matches(Regex("[0-9a-fA-F]{7,64}")) }
    }
    val shortHash = fullHash?.take(8) ?: return null
    return branch to shortHash
}

val personalVersionSuffix: String? = if (personalBuild) {
    val branch = gitOutput("rev-parse", "--abbrev-ref", "HEAD")
    val arenaBranchHash = branch?.let {
        Regex("^arena/([0-9a-fA-F]+)-").find(it)?.groupValues?.get(1)
    }
    arenaBranchHash
        ?: gitOutput("rev-parse", "--short=8", "HEAD")
        ?: readGitHeadFallback()?.let { (fallbackBranch, fallbackHash) ->
            fallbackBranch?.let {
                Regex("^arena/([0-9a-fA-F]+)-").find(it)?.groupValues?.get(1)
            } ?: fallbackHash
        }
        ?: throw GradleException("personalBuild 需要通过 Git 获取分支短哈希（git 不可用且无法读取 .git/HEAD）")
} else {
    null
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystorePropertiesFile = rootProject.file("signing/keystore.properties")
val keystoreProperties = Properties().apply {
    keystorePropertiesFile.inputStream().use { load(it) }
}

android {
    namespace = "com.screenrotator3.app"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.screenrotator3.app"
        // 目标方案只面向 Android 12（API 31）及以上
        minSdk = 31
        targetSdk = 36
        versionCode = maxChannelVersionCode
        versionName = channelVersionNames.getValue("play")
        buildConfigField("boolean", "WIDGETS_ENABLED", widgetsEnabled.toString())
        manifestPlaceholders["widgetsEnabled"] = widgetsEnabled.toString()
    }

    // 分渠道构建，各渠道独立维护版本记录：
    // Play / 华为保持原名称 Screen Rotation / 屏幕旋转，应用宝使用「屏幕旋转」
    flavorDimensions += "store"
    productFlavors {
        create("play") {
            dimension = "store"
        }
        create("huawei") {
            dimension = "store"
        }
        create("yingyongbao") {
            dimension = "store"
        }
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
            storePassword = keystoreProperties.getProperty("storePassword")
            keyAlias = keystoreProperties.getProperty("keyAlias")
            keyPassword = keystoreProperties.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            // 开启 R8 代码压缩/优化与资源收缩（Google Play 优化建议）
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
        // Jetpack Glance 小部件
        compose = true
        // WIDGETS_ENABLED 开关：控制应用内小部件入口与刷新是否生效
        buildConfig = true
    }

    // 界面语言始终跟随系统：把全部语言资源打进 base，
    // 避免系统语言切换或非 Play 渠道安装时缺少对应的中文资源。
    bundle {
        language {
            enableSplit = false
        }
    }
}

// 本机调试统一使用 -PpersonalBuild 的 release 个人测试包，只保留 release 一种构建与签名；
// 禁用 debug 变体，避免 debug 包（debug.keystore）与 release 包（upload-keystore.jks）
// 签名不同而在同一台手机上互相覆盖安装失败（INSTALL_FAILED_UPDATE_INCOMPATIBLE）。
androidComponents {
    beforeVariants(selector().withBuildType("debug")) { variantBuilder ->
        variantBuilder.enable = false
    }
}

androidComponents {
    onVariants { variant ->
        val channel = variant.flavorName?.takeIf { it in channelNames }
            ?: error("Variant ${variant.name} is not mapped to a version channel")
        val channelVersionName = channelVersionNames.getValue(channel)
        val channelVersionCode = channelVersionCodes.getValue(channel)
        val channelBuildNumber = channelBuildNumbers.getValue(channel)
        // 正式版（release 且未传 -PpersonalBuild）：versionName 就是三段 MAJOR.MINOR.PATCH，versionCode 用本渠道值；
        // 非正式版（仅 -PpersonalBuild 个人测试包）：在渠道三段版本号后追加内部构建序号与分支短哈希，versionCode 取各渠道最高值以避免本机跨渠道降级安装失败。
        // 两者都可用 -PversionCode 强制本次产物的 versionCode（例如构建窗口按设备已装版本自动提高）。
        val formalRelease = variant.buildType == "release" && personalVersionSuffix == null
        val nonFormalBaseVersionName = "$channelVersionName.$channelBuildNumber"
        val nonFormalVersionName = if (personalVersionSuffix != null) {
            "$nonFormalBaseVersionName-$personalVersionSuffix"
        } else {
            nonFormalBaseVersionName
        }
        val outputVersionName = forcedVersionName ?: if (formalRelease) channelVersionName else nonFormalVersionName
        val outputVersionCode = if (formalRelease) {
            forcedVersionCode ?: channelVersionCode
        } else {
            forcedVersionCode ?: maxChannelVersionCode
        }
        variant.outputs.forEach { output ->
            output.versionName.set(outputVersionName)
            output.versionCode.set(outputVersionCode)
        }
        val versionNameNote = if (forcedVersionName != null) " (versionName forced: $forcedVersionName)" else ""
        val versionCodeNote = if (formalRelease && forcedVersionCode != null) " (versionCode forced: $forcedVersionCode)" else ""
        logger.lifecycle(
            "Variant ${variant.name} [channel=$channel] versionName: $outputVersionName, versionCode: $outputVersionCode$versionNameNote$versionCodeNote"
        )
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
    // 显式升级 fragment：Google Play 审核提示 play-services-basement 传递引入的
    // androidx.fragment:fragment:1.1.0 已过时，要求 1.2.1+。
    implementation("androidx.fragment:fragment:1.9.2")
    // 显式升级 activity：Play 提示旧包中 play-services-basement 经 fragment:1.1.0 传递引入的
    // androidx.activity:activity:1.0.0 已过时，要求 1.8.0-alpha06+；与 fragment 1.9.2 对齐并保证不再回退。
    implementation("androidx.activity:activity-ktx:1.12.4")
    // Google Play 应用内评价（In-App Review）：仅 play 源集的 InAppReviewPrompt 使用，
    // 只在 play 渠道打进包；用于「使用 5 次后」的自动评价提示，不绑定「给我们评分」按钮。
    add("playImplementation", "com.google.android.play:review:2.0.2")
    // Google Play 应用内更新（In-App Update）：仅 play 源集的 UpdateChecker 使用，
    // 只在 play 渠道打进包；用于「关于 → 检查更新」，其它渠道直接打开 Play 商品页。
    add("playImplementation", "com.google.android.play:app-update:2.1.0")
    // 桌面小部件：Jetpack Glance（AppWidget）+ Material You 动态配色
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.glance:glance-material3:1.1.1")
    // Glance 1.1.1 传递依赖 WorkManager 2.7.1（内部 Room 2.2.5），在 R8 压缩后的 release 包里
    // WorkDatabase 生成类无法实例化会导致启动崩溃；显式升级到仍在维护的 WorkManager 版本。
    implementation("androidx.work:work-runtime-ktx:2.10.5")
}

// 构建产物生成后自动打开其所在目录（资源管理器 / Finder / 文件管理器）；
// 传 -PopenBuildOutput=false 可关闭，适合 CI 或不需要自动弹窗时使用。
val autoOpenBuildOutput = providers.gradleProperty("openBuildOutput").orNull
    ?.let { !it.equals("false", ignoreCase = true) } ?: true

androidComponents {
    onVariants { variant ->
        val buildType = variant.buildType ?: error("Variant ${variant.name} has no build type")
        val variantTitle = variant.name.replaceFirstChar { it.uppercaseChar() }
        val outputDirs = mapOf(
            // 最终 APK 输出目录：有渠道时在 outputs/apk/<渠道>/<构建类型>，否则在 outputs/apk/<构建类型>
            "package$variantTitle" to layout.buildDirectory.dir(
                variant.flavorName?.takeIf { it.isNotEmpty() }
                    ?.let { "outputs/apk/$it/$buildType" }
                    ?: "outputs/apk/$buildType"
            ),
            // 最终 AAB 输出目录：outputs/bundle/<variantName>
            "bundle$variantTitle" to layout.buildDirectory.dir("outputs/bundle/${variant.name}")
        )
        if (!autoOpenBuildOutput) return@onVariants
        outputDirs.forEach { (taskName, outputDirProvider) ->
            tasks.matching { it.name == taskName }.configureEach {
                val outputDir = outputDirProvider.get().asFile
                doLast {
                    if (!outputDir.isDirectory) return@doLast
                    val osName = System.getProperty("os.name").orEmpty()
                    val command = when {
                        osName.startsWith("Windows", ignoreCase = true) ->
                            listOf("explorer.exe", outputDir.absolutePath)
                        osName.startsWith("Mac", ignoreCase = true) ->
                            listOf("open", outputDir.absolutePath)
                        else -> listOf("xdg-open", outputDir.absolutePath)
                    }
                    try {
                        ProcessBuilder(command).start()
                        logger.lifecycle("Build output directory opened: ${outputDir.absolutePath}")
                    } catch (e: Exception) {
                        logger.warn("Failed to open build output directory: ${outputDir.absolutePath} (${e.message})")
                    }
                }
            }
        }
    }
}
