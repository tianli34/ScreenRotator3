import java.util.Properties

plugins {
    // AGP 9 起内置 Kotlin 支持，不再需要单独声明 org.jetbrains.kotlin.android 插件
    id("com.android.application") version "9.5.3" apply false
}

// 各渠道独立维护最近一次正式版版本号；正式版 versionName 固定三段 MAJOR.MINOR.PATCH。
// buildNumber 仅用于非正式版（debug / 个人测试包）在 versionName 末尾追加第 4 段内部构建序号。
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
    if (taskName.endsWith("Debug")) return false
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
        // 通用任务（如 build / assemble / assembleDebug / bundleRelease）作用于全部渠道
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

    // -PversionCode=N：强制本次正式版产物的 versionCode，不自增、不改动文件中的 versionCode；
    // 非正式版构建忽略该参数。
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
            val maxOtherCode = channelNames.filter { it != channel }.maxOf { codes.getValue(it) }
            if (currentCode >= maxOtherCode) {
                // 本渠道 versionCode 不低于其它渠道：正式版 versionName 第 3 位 +1（逢 10 进 1：PATCH 到 10 时归零并向 MINOR 进一），
                // versionCode +1，内部构建序号归零。
                val nextMajor = currentName[0]
                var nextMinor = currentName[1]
                var nextPatch = currentName[2] + 1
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
                    messages += "[version] $channel: bumped ${formatVersionName(currentName)} ($currentCode) -> ${formatVersionName(nextName)} ($nextCode)"
                } else {
                    messages += "[version] $channel: bumped ${formatVersionName(currentName)} -> ${formatVersionName(nextName)} (versionCode kept $currentCode in file; forced to $forcedVersionCode by -PversionCode)"
                }
            } else {
                // 本渠道落后于最高版本：正式版 versionName 与 versionCode 均对齐到最高版本渠道，内部构建序号归零。
                val highestChannel = channelNames.maxWithOrNull { a, b ->
                    val byCode = codes.getValue(a).compareTo(codes.getValue(b))
                    if (byCode != 0) byCode else compareVersionNames(versions.getValue(a), versions.getValue(b))
                } ?: error("No channel versions available")
                val highestName = versions.getValue(highestChannel)
                val alignedName = listOf(highestName[0], highestName[1], highestName[2])
                versions[channel] = alignedName.toMutableList()
                buildNumbers[channel] = 0
                if (forcedVersionCode == null) {
                    val alignedCode = codes.getValue(highestChannel)
                    codes[channel] = alignedCode
                    messages += "[version] $channel: aligned ${formatVersionName(currentName)} ($currentCode) -> highest $highestChannel ${formatVersionName(alignedName)} ($alignedCode)"
                } else {
                    messages += "[version] $channel: aligned versionName ${formatVersionName(currentName)} -> $highestChannel ${formatVersionName(alignedName)} (versionCode kept $currentCode in file; forced to $forcedVersionCode by -PversionCode)"
                }
            }
        } else {
            // 非正式版（debug / -PpersonalBuild）：只递增内部构建序号，正式版的 versionName 与 versionCode 均保持不变。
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
