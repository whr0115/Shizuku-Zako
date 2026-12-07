package frb.axeron.manager.zako.flash

/**
 * ZAKO 阶段二：把「探测 → 拦检 → 备份 → 打补丁 → 刷入 → 回滚」串成一条带检查点的链。
 * 真正的 shell 执行器由调用方注入（阶段 3 接 AxManager 的 createShell()），
 * 这里保持纯 Kotlin，便于单独编译与复用。
 */
object ZakoFlashEngine {

    data class Step(val name: String, val script: String, val rollback: String? = null)

    data class Plan(
        val partition: String,
        val blockPath: String,
        val steps: List<Step>
    )

    data class Report(
        val ok: Boolean,
        val failedAt: String?,
        val log: List<String>,
        val rolledBack: Boolean
    )

    fun buildPlan(
        partition: String,
        blockPath: String,
        magiskbootPath: String,
        patchedImage: String,
        originalImage: String
    ): Plan {
        val steps = listOf(
            Step("avb", ZakoAvbGuard.probeCommand()),
            Step("probe", ZakoPartitionDetector.probeCommand()),
            Step("backup", ZakoBackupManager.backupScript(partition, blockPath)),
            Step("unpack", "\"$magiskbootPath\" unpack \"$originalImage\""),
            Step("repack", "\"$magiskbootPath\" repack \"$originalImage\" \"$patchedImage\"",
                ZakoBackupManager.restoreScript(partition)),
            // 目标分区以 $TARGET 注入；dd 之前必须已经过 avb 拦检
            Step("flash", "dd if=\"$patchedImage\" of=\"\$TARGET\" bs=4m",
                ZakoBackupManager.restoreScript(partition))
        )
        return Plan(partition, blockPath, steps)
    }

    fun run(plan: Plan, exec: (String) -> String): Report {
        val log = ArrayList<String>()
        val verdict = ZakoAvbGuard.check(exec)
        log.add("AVB: ${verdict.reason}")
        if (!verdict.allowed) return Report(false, "avb", log, false)

        val executed = ArrayList<Step>()
        for (step in plan.steps) {
            if (step.name == "avb") continue
            val script = if (step.name == "flash") {
                "TARGET=\"${plan.blockPath}\"\n" + step.script
            } else step.script
            val out = try { exec(script) } catch (t: Throwable) { "ERROR: ${t.message}" }
            log.add("[${step.name}] ${out.trim().take(400)}")
            executed.add(step)
            if (out.startsWith("ERROR:") || out.contains("NO_BACKUP")) {
                var rolled = false
                for (prev in executed.asReversed()) {
                    prev.rollback?.let { rb ->
                        try { exec("TARGET=\"${plan.blockPath}\"\n$rb"); rolled = true } catch (_: Throwable) {}
                    }
                    if (rolled) break
                }
                return Report(false, step.name, log, rolled)
            }
        }
        return Report(true, null, log, false)
    }
}
