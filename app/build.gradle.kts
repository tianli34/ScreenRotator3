import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

val appVersionPropertiesFile = rootProject.file("version.properties")
val appVersionProperties = Properties().apply {
    appVersionPropertiesFile.inputStream().use { load(it) }
}
val appVersionCode = appVersionProperties.getProperty("versionCode").toIntOrNull()
    ?: error("version.properties must define an integer versionCode")
val appVersionName = appVersionProperties.getProperty("versionName")
    ?.takeIf { it.matches(Regex("\\d+\\.\\d+\\.\\d+\\.\\d+")) }
    ?: error("version.properties versionName must use MAJOR.MINOR.PATCH.BUILD (for example 1.0.2.9)")

// 个人测试包：只有构建时显式传 -PpersonalBuild（或 -PpersonalBuild=true），才把分支短哈希拼到 versionName 末尾，
// 方便在个人手机上区分各分支安装包；商店发布构建不要传这个参数。
val personalBuildFlag = providers.gradleProperty("personalBuild").orNull
val personalBuild = personalBuildFlag != null && !personalBuildFlag.equals("false", ignoreCase = true)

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

if (personalVersionSuffix != null) {
    logger.lifecycle("Personal build versionName: $appVersionName-$personalVersionSuffix")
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
        versionCode = appVersionCode
        versionName = if (personalVersionSuffix != null) {
            "$appVersionName-$personalVersionSuffix"
        } else {
            appVersionName
        }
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

    // 应用内可自由切换中英文，不能依赖 Play 按系统语言下发的语言 split：
    // 把全部语言资源打进 base，避免系统语言为英文的设备选「简体中文」时缺 zh 资源。
    bundle {
        language {
            enableSplit = false
        }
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
