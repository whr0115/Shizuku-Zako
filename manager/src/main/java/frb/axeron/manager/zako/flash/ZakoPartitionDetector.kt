package frb.axeron.manager.zako.flash

import android.os.Build

/**
 * ZAKO 阶段二：boot / init_boot 自动探测。
 * 绝不让用户手填分区名；探测结果交给 UI 做二次确认。
 */
object ZakoPartitionDetector {

    data class Candidate(
        val name: String,
        val blockPath: String,
        val reason: String,
        val preferred: Boolean
    )

    data class Result(
        val candidates: List<Candidate>,
        val sdkInt: Int,
        val probeOutput: String
    ) {
        val preferred: Candidate? get() = candidates.firstOrNull { it.preferred } ?: candidates.firstOrNull()
    }

    private const val BY_NAME = "/dev/block/by-name"

    fun probeCommand(): String = listOf(
        "for n in init_boot boot boot_a boot_b; do",
        "  if [ -e \"$BY_NAME/\$n\" ]; then",
        "    echo \"FOUND=\$n\"",
        "    readlink -f \"$BY_NAME/\$n\" 2>/dev/null || echo \"$BY_NAME/\$n\"",
        "  fi",
        "done",
        "echo \"SDK=\$(getprop ro.build.version.sdk)\"",
        "echo \"SLOT=\$(getprop ro.boot.slot_suffix)\""
    ).joinToString("\n")

    fun detect(exec: (String) -> String, sdkInt: Int = Build.VERSION.SDK_INT): Result {
        val out = try { exec(probeCommand()) } catch (t: Throwable) { "" }
        val found = LinkedHashMap<String, String>()
        var path: String? = null
        for (line in out.lines()) {
            val l = line.trim()
            when {
                l.startsWith("FOUND=") -> path = l.removePrefix("FOUND=")
                l.startsWith("/") && path != null -> {
                    found[path] = l
                    path = null
                }
            }
        }
        // 兜底：by-name 读不到时按 SDK 给标准候选
        if (found.isEmpty()) {
            if (sdkInt >= 33) found["init_boot"] = "$BY_NAME/init_boot"
            found["boot"] = "$BY_NAME/boot"
        }
        val preferInitBoot = sdkInt >= 33
        val list = found.map { (name, p) ->
            val preferred = when {
                preferInitBoot && name == "init_boot" -> true
                !preferInitBoot && name == "boot" -> true
                else -> false
            }
            Candidate(
                name = name,
                blockPath = p,
                reason = if (name == "init_boot") "Android 13+ 用 init_boot 装 magiskinit / ksud"
                else "Android 12 及以下用 boot",
                preferred = preferred
            )
        }.sortedByDescending { it.preferred }
        return Result(list, sdkInt, out)
    }
}
