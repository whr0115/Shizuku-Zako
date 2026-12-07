package frb.axeron.manager.zako.root

/**
 * ZAKO 阶段 3/4：两个 root 后端。
 * 只探测，不改系统状态；判定全靠特权 shell 读出来的实际路径。
 */
enum class ZakoBackend(val id: String, val label: String) {
    MAGISK("magisk", "Magisk"),
    KERNELSU("kernelsu", "KernelSU");

    companion object {
        fun fromId(id: String?): ZakoBackend =
            entries.firstOrNull { it.id == id } ?: MAGISK
    }
}

data class ZakoBackendStatus(
    val backend: ZakoBackend,
    val present: Boolean,
    val version: String,
    val uid: String,
    val moduleCount: Int,
    val appCount: Int,
    val raw: String
)

object ZakoBackendProbe {

    fun magiskCommand(): String = listOf(
        "echo VER=\$(magisk -v 2>/dev/null || echo -)",
        "echo UID=\$(id -u)",
        "echo DIR=\$( [ -d /data/adb/magisk ] && echo yes || echo no )",
        "echo MODS=\$(ls -1 /data/adb/modules 2>/dev/null | grep -v '^lost+found' | wc -l)",
        "echo APPS=\$( [ -f /data/adb/magisk.db ] && (sqlite3 /data/adb/magisk.db 'select count(*) from policies' 2>/dev/null || magisk --sqlite 'select count(*) from policies' 2>/dev/null || echo 0) || echo 0 )"
    ).joinToString("\n")

    fun ksuCommand(): String = listOf(
        "echo VER=\$( [ -x /data/adb/ksu/bin/ksud ] && /data/adb/ksu/bin/ksud --version 2>/dev/null || ksud -V 2>/dev/null || echo - )",
        "echo UID=\$(id -u)",
        "echo DIR=\$( [ -d /data/adb/ksu ] && echo yes || echo no )",
        "echo MODS=\$(ls -1 /data/adb/modules 2>/dev/null | grep -v '^lost+found' | wc -l)",
        "echo APPS=\$( [ -f /data/adb/ksu/.allowlist ] && wc -l < /data/adb/ksu/.allowlist || echo 0 )"
    ).joinToString("\n")

    fun command(backend: ZakoBackend): String =
        if (backend == ZakoBackend.MAGISK) magiskCommand() else ksuCommand()

    fun parse(backend: ZakoBackend, out: String): ZakoBackendStatus {
        val kv = HashMap<String, String>()
        for (line in out.lines()) {
            val i = line.indexOf('=')
            if (i > 0) kv.putIfAbsent(line.substring(0, i).trim(), line.substring(i + 1).trim())
        }
        fun num(k: String) = kv[k]?.trim()?.toIntOrNull() ?: 0
        val present = kv["DIR"] == "yes" ||
            (kv["VER"].orEmpty().isNotBlank() && kv["VER"] != "-")
        return ZakoBackendStatus(
            backend = backend,
            present = present,
            version = kv["VER"].orEmpty().ifBlank { "-" },
            uid = kv["UID"].orEmpty().ifBlank { "-" },
            moduleCount = num("MODS"),
            appCount = num("APPS"),
            raw = out.trim()
        )
    }
}
