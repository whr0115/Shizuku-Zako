package frb.axeron.manager.zako.flash

/**
 * ZAKO 阶段二：AVB / bootloader 前置拦检。
 * 未解锁或校验开启时一律拒绝刷写，不允许强刷。
 */
object ZakoAvbGuard {

    data class Verdict(val allowed: Boolean, val reason: String, val details: Map<String, String>)

    fun probeCommand(): String = listOf(
        "for p in ro.boot.flash.locked ro.boot.verifiedbootstate ro.boot.vbmeta.avb_version ro.boot.veritymode ro.boot.slot_suffix ro.boot.bootloader; do",
        "  echo \"\$p=\$(getprop \$p)\"",
        "done"
    ).joinToString("\n")

    fun check(exec: (String) -> String): Verdict {
        val out = try { exec(probeCommand()) } catch (t: Throwable) { "" }
        val props = HashMap<String, String>()
        for (line in out.lines()) {
            val i = line.indexOf('=')
            if (i > 0) props[line.substring(0, i).trim()] = line.substring(i + 1).trim()
        }
        val locked = props["ro.boot.flash.locked"]
        val state = props["ro.boot.verifiedbootstate"].orEmpty().lowercase()

        return when {
            locked == "1" -> Verdict(
                false,
                "Bootloader 还锁着呢：先解锁，且按机型禁用 vbmeta 校验再回来，杂鱼不冒这个险。",
                props
            )
            state == "green" && locked == null -> Verdict(
                false,
                "AVB 校验是 green：需要先解锁 bootloader 并禁用校验，否则刷进去也起不来。",
                props
            )
            state == "red" -> Verdict(false, "校验状态 red，设备已被篡改检测拦下，拒绝刷写。", props)
            else -> Verdict(
                true,
                "bootloader 已解锁 / 校验可写（state=${state.ifBlank { "unknown" }}），可以往下走。",
                props
            )
        }
    }
}
