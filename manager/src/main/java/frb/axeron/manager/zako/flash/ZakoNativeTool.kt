package frb.axeron.manager.zako.flash

import android.content.Context
import java.io.File

/**
 * ZAKO 阶段二：随 APK 打包的 magiskboot / ksud 释放器。
 * 二进制由 CI 从 Magisk / KernelSU 官方 Release 取回放进 assets/zako-bin/，
 * 这里只负责释放到私有目录并 chmod 755，不重写、不内置第二份。
 */
object ZakoNativeTool {

    private const val ASSET_DIR = "zako-bin"

    data class Tool(val file: File, val available: Boolean)

    fun install(context: Context, assetName: String): Tool {
        val out = File(context.filesDir, "$ASSET_DIR/$assetName")
        out.parentFile?.mkdirs()
        var ok = true
        try {
            context.assets.open("$ASSET_DIR/$assetName").use { input ->
                out.outputStream().use { input.copyTo(it) }
            }
            Runtime.getRuntime().exec(arrayOf("chmod", "755", out.absolutePath)).waitFor()
        } catch (_: Throwable) {
            ok = false
        }
        return Tool(out, ok && out.length() > 1024)
    }

    fun availableAbi(abi: String) = "magiskboot-$abi"

    fun unpackCommand(tool: File, image: String) =
        "\"${tool.absolutePath}\" unpack \"$image\""

    fun repackCommand(tool: File, original: String, output: String) =
        "\"${tool.absolutePath}\" repack \"$original\" \"$output\""

    fun ksudBootPatchCommand(ksud: File, boot: String) =
        "\"${ksud.absolutePath}\" boot-patch -b \"$boot\""
}
