package frb.axeron.manager.zako.root

import com.topjohnwu.superuser.Shell

/**
 * ZAKO 阶段 5：管理器数据层。
 * 一律走 AxManager 已经初始化好的特权 shell（axsh / su），不另起进程、不常驻提权。
 * 每条命令都做多重降级：读不到就返回空，绝不因为某个二进制缺失而崩。
 */
object ZakoRootRepository {

    data class CmdResult(val out: String, val code: Int) {
        val ok: Boolean get() = code == 0
    }

    /** Shell.cmd 的参数按行传，避免多行字符串被当成一条命令。 */
    fun sh(script: String): CmdResult = try {
        val r = Shell.cmd(*script.lines().toTypedArray()).exec()
        val text = (r.out + r.err).joinToString("\n").trim()
        CmdResult(text, r.code)
    } catch (t: Throwable) {
        CmdResult("ERROR: ${t.message}", -1)
    }

    fun status(backend: ZakoBackend): ZakoBackendStatus =
        ZakoBackendProbe.parse(backend, sh(ZakoBackendProbe.command(backend)).out)

    data class AppGrant(val pkg: String, val label: String)

    /** 授权列表：magisk.db 优先用 magisk --sqlite，KSU 用 .allowlist，都读不到就空。 */
    fun apps(backend: ZakoBackend): List<AppGrant> {
        val script = if (backend == ZakoBackend.MAGISK) listOf(
            "magisk --sqlite 'select package_name from policies' 2>/dev/null || sqlite3 /data/adb/magisk.db 'select package_name from policies' 2>/dev/null || true"
        ).joinToString("\n") else listOf(
            "cat /data/adb/ksu/.allowlist 2>/dev/null | cut -d: -f1 || true"
        ).joinToString("\n")
        return sh(script).out.lines()
            .map { it.trim().substringBefore(':').trim() }
            .filter { it.isNotBlank() && !it.startsWith("ERROR") && '.' in it }
            .distinct()
            .map { AppGrant(it, it) }
    }

    fun revoke(backend: ZakoBackend, pkg: String): CmdResult {
        val safe = pkg.replace(Regex("[^A-Za-z0-9._]"), "")
        val script = if (backend == ZakoBackend.MAGISK)
            "magisk --sqlite \"delete from policies where package_name='$safe'\" 2>/dev/null || true"
        else
            "grep -v '^$safe' /data/adb/ksu/.allowlist > /data/adb/ksu/.allowlist.tmp 2>/dev/null && mv /data/adb/ksu/.allowlist.tmp /data/adb/ksu/.allowlist || true"
        return sh(script)
    }

    data class Module(val id: String, val name: String, val version: String,
                      val enabled: Boolean, val description: String)

    /** 模块列表纯读文件，最稳；disable 标记决定启用态。 */
    fun modules(): List<Module> {
        val script = listOf(
            "for d in /data/adb/modules/*; do",
            "  [ -f \"\$d/module.prop\" ] || continue",
            "  echo \"@@ZAKO@@\"",
            "  echo \"ID=\${d##*/}\"",
            "  echo \"STATE=\$( [ -f \"\$d/disable\" ] && echo off || echo on )\"",
            "  cat \"\$d/module.prop\"",
            "done"
        ).joinToString("\n")
        val list = ArrayList<Module>()
        for (block in sh(script).out.split("@@ZAKO@@").drop(1)) {
            val kv = HashMap<String, String>()
            for (line in block.lines()) {
                val l = line.trim(); val i = l.indexOf('=')
                if (i > 0) kv.putIfAbsent(l.substring(0, i).trim(), l.substring(i + 1).trim())
            }
            val id = kv["ID"].orEmpty()
            if (id.isBlank()) continue
            list.add(Module(
                id = id,
                name = kv["name"].orEmpty().ifBlank { id },
                version = kv["version"].orEmpty().ifBlank { "-" },
                enabled = kv["STATE"] != "off",
                description = kv["description"].orEmpty()
            ))
        }
        return list.sortedBy { it.id }
    }

    fun setEnabled(id: String, enabled: Boolean): CmdResult {
        val safe = id.replace(Regex("[^A-Za-z0-9._-]"), "")
        val cmd = if (enabled) "rm -f \"/data/adb/modules/$safe/disable\""
        else "touch \"/data/adb/modules/$safe/disable\""
        return sh(cmd)
    }

    fun remove(id: String): CmdResult {
        val safe = id.replace(Regex("[^A-Za-z0-9._-]"), "")
        return sh("rm -rf \"/data/adb/modules/$safe\"")
    }

    fun logs(backend: ZakoBackend): String {
        val script = if (backend == ZakoBackend.MAGISK) listOf(
            "cat /cache/magisk.log 2>/dev/null | tail -n 120",
            "cat /data/adb/magisk/post-fs-data.log 2>/dev/null | tail -n 60"
        ).joinToString("\n") else listOf(
            "cat /data/adb/ksu/log/*.log 2>/dev/null | tail -n 150",
            "dmesg 2>/dev/null | grep -i kernelsu | tail -n 60 || true"
        ).joinToString("\n")
        val r = sh(script)
        return r.out.ifBlank { "(no log yet)" }
    }

    fun terminal(cmd: String): CmdResult = sh(cmd)

    /** 有没有可用的 root/shell 通道：id -u 能跑通且 uid 是 0 或 2000。 */
    fun shellReady(): Boolean {
        val r = sh("id -u")
        val v = r.out.trim().lines().lastOrNull().orEmpty()
        return v == "0" || v == "2000"
    }
}
