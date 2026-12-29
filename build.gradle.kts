import java.util.Properties

plugins {
    // AGP 9 起内置 Kotlin 支持，不再需要单独声明 org.jetbrains.kotlin.android 插件
    id("com.android.application") version "9.5.3" apply false
    // Glance 小部件用 @Composable 编写，需要 Compose 编译器插件（版本与 AGP 9.5.3 内置 Kotlin 2.2.10 对齐）
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10" apply false
}

// 各渠道独立维护最近一次正式版版本号；正式版 versionName 固定三段 MAJOR.MINOR.PATCH。
// buildNumber 仅用于非正式版（带 -PpersonalBuild 的个人测试包）在 versionName 末尾追加第 4 段内部构建序号。
val channelNames = listOf("play", "huawei", "yingyongbao")

fun parseVersionName(raw: String?, source: String): MutableList<Int> {
    val text = raw?.trim() ?: error("$source.versionName is missing")
    val parts = text.split('.').map {
        it.toIntOrNull() ?: error("$source.versionName must contain three numeric components (got '$text')")
    }
    require(parts.size == 3 && parts.all { it >= 0 }) {
        "$source.versionName must use MAJOR.MINOR.PATCH (for example 1.0.2)"
    }
    return parts.toMutableList()
}

fun formatVersionName(parts: List<Int>): String = parts.joinToString(".")

fun compareVersionNames(a: List<Int>, b: List<Int>): Int {
    for (index in 0 until 3) {
        if (a[index] != b[index]) return a[index].compareTo(b[index])
    }
    return 0
}

fun channelFromTask(task: String): String? {
    if (!task.startsWith("assemble") && !task.startsWith("bundle")) return null
    return when {
        task.contains("Yingyongbao", ignoreCase = true) -> "yingyongbao"
        task.contains("Huawei", ignoreCase = true) -> "huawei"
        task.contains("Play", ignoreCase = true) -> "play"
        else -> null
    }
}

val personalBuildRequested = providers.gradleProperty("personalBuild").orNull
    ?.let { !it.equals("false", ignoreCase = true) } ?: false

fun requestsFormalRelease(taskName: String): Boolean {
    if (personalBuildRequested) return false
    return taskName.endsWith("Release") || taskName == "build" || taskName == "assemble" || taskName == "bundle"
}

fun isBuildTask(taskName: String): Boolean {
    return taskName == "build" || taskName == "assemble" || taskName.startsWith("assemble") ||
        taskName == "bundle" || taskName.startsWith("bundle")
}

val requestedChannels = linkedMapOf<String, Boolean>()
for (rawTask in gradle.startParameter.taskNames) {
    val task = rawTask.substringAfterLast(':')
    if (!isBuildTask(task)) continue
    val formal = requestsFormalRelease(task)
    val channel = channelFromTask(task)
    if (channel != null) {
        requestedChannels[channel] = (requestedChannels[channel] ?: false) || formal
    } else {
        // 通用任务（如 build / assemble / bundleRelease）作用于全部渠道
        for (c in channelNames) requestedChannels[c] = (requestedChannels[c] ?: false) || formal
    }
}

if (requestedChannels.isNotEmpty()) {
    val versionFile = rootProject.file("version.properties")
    val properties = Properties().apply { versionFile.inputStream().use { load(it) } }
    val versions = linkedMapOf<String, MutableList<Int>>()
    val codes = linkedMapOf<String, Int>()
    val buildNumbers = linkedMapOf<String, Int>()
    for (channel in channelNames) {
        versions[channel] = parseVersionName(properties.getProperty("$channel.versionName"), channel)
        codes[channel] = properties.getProperty("$channel.versionCode")?.trim()?.toIntOrNull()?.takeIf { it > 0 }
            ?: error("version.properties must define a positive integer $channel.versionCode")
        buildNumbers[channel] = properties.getProperty("$channel.buildNumber")?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
            ?: error("version.properties must define a non-negative integer $channel.buildNumber")
    }

    // -PversionCode=N：强制本次产物的 versionCode（正式版与个人测试包均可用），不自增、不改动文件中的 versionCode；
    // 非正式版构建在 version.properties 中保持原 versionCode，实际产物由 app 模块按该参数覆盖。
    val forcedVersionCode = providers.gradleProperty("versionCode").orNull?.trim()?.takeIf { it.isNotEmpty() }
        ?.let { raw ->
            raw.toIntOrNull()?.takeIf { it > 0 }
                ?: error("-PversionCode must be a positive integer, got '$raw'")
        }

    val messages = mutableListOf<String>()
    // 固定按 play → huawei → yingyongbao 顺序处理；同一次命令打包多个渠道时，后面的渠道会看到前面渠道更新后的最高版本。
    for (channel in channelNames) {
        val formalRelease = requestedChannels[channel] ?: continue
        val currentName = versions.getValue(channel)
        val currentCode = codes.getValue(channel)
        val currentBuildNumber = buildNumbers.getValue(channel)

        if (formalRelease) {
            // 正式版 versionName 以三个渠道中的最高版本为基准，避免任一渠道的版本号低于其它渠道已发布的版本。
            val highestName = versions.values.maxWithOrNull { a, b -> compareVersionNames(a, b) }
                ?.toList() ?: error("No channel versions available")
            val highestCode = codes.values.max()
            val maxOtherCode = channelNames.filter { it != channel }.maxOf { codes.getValue(it) }
            if (currentCode >= maxOtherCode) {
                // 本渠道 versionCode 不低于其它渠道：从三渠道最高 versionName 继续递增（PATCH +1，逢 10 进 1：PATCH 到 10 时归零并向 MINOR 进一），
                // 本渠道 versionCode +1，内部构建序号归零。
                val nextMajor = highestName[0]
                var nextMinor = highestName[1]
                var nextPatch = highestName[2] + 1
                if (nextPatch >= 10) {
                    nextPatch = 0
                    nextMinor += 1
                }
                val nextName = listOf(nextMajor, nextMinor, nextPatch)
                versions[channel] = nextName.toMutableList()
                buildNumbers[channel] = 0
                if (forcedVersionCode == null) {
                    val nextCode = currentCode + 1
                    codes[channel] = nextCode
                    messages += "[version] $channel: bumped from highest ${formatVersionName(highestName)} -> ${formatVersionName(nextName)} (versionCode $currentCode -> $nextCode)"
                } else {
                    messages += "[version] $channel: bumped from highest ${formatVersionName(highestName)} -> ${formatVersionName(nextName)} (versionCode kept $currentCode in file; forced to $forcedVersionCode by -PversionCode)"
                }
            } else {
                // 本渠道 versionCode 落后于其它渠道：versionName 对齐三渠道最高 versionName，versionCode 对齐三渠道最高 versionCode，内部构建序号归零。
                versions[channel] = highestName.toMutableList()
                buildNumbers[channel] = 0
                if (forcedVersionCode == null) {
                    codes[channel] = highestCode
                    messages += "[version] $channel: aligned ${formatVersionName(currentName)} ($currentCode) -> highest ${formatVersionName(highestName)} ($highestCode)"
                } else {
                    messages += "[version] $channel: aligned versionName ${formatVersionName(currentName)} -> highest ${formatVersionName(highestName)} (versionCode kept $currentCode in file; forced to $forcedVersionCode by -PversionCode)"
                }
            }
        } else {
            // 非正式版（-PpersonalBuild）：只递增内部构建序号，正式版的 versionName 与 versionCode 均保持不变。
            val nextBuildNumber = currentBuildNumber + 1
            buildNumbers[channel] = nextBuildNumber
            messages += "[version] $channel: non-formal build -> ${formatVersionName(currentName)}.$nextBuildNumber (versionName ${formatVersionName(currentName)} / versionCode $currentCode unchanged)"
        }
    }

    val content = buildString {
        append("# Per-channel latest formal release versions shared by build.gradle.kts and app/build.gradle.kts.\n")
        append("# versionName is three-part MAJOR.MINOR.PATCH; buildNumber is an internal counter used only by non-formal builds.\n")
        for (channel in channelNames) {
            append("$channel.versionName=${formatVersionName(versions.getValue(channel))}\n")
            append("$channel.versionCode=${codes.getValue(channel)}\n")
            append("$channel.buildNumber=${buildNumbers.getValue(channel)}\n")
        }
    }
    versionFile.writeText(content)
    messages.forEach { logger.lifecycle(it) }
}
