package com.spcrk.app.security

import android.app.AppOpsManager
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.TrafficStats
import android.os.Process
import com.spcrk.app.domain.security.AppUsage
import com.spcrk.app.domain.security.PermissionUsage
import com.spcrk.app.domain.security.SensitivePermissions
import com.spcrk.app.domain.security.UsageRanking
import java.time.LocalDate
import java.time.ZoneId

/** 裝置管理員：僅作為「啟用來源」與防解除安裝，不用來讀取使用者資料。 */
class SparckDeviceAdminReceiver : DeviceAdminReceiver()

/**
 * 安全監控的 Android 資料收集器。
 *
 * 全部包 `runCatching`：沒有授權／沒有可見性時回空資料，不讓畫面崩潰。
 * 這裡只做「可觀測性」：顯示用量、自啟動、權限統計與裝置管理員狀態；
 * **不**攔截其他 App、不修改套件、不 root。
 */
class SecurityInspector(private val context: Context) {

    data class Snapshot(
        val usageAccessGranted: Boolean,
        val deviceAdminActive: Boolean,
        val usage: List<AppUsage>,
        val bootApps: List<String>,
        val permissions: List<PermissionUsage>,
        val network: List<AppUsage>,
        val trafficTotalBytes: Long
    )

    fun adminComponent(): ComponentName = ComponentName(context, SparckDeviceAdminReceiver::class.java)

    fun hasUsageAccess(): Boolean = runCatching {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        )
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    fun deviceAdminActive(): Boolean = runCatching {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        dpm.isAdminActive(adminComponent())
    }.getOrDefault(false)

    /** 今天 00:00 到現在的毫秒界線。 */
    private fun todayStart(): Long =
        LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun labelOf(packageName: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    }.getOrNull().orEmpty()

    fun usageToday(limit: Int = 10): List<AppUsage> = runCatching {
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val stats = manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, todayStart(), System.currentTimeMillis())
            .orEmpty()
        val entries = stats.map { stat ->
            AppUsage(
                packageName = stat.packageName,
                label = labelOf(stat.packageName),
                totalTimeMs = stat.totalTimeInForeground
            )
        }
        UsageRanking.rank(entries, limit)
    }.getOrDefault(emptyList())

    fun bootApps(limit: Int = 30): List<String> = runCatching {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_BOOT_COMPLETED)
        pm.queryBroadcastReceivers(intent, PackageManager.MATCH_ALL)
            .mapNotNull { it.activityInfo?.packageName }
            .distinct()
            .sorted()
            .take(limit)
            .map { labelOf(it).ifBlank { it } }
    }.getOrDefault(emptyList())

    fun sensitivePermissionUsage(limit: Int = 10): List<PermissionUsage> = runCatching {
        val pm = context.packageManager
        val usage = LinkedHashMap<String, Int>()
        SensitivePermissions.DANGEROUS.forEach { permission ->
            usage[permission] = runCatching {
                pm.getPackagesHoldingPermissions(arrayOf(permission), 0).size
            }.getOrDefault(0)
        }
        SensitivePermissions.summarize(usage, limit)
    }.getOrDefault(emptyList())

    /** Wi-Fi 的每 App 流量（今日）；需要「使用狀況存取」授權。 */
    fun networkToday(limit: Int = 5): List<AppUsage> = runCatching {
        val manager = context.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
        val start = todayStart()
        val end = System.currentTimeMillis()
        usageToday(limit).mapNotNull { entry ->
            val uid = runCatching {
                context.packageManager.getApplicationInfo(entry.packageName, 0).uid
            }.getOrNull() ?: return@mapNotNull null

            val stats = runCatching {
                manager.queryDetailsForUid(ConnectivityManager.TYPE_WIFI, null, start, end, uid)
            }.getOrNull() ?: return@mapNotNull null

            var received = 0L
            var transmitted = 0L
            runCatching {
                val bucket = NetworkStats.Bucket()
                while (stats.hasNextBucket()) {
                    stats.getNextBucket(bucket)
                    received += bucket.rxBytes
                    transmitted += bucket.txBytes
                }
            }
            runCatching { stats.close() }
            entry.copy(receivedBytes = received, transmittedBytes = transmitted)
        }
    }.getOrDefault(emptyList())

    fun snapshot(): Snapshot = Snapshot(
        usageAccessGranted = hasUsageAccess(),
        deviceAdminActive = deviceAdminActive(),
        usage = usageToday(),
        bootApps = bootApps(),
        permissions = sensitivePermissionUsage(),
        network = networkToday(),
        trafficTotalBytes = runCatching { TrafficStats.getTotalRxBytes() + TrafficStats.getTotalTxBytes() }.getOrDefault(0L)
    )

    companion object {
        private const val TAG = "SecurityInspector"
    }
}
