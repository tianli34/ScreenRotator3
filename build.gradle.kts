import java.util.Properties

plugins {
    // AGP 9 起内置 Kotlin 支持，不再需要单独声明 org.jetbrains.kotlin.android 插件
    id("com.android.application") version "9.5.3" apply false
}

// Bump the semantic version and the globally monotonic Android versionCode together.
tasks.register("bumpVersion") {
    group = "release"
    description = "Bump versionName (major/minor/patch) and increment the shared versionCode."
    doLast {
        val bump = providers.gradleProperty("bump").orNull
            ?: error("Specify -Pbump=patch, -Pbump=minor, or -Pbump=major")
        require(bump in setOf("major", "minor", "patch")) {
            "Unsupported bump '$bump'; choose major, minor, or patch"
        }
        val versionFile = rootProject.file("version.properties")
        val properties = Properties().apply { versionFile.inputStream().use { load(it) } }
        val parts = properties.getProperty("versionName").split('.').map(String::toInt)
        require(parts.size == 3 && parts.all { it >= 0 }) {
            "versionName must use MAJOR.MINOR.PATCH"
        }
        val (major, minor, patch) = parts
        val nextName = when (bump) {
            "major" -> "${major + 1}.0.0"
            "minor" -> "$major.${minor + 1}.0"
            else -> "$major.$minor.${patch + 1}"
        }
        val nextCode = properties.getProperty("versionCode").toInt() + 1
        versionFile.writeText("# One global sequence shared by all distribution channels using this applicationId.\nversionName=$nextName\nversionCode=$nextCode\n")
        logger.lifecycle("Version bumped to $nextName (versionCode $nextCode). Commit this file before building release artifacts.")
    }
}
