package com.lucasrennok.cleaner.core.apps

import android.accessibilityservice.AccessibilityService
import android.app.AppOpsManager
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class AppGroup(val label: String) { USER("Gerais"), XIAOMI("Xiaomi"), SYSTEM("Sistema") }

data class InstalledApp(
    val packageName: String,
    val label: String,
    val version: String,
    val group: AppGroup,
    val isSystem: Boolean,
    val sizeBytes: Long,
    val cacheBytes: Long?,
    val lastUsedAt: Long?,
    val installer: String?,
    val installedAt: Long,
    val hasLauncher: Boolean,
    val facts: AppFacts
) {
    val risk: RiskReport = AppRisk.evaluate(facts)

    /** A confiança vale para o app como ele está hoje: se ganhar uma permissão nova, o aviso volta. */
    val trustKey: String get() = "$packageName|${risk.signals.sorted().joinToString(",")}"

    fun needsAttention(trusted: Set<String>): Boolean = risk.level != RiskLevel.LOW && trustKey !in trusted
}

object AppGroups {
    private val XIAOMI_PREFIXES = listOf("com.miui.", "com.xiaomi.", "com.mi.", "miui.", "com.duokan.", "com.milink.", "com.mipay.", "com.poco.")
    private val XIAOMI_NAMES = setOf("com.miui", "com.xiaomi", "com.mi", "com.milink", "com.micredit.in", "com.bsp.catchlog")

    /** Remover estes por ADB já deixou celulares Xiaomi sem ligar, então o app nem mostra o comando. */
    private val NEVER_REMOVE = setOf(
        "android", "com.android.systemui", "com.android.settings", "com.android.phone", "com.android.providers.telephony",
        "com.android.providers.settings", "com.android.providers.media", "com.android.shell", "com.android.packageinstaller",
        "com.google.android.packageinstaller", "com.google.android.permissioncontroller", "com.google.android.gms", "com.google.android.gsf",
        "com.google.android.webview", "com.android.vending", "com.miui.home", "com.miui.securitycenter", "com.miui.securitycore",
        "com.miui.system", "com.miui.core", "com.miui.rom", "com.xiaomi.finddevice", "com.xiaomi.account", "com.miui.packageinstaller",
        "com.lbe.security.miui", "com.miui.guardprovider", "com.xiaomi.xmsf"
    )

    fun of(packageName: String, isSystem: Boolean): AppGroup = when {
        packageName in XIAOMI_NAMES || XIAOMI_PREFIXES.any(packageName::startsWith) -> AppGroup.XIAOMI
        isSystem -> AppGroup.SYSTEM
        else -> AppGroup.USER
    }

    fun canSuggestRemoval(packageName: String): Boolean = packageName !in NEVER_REMOVE && !packageName.startsWith("com.android.providers.")

    fun adbCommand(packageName: String): String? =
        if (canSuggestRemoval(packageName) && PACKAGE_PATTERN.matches(packageName)) "adb shell pm uninstall --user 0 $packageName" else null

    private val PACKAGE_PATTERN = Regex("[A-Za-z0-9_.]+")
}

class AppCatalog(private val context: Context) {
    private val packages: PackageManager = context.packageManager

    val hasUsageAccess: Boolean
        get() {
            val ops = context.getSystemService(AppOpsManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= 29) {
                ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            } else {
                @Suppress("DEPRECATION")
                ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            }
            return mode == AppOpsManager.MODE_ALLOWED
        }

    fun load(isActive: () -> Boolean = { true }): List<InstalledApp> {
        val detailed = hasUsageAccess
        val lastUse = if (detailed) lastUse() else emptyMap()
        val special = specialServices()
        val enabled = enabledServices()
        val launchers = launchers()
        return packages.getInstalledPackages(PackageManager.GET_PERMISSIONS)
            .asSequence()
            .takeWhile { isActive() }
            .mapNotNull { info -> info.applicationInfo?.let { read(info, it, stats = if (detailed) stats(it) else null, lastUse[info.packageName], special, enabled, launchers) } }
            .sortedByDescending { it.sizeBytes }
            .toList()
    }

    private fun read(
        info: PackageInfo, app: ApplicationInfo, stats: Pair<Long, Long>?, lastUsedAt: Long?,
        special: Map<String, Set<String>>, enabled: Map<String, Set<String>>, launchers: Set<String>
    ): InstalledApp {
        val isSystem = app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        val installer = installerOf(info.packageName)
        return InstalledApp(
            packageName = info.packageName,
            label = app.loadLabel(packages).toString(),
            version = info.versionName.orEmpty(),
            group = AppGroups.of(info.packageName, isSystem),
            isSystem = isSystem,
            sizeBytes = stats?.first ?: apkSize(app),
            cacheBytes = stats?.second,
            lastUsedAt = lastUsedAt,
            installer = installer,
            installedAt = info.firstInstallTime,
            hasLauncher = info.packageName in launchers,
            facts = AppFacts(
                requestedPermissions = info.requestedPermissions.orEmpty().toSet() + special[info.packageName].orEmpty(),
                activePermissions = granted(info) + enabled[info.packageName].orEmpty(),
                targetSdk = app.targetSdkVersion,
                debuggable = app.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
                fromStore = isSystem || installer in AppRisk.STORES,
                isSystem = isSystem,
                isThisApp = info.packageName == context.packageName
            )
        )
    }

    /** Quem oferece serviço de acessibilidade ou de administrador. Isso não aparece entre as permissões pedidas. */
    private fun specialServices(): Map<String, Set<String>> {
        val accessibility = packages.queryIntentServices(Intent(AccessibilityService.SERVICE_INTERFACE), 0)
            .map { it.serviceInfo.packageName to AppRisk.ACCESSIBILITY }
        val admins = packages.queryBroadcastReceivers(Intent(DeviceAdminReceiver.ACTION_DEVICE_ADMIN_ENABLED), 0)
            .map { it.activityInfo.packageName to AppRisk.DEVICE_ADMIN }
        return (accessibility + admins).groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
    }

    /** Os mesmos serviços, mas só os que o usuário ligou. */
    private fun enabledServices(): Map<String, Set<String>> {
        val accessibility = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(':').filter { '/' in it }.map { it.substringBefore('/') to AppRisk.ACCESSIBILITY }
        val admins = context.getSystemService(DevicePolicyManager::class.java).activeAdmins.orEmpty().map { it.packageName to AppRisk.DEVICE_ADMIN }
        return (accessibility + admins).groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
    }

    private fun launchers(): Set<String> = packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .mapTo(HashSet()) { it.activityInfo.packageName }

    private fun granted(info: PackageInfo): Set<String> {
        val flags = info.requestedPermissionsFlags ?: return emptySet()
        return info.requestedPermissions.orEmpty().filterIndexedTo(HashSet()) { index, _ ->
            flags[index] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
        }
    }

    private fun installerOf(packageName: String): String? = try {
        if (Build.VERSION.SDK_INT >= 30) {
            packages.getInstallSourceInfo(packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            packages.getInstallerPackageName(packageName)
        }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun apkSize(app: ApplicationInfo): Long =
        (listOfNotNull(app.sourceDir) + app.splitSourceDirs.orEmpty()).sumOf { File(it).length() }

    private fun stats(app: ApplicationInfo): Pair<Long, Long>? = try {
        val stats = context.getSystemService(StorageStatsManager::class.java)
            .queryStatsForPackage(StorageManager.UUID_DEFAULT, app.packageName, Process.myUserHandle())
        // dataBytes já inclui o cache.
        (stats.appBytes + stats.dataBytes) to stats.cacheBytes
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    private fun lastUse(): Map<String, Long> {
        val now = System.currentTimeMillis()
        return context.getSystemService(UsageStatsManager::class.java)
            .queryAndAggregateUsageStats(now - TimeUnit.DAYS.toMillis(365), now)
            .mapValues { it.value.lastTimeUsed }
            .filterValues { it > 0 }
    }
}
