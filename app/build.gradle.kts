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
        versionName = appVersionName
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
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
}
