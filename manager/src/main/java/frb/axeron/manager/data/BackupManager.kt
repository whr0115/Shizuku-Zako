package frb.axeron.manager.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import frb.axeron.api.Axeron
import frb.axeron.api.AxeronFileService
import frb.axeron.api.core.AxeronSettings
import frb.axeron.server.Environment
import frb.axeron.shared.AxeronApiConstant
import frb.axeron.shared.PathHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Configuration backup: the user's own selections only.
 *
 * Three independently selectable parts: settings, plugins and the granted-app list.
 * Everything that lives on the server side is streamed through the file service, so it works
 * in both ADB (shell) and root mode without the app needing those permissions itself.
 *
 * The zip can be password protected. The outer zip always has a plain manifest; when encrypted,
 * its only other entry is an AES/GCM sealed copy of the whole inner zip. No third-party library:
 * PBKDF2 + AES-GCM ship with Android. Old unencrypted backups stay readable.
 */
object BackupManager {

    const val FORMAT = "axeron-backup"
    const val VERSION = 2

    const val PART_SETTINGS = "settings"
    const val PART_PLUGINS = "plugins"
    const val PART_APPS = "apps"
    val ALL_PARTS = listOf(PART_SETTINGS, PART_PLUGINS, PART_APPS)

    const val ERR_PASSWORD_REQUIRED = "password_required"
    const val ERR_PASSWORD_WRONG = "password_wrong"

    private const val MANIFEST = "manifest.json"
    private const val PAYLOAD = "payload.bin"
    private const val SETTINGS_JSON = "settings.json"
    private const val APPS_TXT = "apps.txt"
    private const val PERMISSION_JSON = "ax_permission.json"
    private const val PLUGIN_PREFIX = "plugins/"
    private const val SHORTCUT_PREFIX = "shortcuts/"

    private const val MAX_FILES = 2000
    private const val MAX_SINGLE_FILE = 64L * 1024 * 1024
    private const val MAX_TOTAL = 128L * 1024 * 1024
    private const val MAX_DEPTH = 12

    private const val ITERATIONS = 20_000
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128
    private val KDF_NAME = runCatching {
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        "PBKDF2WithHmacSHA256"
    }.getOrDefault("PBKDF2WithHmacSHA1")

    data class Inspect(
        val valid: Boolean,
        val parts: Set<String> = emptySet(),
        val pluginFiles: Int = 0,
        val apps: Int = 0,
        val created: Long = 0L,
        val encrypted: Boolean = false,
        val error: String = ""
    )

    data class Summary(
        val ok: Boolean,
        val parts: Set<String> = emptySet(),
        val pluginFiles: Int = 0,
        val apps: Int = 0,
        val warnings: List<String> = emptyList(),
        val error: String = ""
    )

    // ------------------------------------------------------------------ paths

    private fun isRoot(): Boolean =
        runCatching { Axeron.getAxeronInfo().isRoot() }.getOrDefault(false)

    private fun parentDir() =
        PathHelper.getWorkingPath(isRoot(), AxeronApiConstant.folder.PARENT)

    private fun pluginsDir() =
        PathHelper.getWorkingPath(isRoot(), AxeronApiConstant.folder.PARENT_PLUGIN)

    private fun appsFile() = File(
        PathHelper.getWorkingPath(isRoot(), AxeronApiConstant.folder.PARENT_BINARY),
        "added_apps.txt"
    )

    private fun permissionFile() = File(parentDir(), PERMISSION_JSON)
    private fun flagFile(name: String) = File(parentDir(), name)
    private fun shortcutDir(context: Context) = File(context.filesDir, "webui_shortcuts")

    // ------------------------------------------------------------------ prefs

    private fun prefsList(context: Context): List<Pair<String, SharedPreferences>> {
        val list = mutableListOf<Pair<String, SharedPreferences>>()
        runCatching { list += "settings" to AxeronSettings.getPreferences() }
        for (name in listOf("plugin_settings", "privilege_prefs", "apps_prefs")) {
            runCatching {
                list += name to context.getSharedPreferences(name, Context.MODE_PRIVATE)
            }
        }
        return list
    }

    private fun encodePrefs(p: SharedPreferences): JSONObject = JSONObject().apply {
        for ((key, value) in p.all) {
            val entry = JSONObject()
            when (value) {
                is Boolean -> entry.put("t", "b").put("v", value)
                is Int -> entry.put("t", "i").put("v", value)
                is Long -> entry.put("t", "l").put("v", value)
                is Float -> entry.put("t", "f").put("v", value.toDouble())
                is String -> entry.put("t", "s").put("v", value)
                is Set<*> -> entry.put("t", "set")
                    .put("v", JSONArray(value.mapNotNull { it?.toString() }))
                else -> continue
            }
            put(key, entry)
        }
    }

    private fun restorePrefs(p: SharedPreferences, obj: JSONObject) {
        val editor = p.edit()
        editor.clear()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val entry = runCatching { obj.getJSONObject(key) }.getOrNull() ?: continue
            when (entry.optString("t")) {
                "b" -> editor.putBoolean(key, entry.optBoolean("v"))
                "i" -> editor.putInt(key, entry.optInt("v"))
                "l" -> editor.putLong(key, entry.optLong("v"))
                "f" -> editor.putFloat(key, entry.optDouble("v").toFloat())
                "s" -> editor.putString(key, entry.optString("v"))
                "set" -> {
                    val arr = entry.optJSONArray("v") ?: JSONArray()
                    val set = LinkedHashSet<String>()
                    for (i in 0 until arr.length()) set += arr.optString(i)
                    editor.putStringSet(key, set)
                }
            }
        }
        editor.apply()
    }

    // ------------------------------------------------------------------ server files

    private fun readServerFile(path: String): ByteArray? = runCatching {
        val fs = Axeron.newFileService() ?: return@runCatching null
        if (!fs.exists(path)) return@runCatching null
        fs.setFileInputStream(path).use { it.readBytes() }
    }.getOrNull()

    private fun writeServerFile(path: String, data: ByteArray): Boolean = runCatching {
        val fs = Axeron.newFileService() ?: return@runCatching false
        val session = fs.getStreamSession(path, true, false) ?: return@runCatching false
        session.outputStream.use { it.write(data) }
        true
    }.getOrDefault(false)

    private fun collectFiles(
        fs: AxeronFileService,
        dir: File,
        depth: Int = 0,
        visited: MutableSet<String> = HashSet(),
        out: MutableList<Triple<String, String, Long>> = ArrayList()
    ): MutableList<Triple<String, String, Long>> {
        if (depth > MAX_DEPTH || out.size >= MAX_FILES) return out
        val canonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
        if (!visited.add(canonical)) return out
        val stats = runCatching { fs.getDirectories(dir.absolutePath) }.getOrDefault(emptyList())
        for (st in stats) {
            if (out.size >= MAX_FILES) break
            val path = st.path ?: continue
            if (st.isDirectory) {
                collectFiles(fs, File(path), depth + 1, visited, out)
            } else if (st.isFile) {
                val rel = path.removePrefix(dir.absolutePath).trimStart('/')
                if (rel.isBlank() || rel.contains("..")) continue
                if (st.length in 0..MAX_SINGLE_FILE) out += Triple(path, rel, st.length)
            }
        }
        return out
    }

    // ------------------------------------------------------------------ crypto

    private fun deriveKey(password: CharArray, salt: ByteArray, kdf: String) =
        SecretKeySpec(
            SecretKeyFactory.getInstance(kdf)
                .generateSecret(PBEKeySpec(password, salt, ITERATIONS, KEY_BITS)).encoded,
            "AES"
        )

    private data class Sealed(val params: JSONObject, val blob: ByteArray)

    private fun seal(plain: ByteArray, password: String): Sealed {
        val random = SecureRandom()
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            deriveKey(password.toCharArray(), salt, KDF_NAME),
            GCMParameterSpec(TAG_BITS, iv)
        )
        val ct = cipher.doFinal(plain)
        val params = JSONObject()
            .put("encrypted", true)
            .put("kdf", KDF_NAME)
            .put("iterations", ITERATIONS)
            .put("salt", android.util.Base64.encodeToString(salt, android.util.Base64.NO_WRAP))
            .put("iv", android.util.Base64.encodeToString(iv, android.util.Base64.NO_WRAP))
        return Sealed(params, salt + iv + ct)
    }

    private fun open(blob: ByteArray, password: String, kdf: String): ByteArray {
        require(blob.size > 28) { "bad payload" }
        val salt = blob.copyOfRange(0, 16)
        val iv = blob.copyOfRange(16, 28)
        val ct = blob.copyOfRange(28, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            deriveKey(password.toCharArray(), salt, kdf),
            GCMParameterSpec(TAG_BITS, iv)
        )
        return cipher.doFinal(ct)
    }

    // ------------------------------------------------------------------ zip helpers

    private fun buildZip(entries: Map<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun readZip(data: ByteArray): Map<String, ByteArray> {
        val map = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(data).buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                if (!entry.isDirectory && !name.contains("..") && !name.startsWith("/")) {
                    map[name] = zip.readBytes()
                }
                zip.closeEntry()
            }
        }
        return map
    }

    // ------------------------------------------------------------------ export

    suspend fun export(
        context: Context,
        uri: Uri,
        requested: Set<String>,
        password: String? = null
    ): Summary = withContext(Dispatchers.IO) {
        val warnings = mutableListOf<String>()
        val fs = Axeron.newFileService()
        val serverUp = fs != null
        if (!serverUp) warnings += "server"

        val parts = LinkedHashSet<String>()
        if (PART_SETTINGS in requested) parts += PART_SETTINGS
        if (PART_PLUGINS in requested && serverUp) parts += PART_PLUGINS
        if (PART_APPS in requested && serverUp) parts += PART_APPS

        val pluginFiles = if (PART_PLUGINS in parts && fs != null) {
            collectFiles(fs, pluginsDir())
        } else emptyList()
        val appsBytes = if (PART_APPS in parts) readServerFile(appsFile().absolutePath) else null
        val permissionBytes =
            if (PART_APPS in parts) readServerFile(permissionFile().absolutePath) else null
        val appsCount = appsBytes?.decodeToString()?.lines()?.count { it.isNotBlank() } ?: 0
        val settingsJson = if (PART_SETTINGS in parts) buildSettingsJson(context, serverUp) else null
        val shortcutFiles = if (PART_SETTINGS in parts) {
            runCatching {
                shortcutDir(context).listFiles()?.filter { it.isFile }
                    ?.map { it.name to it.readBytes() }
            }.getOrNull().orEmpty()
        } else emptyList()

        val manifest = JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("created", System.currentTimeMillis())
            .put("parts", JSONArray(parts.toList()))
            .put("pluginFiles", pluginFiles.size)
            .put("apps", appsCount)

        val content = LinkedHashMap<String, ByteArray>()
        settingsJson?.let { content[SETTINGS_JSON] = it.toString().toByteArray() }
        appsBytes?.let { content[APPS_TXT] = it }
        permissionBytes?.let { content[PERMISSION_JSON] = it }
        for ((name, data) in shortcutFiles) content[SHORTCUT_PREFIX + name] = data

        var total = 0L
        for ((abs, rel, _) in pluginFiles) {
            if (total > MAX_TOTAL) { warnings += "too_large"; break }
            val data = readServerFile(abs) ?: continue
            total += data.size
            content[PLUGIN_PREFIX + rel] = data
        }

        return@withContext runCatching {
            val outer = LinkedHashMap<String, ByteArray>()
            val sealed = if (password.isNullOrBlank()) null else seal(buildZip(content), password)
            if (sealed != null) {
                sealed.params.keys().forEach { k -> manifest.put(k, sealed.params.get(k)) }
                outer[MANIFEST] = manifest.toString().toByteArray()
                outer[PAYLOAD] = sealed.blob
            } else {
                outer[MANIFEST] = manifest.toString().toByteArray()
                outer.putAll(content)
            }
            val out = context.contentResolver.openOutputStream(uri)
                ?: error("Cannot open the destination")
            ZipOutputStream(out.buffered()).use { zip ->
                for ((name, data) in outer) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(data)
                    zip.closeEntry()
                }
            }
            Summary(true, parts, pluginFiles.size, appsCount, warnings)
        }.getOrElse { Summary(false, parts, error = it.message ?: "export failed") }
    }

    private fun buildSettingsJson(context: Context, serverUp: Boolean): JSONObject {
        val prefs = JSONObject()
        for ((name, p) in prefsList(context)) prefs.put(name, encodePrefs(p))

        val flags = JSONObject()
        if (serverUp) {
            for (name in listOf(
                AxeronApiConstant.folder.STEALTH,
                AxeronApiConstant.folder.STOP_PLUGINS_WITH_SERVER
            )) {
                flags.put(
                    name,
                    runCatching { Axeron.newFileService()?.exists(flagFile(name).absolutePath) == true }
                        .getOrDefault(false)
                )
            }
        }
        val env = JSONObject()
        if (serverUp) {
            runCatching {
                Axeron.getEnvironment(AxeronApiConstant.server.TYPE_NEW_ENV)?.envMap?.forEach {
                    env.put(it.key, it.value)
                }
            }
        }
        val shizuku = if (serverUp) {
            runCatching { Axeron.getShizukuService() != null }.getOrDefault(false)
        } else false

        return JSONObject().put("prefs", prefs).put("flags", flags)
            .put("env", env).put("shizuku", shizuku)
    }

    // ------------------------------------------------------------------ inspect

    suspend fun inspect(context: Context, uri: Uri): Inspect = withContext(Dispatchers.IO) {
        runCatching {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalArgumentException("cannot open backup")
            val entries = readZip(input.readBytes())
            val raw = entries[MANIFEST] ?: throw IllegalArgumentException("missing manifest")
            val m = JSONObject(String(raw, Charsets.UTF_8))
            if (m.optString("format") != FORMAT || m.optInt("version") > VERSION || m.optInt("version") < 1) {
                throw IllegalArgumentException("unsupported format")
            }
            val parts = LinkedHashSet<String>()
            val arr = m.optJSONArray("parts") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val p = arr.optString(i)
                if (p in ALL_PARTS) parts += p
            }
            val encrypted = m.optBoolean("encrypted")
            val pluginFiles = if (encrypted) m.optInt("pluginFiles")
            else entries.keys.count { it.startsWith(PLUGIN_PREFIX) }.takeIf { it > 0 }
                ?: m.optInt("pluginFiles")
            val apps = if (encrypted) m.optInt("apps")
            else entries[APPS_TXT]?.let {
                String(it, Charsets.UTF_8).lines().count { line -> line.isNotBlank() }
            } ?: m.optInt("apps")
            Inspect(
                valid = true,
                parts = parts,
                pluginFiles = pluginFiles,
                apps = apps,
                created = m.optLong("created"),
                encrypted = encrypted
            )
        }.getOrElse { Inspect(false, error = it.message ?: "read failed") }
    }

    // ------------------------------------------------------------------ import

    suspend fun import(
        context: Context,
        uri: Uri,
        requested: Set<String>,
        password: String? = null
    ): Summary = withContext(Dispatchers.IO) {
        val warnings = mutableListOf<String>()
        if (Axeron.newFileService() == null) warnings += "server"
        val done = LinkedHashSet<String>()
        var pluginFiles = 0
        var apps = 0

        val result = runCatching {
            val input = context.contentResolver.openInputStream(uri)
                ?: error("Cannot open the backup")
            val outer = readZip(input.readBytes())
            val raw = outer[MANIFEST] ?: error("missing manifest")
            val m = JSONObject(String(raw, Charsets.UTF_8))

            val entries = if (m.optBoolean("encrypted")) {
                if (password.isNullOrBlank()) {
                    return@runCatching Summary(false, error = ERR_PASSWORD_REQUIRED)
                }
                val blob = outer[PAYLOAD] ?: error("missing payload")
                val kdf = m.optString("kdf", KDF_NAME)
                val inner = try {
                    open(blob, password, kdf)
                } catch (e: Exception) {
                    return@runCatching Summary(false, error = ERR_PASSWORD_WRONG)
                }
                readZip(inner)
            } else outer

            for ((name, data) in entries) {
                if (name.contains("..") || name.startsWith("/")) continue
                when {
                    name == MANIFEST -> Unit
                    name == SETTINGS_JSON && PART_SETTINGS in requested -> {
                        val obj = runCatching {
                            JSONObject(String(data, Charsets.UTF_8))
                        }.getOrNull()
                        if (obj != null) {
                            restoreSettings(context, obj, Axeron.newFileService() != null)
                            done += PART_SETTINGS
                        }
                    }
                    name.startsWith(SHORTCUT_PREFIX) && PART_SETTINGS in requested -> {
                        val sub = name.removePrefix(SHORTCUT_PREFIX)
                        val dir = shortcutDir(context).apply { mkdirs() }
                        val dest = File(dir, sub)
                        if (dest.canonicalPath.startsWith(dir.canonicalPath)) {
                            dest.writeBytes(data)
                        }
                    }
                    name == APPS_TXT && PART_APPS in requested -> {
                        if (writeServerFile(appsFile().absolutePath, data)) {
                            apps = String(data, Charsets.UTF_8).lines().count { it.isNotBlank() }
                            done += PART_APPS
                        } else warnings += "apps"
                    }
                    name == PERMISSION_JSON && PART_APPS in requested -> {
                        if (!writeServerFile(permissionFile().absolutePath, data)) {
                            warnings += "permission"
                        }
                    }
                    name.startsWith(PLUGIN_PREFIX) && PART_PLUGINS in requested -> {
                        val base = pluginsDir()
                        val dest = File(base, name.removePrefix(PLUGIN_PREFIX))
                        if (dest.canonicalPath.startsWith(base.canonicalPath)) {
                            if (writeServerFile(dest.absolutePath, data)) {
                                pluginFiles++
                                done += PART_PLUGINS
                            } else warnings += "plugin"
                        }
                    }
                }
            }
            Summary(true, done, pluginFiles, apps, warnings.distinct())
        }
        result.getOrElse { Summary(false, done, error = it.message ?: "import failed") }
    }

    private fun restoreSettings(context: Context, obj: JSONObject, serverUp: Boolean) {
        val prefs = obj.optJSONObject("prefs")
        if (prefs != null) {
            for ((name, p) in prefsList(context)) {
                prefs.optJSONObject(name)?.let { runCatching { restorePrefs(p, it) } }
            }
        }
        if (serverUp) {
            val flags = obj.optJSONObject("flags")
            if (flags != null) {
                val fs = Axeron.newFileService()
                val keys = flags.keys()
                while (keys.hasNext()) {
                    val name = keys.next()
                    val on = flags.optBoolean(name)
                    val path = flagFile(name).absolutePath
                    runCatching {
                        if (on) fs?.createNewFile(path) else fs?.delete(path)
                    }
                }
            }
            val env = obj.optJSONObject("env")
            if (env != null) {
                val map = LinkedHashMap<String, String>()
                val keys = env.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    map[k] = env.optString(k)
                }
                runCatching {
                    Axeron.requireService().setNewEnvironment(Environment(map, true))
                }
            }
            runCatching { Axeron.enableShizukuService(obj.optBoolean("shizuku")) }
            runCatching {
                val p = AxeronSettings.getPreferences()
                if (p.contains(AxeronSettings.PREFER_SYSTEM_BINARIES)) {
                    Axeron.setPreferSystemBinaries(
                        p.getBoolean(AxeronSettings.PREFER_SYSTEM_BINARIES, false)
                    )
                }
            }
        }
    }
}
