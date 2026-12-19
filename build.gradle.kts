import java.util.Properties

plugins {
    // AGP 9 起内置 Kotlin 支持，不再需要单独声明 org.jetbrains.kotlin.android 插件
    id("com.android.application") version "9.5.3" apply false
}

// Increment once per Gradle invocation that requests an Android build task.
// This runs in the root project before app/build.gradle.kts reads version.properties.
val buildRequested = gradle.startParameter.taskNames.any { requested ->
    val task = requested.substringAfterLast(':')
    task == "build" || task == "assemble" || task.startsWith("assemble") ||
        task == "bundle" || task.startsWith("bundle")
}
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
    val nextName = if (build < 9) {
        "$major.$minor.$patch.${build + 1}"
    } else {
        "$major.$minor.${patch + 1}.0"
    }
    val nextCode = properties.getProperty("versionCode").toIntOrNull()
        ?: error("version.properties must define an integer versionCode")
    require(nextCode < Int.MAX_VALUE) { "versionCode has reached Android's maximum value" }
    properties.setProperty("versionName", nextName)
    properties.setProperty("versionCode", (nextCode + 1).toString())
    versionFile.writeText(
        "# One global sequence shared by all distribution channels using this applicationId.\n" +
            "versionName=$nextName\nversionCode=${nextCode + 1}\n"
    )
    logger.lifecycle("Build version advanced to $nextName (versionCode ${nextCode + 1}).")
}
