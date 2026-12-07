package frb.axeron.manager.zako.flash

/**
 * ZAKO 阶段二：刷前备份 + 失败一键还原。
 * 原厂镜像落到 /data/adb/zako-backup/，带 sha256 清单，按分区名分目录。
 */
object ZakoBackupManager {

    const val DIR = "/data/adb/zako-backup"

    fun mkdirScript() = "mkdir -p \"$DIR\" && chmod 700 \"$DIR\""

    fun backupScript(partition: String, blockPath: String): String {
        val name = safe(partition)
        return listOf(
            mkdirScript(),
            "TS=\$(date +%Y%m%d-%H%M%S)",
            "OUT=\"$DIR/$name-\$TS.img\"",
            "dd if=\"$blockPath\" of=\"\$OUT\" bs=4m 2>/dev/null || dd if=\"$blockPath\" of=\"\$OUT\"",
            "sha256sum \"\$OUT\" > \"\$OUT.sha256\"",
            "echo \"\$OUT\" > \"$DIR/$name.latest\"",
            "echo \"BACKUP=\$OUT\""
        ).joinToString("\n")
    }

    fun restoreScript(partition: String): String {
        val name = safe(partition)
        return listOf(
            "IMG=\$(cat \"$DIR/$name.latest\" 2>/dev/null)",
            "[ -n \"\$IMG\" ] && [ -f \"\$IMG\" ] || { echo \"NO_BACKUP\"; exit 1; }",
            "sha256sum -c \"\$IMG.sha256\" 2>/dev/null || echo \"WARN: checksum mismatch\"",
            "dd if=\"\$IMG\" of=\"\$TARGET\" bs=4m 2>/dev/null || dd if=\"\$IMG\" of=\"\$TARGET\"",
            "echo \"RESTORED=\$IMG\""
        ).joinToString("\n")
    }

    fun listScript(partition: String): String {
        val name = safe(partition)
        return "ls -1 \"$DIR\" 2>/dev/null | grep '^$name-' || true"
    }

    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9._-]"), "_")
}
