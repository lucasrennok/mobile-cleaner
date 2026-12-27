package com.lucasrennok.cleaner.core.apps

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import com.lucasrennok.cleaner.core.files.Hashes
import com.lucasrennok.cleaner.core.files.toHex
import java.io.File
import java.security.MessageDigest

data class ApkReport(
    val label: String,
    val packageName: String,
    val version: String,
    val sizeBytes: Long,
    val targetSdk: Int,
    val installedVersion: String?,
    val signers: List<String>,
    val sha256: String,
    val risk: RiskReport
) {
    /** Só o código do arquivo aparece no endereço. O arquivo nunca é enviado. */
    val virusTotalUrl: String get() = "https://www.virustotal.com/gui/file/$sha256"
}

/** Lê um APK solto sem instalar. */
class ApkInspector(context: Context) {
    private val packages: PackageManager = context.packageManager

    fun inspect(file: File): ApkReport? {
        val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES or
            PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS
        val info = packages.getPackageArchiveInfo(file.path, flags) ?: return null
        val app = info.applicationInfo ?: return null
        app.sourceDir = file.path
        app.publicSourceDir = file.path
        val installed = installed(info.packageName, flags)
        val signers = signers(info)
        val installedSigners = installed?.let(::signers).orEmpty()
        return ApkReport(
            label = app.loadLabel(packages).toString(),
            packageName = info.packageName,
            version = info.versionName.orEmpty(),
            sizeBytes = file.length(),
            targetSdk = app.targetSdkVersion,
            installedVersion = installed?.versionName,
            signers = signers,
            sha256 = Hashes.sha256(file),
            risk = AppRisk.evaluate(
                AppFacts(
                    requestedPermissions = info.requestedPermissions.orEmpty().toSet() +
                        info.services.orEmpty().mapNotNull { it.permission } + info.receivers.orEmpty().mapNotNull { it.permission },
                    targetSdk = app.targetSdkVersion,
                    debuggable = app.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
                    fromStore = false,
                    sameSignatureAsInstalled = if (signers.isEmpty() || installedSigners.isEmpty()) null else signers.any { it in installedSigners },
                    isDowngrade = installed != null && info.longVersionCode < installed.longVersionCode
                )
            )
        )
    }

    private fun installed(packageName: String, flags: Int): PackageInfo? = try {
        packages.getPackageInfo(packageName, flags)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun signers(info: PackageInfo): List<String> {
        val signing = info.signingInfo ?: return emptyList()
        val certificates = if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
        return certificates.orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toHex() }
    }
}
