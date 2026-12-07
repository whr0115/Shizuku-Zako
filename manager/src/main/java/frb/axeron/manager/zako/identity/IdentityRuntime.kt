package frb.axeron.manager.zako.identity

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/**
 * ZAKO：超级管理员身份的并存层。
 *
 * 设计红线：本 App **绝不**调用 dpm set-device-owner 把自己设成 Device Owner。
 * DHizuku 保持它的设备所有者身份；ADB / shell 服务是另一个独立进程与 binder，
 * 两者天然可以同时存在（就像手机上同时装 Shizuku 和 Dhizuku）。
 * 这里只做「探测 + 引导授权」，不抢不覆盖。
 */
object IdentityRuntime {

    const val ADB = "adb"
    const val ROOT = "root"
    const val OWNER = "device_owner"
    const val ADB_OWNER = "adb_and_owner"

    const val DHIZUKU_PACKAGE = "com.rosan.dhizuku"
    const val ACTIVATE_COMMAND =
        "adb shell dpm set-device-owner com.rosan.dhizuku/.server.DhizukuDAReceiver"

    /** 只记录选择，不在此处启动/停止任何服务，避免破坏 AxManager 自己的服务生命周期。 */
    fun apply(mode: String, context: Context) {
        context.getSharedPreferences("zako_identity", Context.MODE_PRIVATE)
            .edit()
            .putString("mode", mode)
            .putBoolean("adb_wanted", mode == ADB || mode == ADB_OWNER)
            .putBoolean("owner_wanted", mode == OWNER || mode == ADB_OWNER)
            .putBoolean("root_wanted", mode == ROOT)
            .apply()
    }

    fun isDhizukuInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(DHIZUKU_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /** 反射调用，避免不同 SDK 上 isDeviceOwnerApp 可见性差异导致编译失败。 */
    fun isDhizukuDeviceOwner(context: Context): Boolean = try {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val m = DevicePolicyManager::class.java.getMethod("isDeviceOwnerApp", String::class.java)
        (m.invoke(dpm, DHIZUKU_PACKAGE) as? Boolean) == true
    } catch (_: Throwable) {
        false
    }

    fun openDhizuku(context: Context): Boolean = try {
        val i = context.packageManager.getLaunchIntentForPackage(DHIZUKU_PACKAGE)
            ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(i)
        true
    } catch (_: Throwable) {
        false
    }
}
