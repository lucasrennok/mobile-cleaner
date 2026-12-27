package com.lucasrennok.cleaner.core.security

import com.lucasrennok.cleaner.core.apps.AppFacts
import com.lucasrennok.cleaner.core.apps.AppGroup
import com.lucasrennok.cleaner.core.apps.AppGroups
import com.lucasrennok.cleaner.core.apps.AppRisk
import com.lucasrennok.cleaner.core.apps.InstalledApp
import com.lucasrennok.cleaner.core.apps.RiskLevel
import com.lucasrennok.cleaner.core.net.LanScanner
import com.lucasrennok.cleaner.core.net.WifiSecurity
import com.lucasrennok.cleaner.core.vigia.VigiaRules
import com.lucasrennok.cleaner.core.vigia.VigiaSnapshot
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    private val today = LocalDate.of(2026, 12, 26)
    private val safe = DeviceFacts(
        hasScreenLock = true, usbDebugging = false, developerOptions = false, storageEncrypted = true, securityPatch = "2026-11-05", rootSigns = emptyList(),
        accessibilityApps = emptyList(), notificationReaders = emptyList(), deviceAdmins = emptyList(), userCertificates = 0, wifiSecurity = WifiSecurity.WPA3,
        vpnActive = false, riskyApps = emptyList()
    )

    private fun facts(vararg permissions: String, store: Boolean = false, target: Int = 35) =
        AppFacts(permissions.map { "android.permission.$it" }.toSet(), targetSdk = target, debuggable = false, fromStore = store)

    private fun app(name: String, facts: AppFacts, system: Boolean = false) =
        InstalledApp(name, name, "1", AppGroup.USER, system, 0, null, null, null, 0, true, facts)

    @Test fun `celular em ordem nao tem alerta`() = assertTrue(DeviceAudit.evaluate(safe, today).all { it.severity == Severity.OK })

    @Test fun `cada falha vira aviso com solucao`() {
        val bad = safe.copy(
            hasScreenLock = false, usbDebugging = true, storageEncrypted = false, securityPatch = "2025-01-01", rootSigns = listOf("/system/xbin/su"),
            accessibilityApps = listOf("Golpe"), userCertificates = 1, wifiSecurity = WifiSecurity.OPEN, riskyApps = listOf("X")
        )
        val findings = DeviceAudit.evaluate(bad, today)
        assertEquals(setOf("bloqueio", "root", "depuracao", "cripto", "patch", "acessibilidade", "certificados", "wifi", "apps"), findings.filter { it.severity >= Severity.WARNING }.map { it.id }.toSet())
        assertTrue(findings.filter { it.severity >= Severity.WARNING }.all { it.tip != null })
        assertEquals(findings.map { it.severity }.sortedDescending(), findings.map { it.severity })
        assertEquals(findings.size, findings.map { it.id }.toSet().size)
    }

    @Test fun `atraso da correcao de seguranca`() {
        fun severity(patch: String) = DeviceAudit.evaluate(safe.copy(securityPatch = patch), today).first { it.id == "patch" }.severity
        assertEquals(Severity.OK, severity("2026-09-01"))
        assertEquals(Severity.WARNING, severity("2026-08-01"))
        assertEquals(Severity.DANGER, severity("2025-12-01"))
        assertEquals(Severity.INFO, severity(""))
    }

    @Test fun `trojan bancario tipico e risco alto e app comum nao`() {
        assertEquals(RiskLevel.HIGH, AppRisk.evaluate(facts("BIND_ACCESSIBILITY_SERVICE", "RECEIVE_SMS", "SYSTEM_ALERT_WINDOW")).level)
        assertEquals(RiskLevel.LOW, AppRisk.evaluate(facts("CAMERA", "RECORD_AUDIO", "READ_CONTACTS", store = true)).level)
        assertEquals(RiskLevel.LOW, AppRisk.evaluate(facts("CAMERA")).level)
        assertEquals(RiskLevel.LOW, AppRisk.evaluate(facts("READ_SMS", "RECEIVE_SMS", "SEND_SMS", store = true).copy(isSystem = true)).level)
    }

    @Test fun `apps honestos que pedem muito nao viram risco alto`() {
        // Gerenciador de arquivos, mensageiro e o próprio app, todos instalados por fora da loja.
        val fileManager = facts("REQUEST_INSTALL_PACKAGES", "MANAGE_EXTERNAL_STORAGE", "QUERY_ALL_PACKAGES", "CAMERA")
        assertEquals(RiskLevel.LOW, AppRisk.evaluate(fileManager).level)
        val messenger = facts("CAMERA", "RECORD_AUDIO", "READ_CONTACTS", "SYSTEM_ALERT_WINDOW", "REQUEST_INSTALL_PACKAGES")
        assertEquals(RiskLevel.MEDIUM, AppRisk.evaluate(messenger).level)
        assertEquals(RiskLevel.LOW, AppRisk.evaluate(messenger.copy(isThisApp = true)).level)
        assertEquals(RiskLevel.LOW, AppRisk.evaluate(messenger.copy(sameSignatureAsInstalled = true)).level)
    }

    @Test fun `permissao pedida mas desligada nao conta`() {
        val asked = facts("BIND_ACCESSIBILITY_SERVICE", "RECEIVE_SMS", "SYSTEM_ALERT_WINDOW")
        assertEquals(RiskLevel.LOW, AppRisk.evaluate(asked.copy(activePermissions = emptySet())).level)
        assertEquals(RiskLevel.HIGH, AppRisk.evaluate(asked.copy(activePermissions = setOf(AppRisk.ACCESSIBILITY))).level)
    }

    @Test fun `confiar vale ate o app ganhar uma permissao nova`() {
        val today = app("conhecido", facts("RECEIVE_SMS", "SYSTEM_ALERT_WINDOW"))
        assertTrue(today.needsAttention(emptySet()))
        val trusted = setOf(today.trustKey)
        assertTrue(!today.needsAttention(trusted))
        assertTrue(app("conhecido", facts("RECEIVE_SMS", "SYSTEM_ALERT_WINDOW", "BIND_ACCESSIBILITY_SERVICE")).needsAttention(trusted))
        assertTrue(app("outro", facts("RECEIVE_SMS", "SYSTEM_ALERT_WINDOW")).needsAttention(trusted))
    }

    @Test fun `assinatura diferente e sempre risco alto`() {
        val report = AppRisk.evaluate(facts(store = true).copy(sameSignatureAsInstalled = false))
        assertEquals(RiskLevel.HIGH, report.level)
        assertTrue(report.reasons.first().contains("assinatura"))
    }

    @Test fun `separa os apps e protege os essenciais`() {
        assertEquals(AppGroup.XIAOMI, AppGroups.of("com.miui.gallery", true))
        assertEquals(AppGroup.XIAOMI, AppGroups.of("com.xiaomi.smarthome", false))
        assertEquals(AppGroup.SYSTEM, AppGroups.of("com.android.systemui", true))
        assertEquals(AppGroup.USER, AppGroups.of("com.miuix.falso", false))
        assertEquals("adb shell pm uninstall --user 0 com.miui.analytics", AppGroups.adbCommand("com.miui.analytics"))
        assertNull(AppGroups.adbCommand("com.miui.home"))
        assertNull(AppGroups.adbCommand("com.x; reboot"))
    }

    @Test fun `a busca na rede fica na rede local`() {
        assertEquals(254, LanScanner.neighbours("192.168.0.7").size)
        assertEquals("10.1.2.1", LanScanner.neighbours("10.1.2.3").first())
        listOf("8.8.8.8", "172.32.0.1", "100.64.0.1", "169.254.1.1", "texto", "", "192.168.0", "192.168.0.999").forEach { assertTrue(it, LanScanner.neighbours(it).isEmpty()) }
    }

    @Test fun `o vigia so avisa do que e novo`() {
        val old = app("antigo", facts("BIND_ACCESSIBILITY_SERVICE"))
        val new = app("novo", facts("CAMERA"))
        val fromStore = app("loja", facts("CAMERA", store = true))
        val problem = Finding("bloqueio", Severity.DANGER, "Sem bloqueio", "x", "y")
        val apps = listOf(old, new, fromStore)
        val now = VigiaRules.snapshot(apps, listOf(problem), setOf("a.apk"), lowSpace = true)
        assertTrue(VigiaRules.alerts(null, now, apps, listOf(problem), emptyList()).isEmpty())
        val before = VigiaSnapshot(setOf("antigo"), emptySet(), emptySet(), false)
        val alerts = VigiaRules.alerts(before, now, apps, listOf(problem), emptyList())
        assertEquals(listOf("apps", "security", "files", "cleaner"), alerts.map { it.route })
        assertTrue(alerts.first().title.contains("novo"))
        assertTrue(VigiaRules.alerts(now, now, apps, listOf(problem), emptyList()).isEmpty())
    }
}
