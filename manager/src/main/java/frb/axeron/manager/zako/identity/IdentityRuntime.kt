package frb.axeron.manager.zako.identity

import android.content.Context

/**
 * ZAKO：只记身份，不抢任何系统权限。
 * ADB 与 root 是两条独立通道；root 后端的选择也存这里。
 */
object IdentityRuntime {

    const val ADB = "adb"
    const val ROOT = "root"

    fun apply(mode: String, context: Context) {
        context.getSharedPreferences("zako_identity", Context.MODE_PRIVATE)
            .edit()
            .putString("mode", mode)
            .putBoolean("adb_wanted", mode == ADB)
            .putBoolean("root_wanted", mode == ROOT)
            .apply()
    }
}
