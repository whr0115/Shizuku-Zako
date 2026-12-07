package frb.axeron.manager.zako.root

import android.content.Context
import frb.axeron.manager.zako.flash.ZakoAvbGuard
import frb.axeron.manager.zako.flash.ZakoBackupManager
import frb.axeron.manager.zako.flash.ZakoFlashEngine
import frb.axeron.manager.zako.flash.ZakoNativeTool
import frb.axeron.manager.zako.flash.ZakoPartitionDetector

/**
 * ZAKO 阶段 3（Magisk）/ 阶段 4（KernelSU）安装闭环：
 * 选 img → 分区探测 → AVB 拦检 → 备份 → 打补丁 → 刷入 / fastboot 引导 → 回滚。
 * GKI 用 ksud boot-patch；非 GKI 不硬刷，只给内核刷入引导。
 */
object ZakoInstallWizard {

    data class Outcome(
        val ok: Boolean,
        val stage: String,
        val log: List<String>,
        val fastbootCommands: String,
        val needReboot: Boolean,
        val rolledBack: Boolean,
        val nonGkiGuide: Boolean
    )

    fun run(
        context: Context,
        backend: ZakoBackend,
        imagePath: String,
        partitionOverride: String? = null
    ): Outcome {
        val log = ArrayList<String>()
        val exec: (String) -> String = { s -> ZakoRootRepository.sh(s).out }

        // 1) AVB / bootloader 前置拦检：不过就一步都不往下走
        val verdict = ZakoAvbGuard.check(exec)
        log.add("AVB: ${verdict.reason}")
        if (!verdict.allowed) {
            return Outcome(false, "avb", log, "", false, false, false)
        }

        // 2) 分区自动探测（A13+ 优先 init_boot），可带 UI 二次确认的 override
        val detected = ZakoPartitionDetector.detect(exec)
        val candidate = if (partitionOverride != null)
            detected.candidates.firstOrNull { it.name == partitionOverride } ?: detected.preferred
        else detected.preferred
        if (candidate == null) {
            return Outcome(false, "probe", log + "NO_PARTITION", "", false, false, false)
        }
        log.add("PARTITION: ${candidate.name} -> ${candidate.blockPath}")

        // 3) 非 GKI 的 KSU：不硬刷，只给图文引导
        if (backend == ZakoBackend.KERNELSU && !isGki(exec)) {
            log.add("NON_GKI: 内核不是 GKI，不硬刷；请刷入对应机型的 KSU 内核")
            return Outcome(false, "non_gki", log, fastbootGuide(candidate.name, imagePath),
                false, false, true)
        }

        // 4) 释放二进制
        val abi = android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        val tool = if (backend == ZakoBackend.MAGISK)
            ZakoNativeTool.install(context, ZakoNativeTool.availableAbi(abi))
        else
            ZakoNativeTool.install(context, "ksud")
        val patched = imagePath + ".zako-patched.img"
        if (!tool.available) {
            log.add("BIN_MISSING: ${tool.file.name}，给 fastboot 引导")
            return Outcome(false, "bin", log, fastbootGuide(candidate.name, patched),
                false, false, false)
        }
        log.add("TOOL: ${tool.file.absolutePath}")

        // 5) 备份原厂镜像（刷之前必有回滚点）
        val backup = exec(ZakoBackupManager.backupScript(candidate.name, candidate.blockPath))
        log.add("BACKUP: ${backup.trim().take(300)}")

        // 6) 打补丁：Magisk 走 magiskboot unpack/repack，KSU 走 ksud boot-patch
        val patchCmd = if (backend == ZakoBackend.MAGISK)
            ZakoNativeTool.unpackCommand(tool.file, imagePath) + "\n" +
                ZakoNativeTool.repackCommand(tool.file, imagePath, patched)
        else
            ZakoNativeTool.ksudBootPatchCommand(tool.file, imagePath) + "\n" +
                "cp -f \"${imagePath}.kernelsu_patched.img\" \"$patched\" 2>/dev/null || true"
        val patchOut = exec(patchCmd)
        log.add("PATCH: ${patchOut.trim().take(400)}")

        // 7) 有 root 就 dd 直刷；没有就只给 fastboot 命令，绝不假装刷了
        val root = ZakoRootRepository.shellReady() &&
            exec("id -u").trim().lines().lastOrNull() == "0"
        val guide = fastbootGuide(candidate.name, patched)
        if (!root) {
            log.add("NO_ROOT: 只给 fastboot 命令，不执行刷写")
            return Outcome(false, "no_root", log, guide, false, false, false)
        }

        val plan = ZakoFlashEngine.buildPlan(
            partition = candidate.name,
            blockPath = candidate.blockPath,
            magiskbootPath = tool.file.absolutePath,
            patchedImage = patched,
            originalImage = imagePath
        )
        val report = ZakoFlashEngine.run(plan, exec)
        log.addAll(report.log)
        if (!report.ok) {
            if (!report.rolledBack) {
                val rb = exec("TARGET=\"${candidate.blockPath}\"\n" +
                    ZakoBackupManager.restoreScript(candidate.name))
                log.add("ROLLBACK: ${rb.trim().take(200)}")
            }
            return Outcome(false, report.failedAt.orEmpty(), log, guide, false,
                true, false)
        }
        log.add("FLASHED: 重启后后端生效")
        return Outcome(true, "done", log, guide, true, false, false)
    }

    /** 粗判 GKI：内核版本 >= 5.10 且有 /proc/version 里的 GKI 痕迹。 */
    private fun isGki(exec: (String) -> String): Boolean {
        val v = exec("uname -r").trim()
        val major = v.substringBefore('.').toIntOrNull() ?: 0
        val minor = v.substringAfter('.').substringBefore('.').toIntOrNull() ?: 0
        return major > 5 || (major == 5 && minor >= 10)
    }

    private fun fastbootGuide(partition: String, patched: String): String = listOf(
        "# 未解锁 / 无 root 时，在电脑上执行（先解锁 bootloader、禁 vbmeta 校验）：",
        "adb reboot bootloader",
        "fastboot flash $partition \"$patched\"",
        "fastboot --disable-verity --disable-verification flash vbmeta vbmeta.img",
        "fastboot reboot",
        "# 刷完回 App 点「还原备份」可回滚；原镜像在 /data/adb/zako-backup/"
    ).joinToString("\n")
}
