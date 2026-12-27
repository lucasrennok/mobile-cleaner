package com.lucasrennok.cleaner.core.security

import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import com.lucasrennok.cleaner.core.apps.InstalledApp
import com.lucasrennok.cleaner.core.apps.RiskLevel
import com.lucasrennok.cleaner.core.net.WifiSecurity
import com.lucasrennok.cleaner.core.reports.count
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

enum class Severity(val label: String) { OK("Certo"), INFO("Saiba"), WARNING("Atenção"), DANGER("Risco") }

data class Finding(
    val id: String,
    val severity: Severity,
    val title: String,
    val explanation: String,
    val tip: String? = null,
    /** Ação de Settings que leva direto ao lugar de resolver. */
    val settingsAction: String? = null
)

data class DeviceFacts(
    val hasScreenLock: Boolean,
    val usbDebugging: Boolean,
    val developerOptions: Boolean,
    val storageEncrypted: Boolean?,
    val securityPatch: String,
    val rootSigns: List<String>,
    val accessibilityApps: List<String>,
    val notificationReaders: List<String>,
    val deviceAdmins: List<String>,
    val userCertificates: Int,
    val wifiSecurity: WifiSecurity?,
    val vpnActive: Boolean,
    val riskyApps: List<String>
)

/** Transforma o estado do aparelho em avisos com solução. Sem dependência do Android, para ser fácil de testar. */
object DeviceAudit {
    fun evaluate(facts: DeviceFacts, today: LocalDate): List<Finding> = buildList {
        add(
            if (facts.hasScreenLock) Finding("bloqueio", Severity.OK, "Bloqueio de tela ativo", "O celular pede senha, PIN ou desenho.")
            else Finding(
                "bloqueio", Severity.DANGER, "Sem bloqueio de tela", "Quem pegar o celular abre tudo, inclusive bancos e e-mail.",
                "Crie um PIN de 6 números ou uma senha.", Settings.ACTION_SECURITY_SETTINGS
            )
        )
        if (facts.rootSigns.isNotEmpty()) add(
            Finding(
                "root", Severity.DANGER, "Sinais de root", "Encontrado: ${facts.rootSigns.joinToString()}. Com root, um app malicioso passa por todas as proteções.",
                "Se não foi você, faça backup e reinstale o sistema oficial."
            )
        )
        if (facts.usbDebugging) add(
            Finding(
                "depuracao", Severity.WARNING, "Depuração USB ligada", "Um computador autorizado pode instalar apps e copiar dados pelo cabo.",
                "Desligue quando não estiver usando.", Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
            )
        ) else if (facts.developerOptions) add(
            Finding("desenvolvedor", Severity.INFO, "Opções do desenvolvedor visíveis", "Sozinhas não são um risco.", "Desligue se não usa.", Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        )
        when (facts.storageEncrypted) {
            true -> add(Finding("cripto", Severity.OK, "Armazenamento criptografado", "Sem a senha, os dados não podem ser lidos tirando o chip."))
            false -> add(Finding("cripto", Severity.DANGER, "Armazenamento sem criptografia", "Quem tiver o aparelho pode ler os dados.", "Ative nas configurações de segurança.", Settings.ACTION_SECURITY_SETTINGS))
            null -> Unit
        }
        add(patch(facts.securityPatch, today))
        if (facts.accessibilityApps.isNotEmpty()) add(
            Finding(
                "acessibilidade", Severity.WARNING, "Apps que leem e controlam a tela", facts.accessibilityApps.joinToString(),
                "É a permissão preferida de golpes bancários. Desative o que você não reconhece.", Settings.ACTION_ACCESSIBILITY_SETTINGS
            )
        )
        if (facts.notificationReaders.isNotEmpty()) add(
            Finding(
                "notificacoes", Severity.INFO, "Apps que leem suas notificações", facts.notificationReaders.joinToString(),
                "Eles veem códigos que chegam por SMS e WhatsApp. Deixe só os que você usa.", Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
            )
        )
        if (facts.deviceAdmins.isNotEmpty()) add(
            Finding(
                "administradores", Severity.INFO, "Administradores do aparelho", facts.deviceAdmins.joinToString(),
                "Podem bloquear ou apagar o celular. Remova os que você não reconhece.", Settings.ACTION_SECURITY_SETTINGS
            )
        )
        if (facts.userCertificates > 0) add(
            Finding(
                "certificados", Severity.WARNING, "Certificados instalados à mão", "${count(facts.userCertificates, "certificado pode", "certificados podem")} deixar alguém ler parte da sua navegação.",
                "Se não foi você nem o seu trabalho, remova em Credenciais de confiança, aba Usuário.", Settings.ACTION_SECURITY_SETTINGS
            )
        )
        facts.wifiSecurity?.let { wifi ->
            add(
                if (wifi.isSafe) Finding("wifi", Severity.OK, "Wi-Fi protegido", "Rede com ${wifi.label}.")
                else Finding(
                    "wifi", if (wifi == WifiSecurity.UNKNOWN) Severity.INFO else Severity.WARNING, "Wi-Fi: ${wifi.label}",
                    if (wifi == WifiSecurity.UNKNOWN) "O Android não informou a proteção desta rede." else "Quem estiver por perto pode ver parte do que passa na rede.",
                    "Evite bancos nesta rede, ou use os dados móveis.", Settings.ACTION_WIFI_SETTINGS
                )
            )
        }
        if (facts.vpnActive) add(Finding("vpn", Severity.INFO, "VPN ativa", "Todo o tráfego passa por ela, ou pelo Bloqueio de internet deste app.", "Confira se foi você que ligou.", Settings.ACTION_VPN_SETTINGS))
        if (facts.riskyApps.isNotEmpty()) add(
            Finding("apps", Severity.WARNING, "Apps com sinais de risco", facts.riskyApps.joinToString(), "Veja o motivo de cada um. Se você conhece o app, toque nele e marque que confia.")
        )
    }.sortedByDescending { it.severity }

    private fun patch(text: String, today: LocalDate): Finding {
        val date = try {
            LocalDate.parse(text)
        } catch (_: DateTimeParseException) {
            return Finding("patch", Severity.INFO, "Data da correção desconhecida", "O aparelho não informou o nível de segurança.")
        }
        val months = ChronoUnit.MONTHS.between(date, today)
        return when {
            months < 4 -> Finding("patch", Severity.OK, "Correções de segurança em dia", "Nível de $text.")
            else -> Finding(
                "patch", if (months >= 12) Severity.DANGER else Severity.WARNING, "Correções de segurança atrasadas",
                "A última é de $text, há $months meses. Falhas corrigidas depois disso ainda valem no seu celular.",
                "Procure atualização do sistema. Se não houver mais, evite instalar APKs de fora da loja.", Settings.ACTION_DEVICE_INFO_SETTINGS
            )
        }
    }
}

class DeviceFactsReader(private val context: Context) {
    fun read(apps: List<InstalledApp>, trusted: Set<String>): DeviceFacts {
        val labels = apps.associate { it.packageName to it.label }
        val system = apps.filter { it.isSystem }.mapTo(HashSet()) { it.packageName }
        fun thirdParty(packages: List<String>) = packages.distinct().filter { it !in system && it != context.packageName }.map { labels[it] ?: it }
        return DeviceFacts(
            hasScreenLock = context.getSystemService(KeyguardManager::class.java).isDeviceSecure,
            usbDebugging = global(Settings.Global.ADB_ENABLED),
            developerOptions = global(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED),
            storageEncrypted = encryption(),
            securityPatch = Build.VERSION.SECURITY_PATCH,
            rootSigns = rootSigns(),
            accessibilityApps = thirdParty(components(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)),
            notificationReaders = thirdParty(components("enabled_notification_listeners")),
            deviceAdmins = thirdParty(context.getSystemService(DevicePolicyManager::class.java).activeAdmins.orEmpty().map { it.packageName }),
            userCertificates = userCertificates(),
            wifiSecurity = WifiSecurity.current(context),
            vpnActive = vpnActive(),
            riskyApps = apps.filter { it.risk.level == RiskLevel.HIGH && it.needsAttention(trusted) }.map { it.label }
        )
    }

    private fun global(name: String) = Settings.Global.getInt(context.contentResolver, name, 0) != 0

    private fun components(name: String): List<String> =
        Settings.Secure.getString(context.contentResolver, name).orEmpty().split(':').map { it.substringBefore('/') }.filter { it.isNotBlank() }

    private fun encryption(): Boolean? = when (context.getSystemService(DevicePolicyManager::class.java).storageEncryptionStatus) {
        DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE,
        DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_PER_USER,
        DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_DEFAULT_KEY -> true
        DevicePolicyManager.ENCRYPTION_STATUS_INACTIVE -> false
        else -> null
    }

    private fun rootSigns(): List<String> = buildList {
        SU_PATHS.filter { File(it).exists() }.forEach(::add)
        if (Build.TAGS.orEmpty().contains("test-keys")) add("sistema assinado com chaves de teste")
    }

    private fun userCertificates(): Int = try {
        KeyStore.getInstance("AndroidCAStore").apply { load(null) }.aliases().toList().count { it.startsWith("user:") }
    } catch (_: GeneralSecurityException) {
        0
    } catch (_: IOException) {
        0
    }

    private fun vpnActive(): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        return connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }

    private companion object {
        val SU_PATHS = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/system/app/Superuser.apk", "/data/local/bin/su", "/data/local/xbin/su")
    }
}
