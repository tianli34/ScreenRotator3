import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

val appVersionPropertiesFile = rootProject.file("version.properties")
val appVersionProperties = Properties().apply {
    appVersionPropertiesFile.inputStream().use { load(it) }
}
// 构建时可用 -PversionCode=N（N 为正整数）强制指定正式版产物的 versionCode，
// 不自增、不改动 version.properties；只对正式版（release 且未传 -PpersonalBuild）生效。
val versionCodeOverride = providers.gradleProperty("versionCode").orNull?.trim()?.takeIf { it.isNotEmpty() }
val forcedVersionCode = versionCodeOverride?.let { raw ->
    raw.toIntOrNull()?.takeIf { it > 0 }
        ?: error("-PversionCode must be a positive integer, got '$raw'")
}
val storedVersionCode = appVersionProperties.getProperty("versionCode")?.trim()?.toIntOrNull()?.takeIf { it > 0 }
    ?: error("version.properties must define a positive integer versionCode")
val appVersionName = appVersionProperties.getProperty("versionName")
    ?.takeIf { it.matches(Regex("\\d+\\.\\d+\\.\\d+\\.\\d+")) }
    ?: error("version.properties versionName must use MAJOR.MINOR.PATCH.BUILD (for example 1.0.2.9)")

// 个人测试包：只有构建时显式传 -PpersonalBuild（或 -PpersonalBuild=true），才把分支短哈希拼到 versionName 末尾，
// 方便在个人手机上区分各分支安装包；商店发布构建不要传这个参数。
val personalBuildFlag = providers.gradleProperty("personalBuild").orNull
val personalBuild = personalBuildFlag != null && !personalBuildFlag.equals("false", ignoreCase = true)

// 正式版（release 且未传 -PpersonalBuild）写入 APK/AAB 的 versionName 只保留三段 MAJOR.MINOR.PATCH；
// 非正式版（debug 或 -PpersonalBuild）保留完整的四段 MAJOR.MINOR.PATCH.BUILD（个人包再追加分支短哈希）。
val releaseVersionName = appVersionName.split('.').take(3).joinToString(".")

fun gitOutput(vararg args: String): String? = try {
    val process = ProcessBuilder(listOf("git") + args)
        .directory(rootDir)
        .redirectErrorStream(true)
        .start()
    val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
    if (process.waitFor() == 0) output else null
} catch (_: Exception) {
    null
}

val personalVersionSuffix: String? = if (personalBuild) {
    val branch = gitOutput("rev-parse", "--abbrev-ref", "HEAD")
    val arenaBranchHash = branch?.let {
        Regex("^arena/([0-9a-fA-F]+)-").find(it)?.groupValues?.get(1)
    }
    arenaBranchHash
        ?: gitOutput("rev-parse", "--short=8", "HEAD")
        ?: throw GradleException("personalBuild 需要通过 Git 获取分支短哈希")
} else {
    null
}

val nonFormalVersionName = if (personalVersionSuffix != null) {
    "$appVersionName-$personalVersionSuffix"
} else {
    appVersionName
}

if (personalVersionSuffix != null) {
    logger.lifecycle("Personal build versionName: $nonFormalVersionName")
}

plugins {
    id("com.android.application")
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
        versionCode = storedVersionCode
        versionName = nonFormalVersionName
    }

    // 分渠道构建：Play 保持原名称 Screen Rotation / 屏幕旋转，应用宝使用「安卓屏幕旋转工具」
    flavorDimensions += "store"
    productFlavors {
        create("play") {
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
    }

    // 界面语言始终跟随系统：把全部语言资源打进 base，
    // 避免系统语言切换或非 Play 渠道安装时缺少对应的中文资源。
    bundle {
        language {
            enableSplit = false
        }
    }
}

androidComponents {
    onVariants { variant ->
        // 正式版：APK/AAB 里的 versionName 就是三段版本号；非正式版沿用 defaultConfig 的完整版本号。
        val formalRelease = variant.buildType == "release" && personalVersionSuffix == null
        val versionCodeNote = if (formalRelease && forcedVersionCode != null) " (versionCode forced: $forcedVersionCode)" else ""
        if (formalRelease) {
            variant.outputs.forEach { output ->
                output.versionName.set(releaseVersionName)
                forcedVersionCode?.let { output.versionCode.set(it) }
            }
        }
        logger.lifecycle(
            "Variant ${variant.name} versionName: ${if (formalRelease) releaseVersionName else nonFormalVersionName}$versionCodeNote"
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
}
