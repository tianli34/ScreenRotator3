import java.util.Properties

plugins {
    // AGP 9 起内置 Kotlin 支持，不再需要单独声明 org.jetbrains.kotlin.android 插件
    id("com.android.application") version "9.5.3" apply false
}

// 各渠道独立维护最近一次正式版版本号；每次正式版构建按渠道更新，详见 docs/release/版本号管理.md。
val channelNames = listOf("play", "huawei", "yingyongbao")
val buildSegmentCount = 10 // 第 4 段 0..9，满 10 进 1 到第 3 段（仅非正式版递增）

fun parseVersionName(raw: String?, source: String): MutableList<Int> {
    val text = raw?.trim() ?: error("$source.versionName is missing")
    val parts = text.split('.').map {
        it.toIntOrNull() ?: error("$source.versionName must contain four numeric components (got '$text')")
    }
    require(parts.size == 4 && parts.all { it >= 0 }) {
        "$source.versionName must use MAJOR.MINOR.PATCH.BUILD (for example 1.0.2.0)"
    }
    return parts.toMutableList()
}

fun formatVersionName(parts: List<Int>): String = parts.joinToString(".")

fun compareVersionNames(a: List<Int>, b: List<Int>): Int {
    for (index in 0 until 4) {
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
    for (channel in channelNames) {
        versions[channel] = parseVersionName(properties.getProperty("$channel.versionName"), channel)
        codes[channel] = properties.getProperty("$channel.versionCode")?.trim()?.toIntOrNull()?.takeIf { it > 0 }
            ?: error("version.properties must define a positive integer $channel.versionCode")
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

        if (formalRelease) {
            val maxOtherCode = channelNames.filter { it != channel }.maxOf { codes.getValue(it) }
            if (currentCode >= maxOtherCode) {
                // 本渠道 versionCode 不低于其它渠道：versionName 第 3 位 +1（第 4 位归零），versionCode +1。
                val nextName = listOf(currentName[0], currentName[1], currentName[2] + 1, 0)
                versions[channel] = nextName.toMutableList()
                if (forcedVersionCode == null) {
                    val nextCode = currentCode + 1
                    codes[channel] = nextCode
                    messages += "[version] $channel: bumped ${formatVersionName(currentName)} ($currentCode) -> ${formatVersionName(nextName)} ($nextCode)"
                } else {
                    messages += "[version] $channel: bumped ${formatVersionName(currentName)} -> ${formatVersionName(nextName)} (versionCode kept $currentCode in file; forced to $forcedVersionCode by -PversionCode)"
                }
            } else {
                // 本渠道落后于最高版本：versionName 与 versionCode 均对齐到最高版本渠道。
                val highestChannel = channelNames.maxWithOrNull { a, b ->
                    val byCode = codes.getValue(a).compareTo(codes.getValue(b))
                    if (byCode != 0) byCode else compareVersionNames(versions.getValue(a), versions.getValue(b))
                } ?: error("No channel versions available")
                val highestName = versions.getValue(highestChannel)
                val alignedName = listOf(highestName[0], highestName[1], highestName[2], 0)
                versions[channel] = alignedName.toMutableList()
                if (forcedVersionCode == null) {
                    val alignedCode = codes.getValue(highestChannel)
                    codes[channel] = alignedCode
                    messages += "[version] $channel: aligned ${formatVersionName(currentName)} ($currentCode) -> highest $highestChannel ${formatVersionName(alignedName)} ($alignedCode)"
                } else {
                    messages += "[version] $channel: aligned versionName ${formatVersionName(currentName)} -> $highestChannel ${formatVersionName(alignedName)} (versionCode kept $currentCode in file; forced to $forcedVersionCode by -PversionCode)"
                }
            }
        } else {
            // 非正式版（debug / -PpersonalBuild）：只递增该渠道 versionName 第 4 位，versionCode 不变。
            val nextName = if (currentName[3] < buildSegmentCount - 1) {
                listOf(currentName[0], currentName[1], currentName[2], currentName[3] + 1)
            } else {
                listOf(currentName[0], currentName[1], currentName[2] + 1, 0)
            }
            versions[channel] = nextName.toMutableList()
            messages += "[version] $channel: ${formatVersionName(currentName)} -> ${formatVersionName(nextName)} (versionCode $currentCode unchanged; not a formal release build)"
        }
    }

    val content = buildString {
        append("# Per-channel latest formal release versions shared by build.gradle.kts and app/build.gradle.kts.\n")
        append("# versionName uses MAJOR.MINOR.PATCH.BUILD; formal releases bump PATCH and reset BUILD to 0, BUILD is only advanced by non-formal builds.\n")
        for (channel in channelNames) {
            append("$channel.versionName=${formatVersionName(versions.getValue(channel))}\n")
            append("$channel.versionCode=${codes.getValue(channel)}\n")
        }
    }
    versionFile.writeText(content)
    messages.forEach { logger.lifecycle(it) }
}
