import java.util.Properties

plugins {
    // AGP 9 起内置 Kotlin 支持，不再需要单独声明 org.jetbrains.kotlin.android 插件
    id("com.android.application") version "9.5.3" apply false
}

// Increment once per Gradle invocation that requests an Android build task.
// This runs in the root project before app/build.gradle.kts reads version.properties.
val personalBuildRequested = providers.gradleProperty("personalBuild").orNull
    ?.let { !it.equals("false", ignoreCase = true) } ?: false

fun requestsFormalRelease(taskName: String): Boolean {
    if (personalBuildRequested) return false
    val task = taskName.substringAfterLast(':')
    if (task.endsWith("Debug")) return false
    return task.endsWith("Release") || task == "build" || task == "assemble" || task == "bundle"
}

val buildRequested = gradle.startParameter.taskNames.any { requested ->
    val task = requested.substringAfterLast(':')
    task == "build" || task == "assemble" || task.startsWith("assemble") ||
        task == "bundle" || task.startsWith("bundle")
}
val formalReleaseRequested = gradle.startParameter.taskNames.any(::requestsFormalRelease)

if (buildRequested) {
    val versionFile = rootProject.file("version.properties")
    val properties = Properties().apply { versionFile.inputStream().use { load(it) } }
    val parts = properties.getProperty("versionName")
        .split('.')
        .map { it.toIntOrNull() ?: error("versionName must contain four numeric components") }
    require(parts.size == 4 && parts.all { it >= 0 }) {
        "versionName must use MAJOR.MINOR.PATCH.BUILD (for example 1.0.2.9)"
    }
    val (major, minor, patch, build) = parts
    val buildSegmentCount = 20 // 第 4 段 0..19，满 20 进 1 到第 3 段
    val nextName = if (build < buildSegmentCount - 1) {
        "$major.$minor.$patch.${build + 1}"
    } else {
        "$major.$minor.${patch + 1}.0"
    }
    val storedVersionCode = properties.getProperty("versionCode")?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        ?: error("version.properties must define a positive integer versionCode")
    // -PversionCode=N（N 为正整数）：只对正式版构建生效，强制本次产物 versionCode，
    // 不自增、不改动 version.properties 里的值；非正式版（debug / -PpersonalBuild）忽略该参数。
    val forcedVersionCode = providers.gradleProperty("versionCode").orNull?.trim()?.takeIf { it.isNotEmpty() }
        ?.let { raw ->
            raw.toIntOrNull()?.takeIf { it > 0 }
                ?: error("-PversionCode must be a positive integer, got '$raw'")
        }
    val fileVersionCode: Int
    val message: String
    when {
        formalReleaseRequested && forcedVersionCode != null -> {
            fileVersionCode = storedVersionCode
            message = "Build version advanced to $nextName (versionCode forced to $forcedVersionCode by -PversionCode; file unchanged)."
        }
        formalReleaseRequested -> {
            fileVersionCode = storedVersionCode + 1
            message = "Build version advanced to $nextName (versionCode $storedVersionCode -> $fileVersionCode)."
        }
        else -> {
            fileVersionCode = storedVersionCode
            message = "Build version advanced to $nextName (versionCode $storedVersionCode unchanged; not a formal release build)."
        }
    }
    properties.setProperty("versionName", nextName)
    versionFile.writeText(
        "# One global sequence shared by all distribution channels using this applicationId.\n" +
            "versionName=$nextName\n" +
            "versionCode=$fileVersionCode\n"
    )
    logger.lifecycle(message)
}
