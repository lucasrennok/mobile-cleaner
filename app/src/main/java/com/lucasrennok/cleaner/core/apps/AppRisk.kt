package com.lucasrennok.cleaner.core.apps

data class AppFacts(
    /** Inclui BIND_ACCESSIBILITY_SERVICE e BIND_DEVICE_ADMIN quando o app oferece um desses serviços. */
    val requestedPermissions: Set<String>,
    val grantedPermissions: Set<String> = emptySet(),
    val targetSdk: Int,
    val debuggable: Boolean,
    val fromStore: Boolean,
    val isSystem: Boolean = false,
    /** Null quando o app ainda não está instalado. */
    val sameSignatureAsInstalled: Boolean? = null,
    val isDowngrade: Boolean = false
)

enum class RiskLevel(val label: String) { LOW("Baixo"), MEDIUM("Atenção"), HIGH("Alto") }

data class RiskReport(val level: RiskLevel, val reasons: List<String>)

/**
 * Aponta sinais de risco pelas permissões e pela origem. Não é um antivírus: um app legítimo pode cair aqui
 * e um app malicioso pode passar. Por isso cada resultado traz o motivo.
 */
object AppRisk {
    private const val PREFIX = "android.permission."

    val STORES = setOf(
        "com.android.vending", "com.xiaomi.mipicks", "com.xiaomi.market",
        "com.sec.android.app.samsungapps", "com.amazon.venezia", "com.huawei.appmarket", "org.fdroid.fdroid"
    )

    private class Signal(val permission: String, val weight: Int, val reason: String)

    private val SIGNALS = listOf(
        Signal("BIND_ACCESSIBILITY_SERVICE", 3, "Pode ler a tela e tocar nela por você (acessibilidade)."),
        Signal("BIND_DEVICE_ADMIN", 3, "Pede para ser administrador do aparelho."),
        Signal("RECEIVE_SMS", 3, "Recebe seus SMS, inclusive códigos de banco."),
        Signal("READ_SMS", 3, "Lê seus SMS, inclusive códigos de banco."),
        Signal("SYSTEM_ALERT_WINDOW", 2, "Desenha por cima de outros apps, o que permite imitar telas de senha."),
        Signal("REQUEST_INSTALL_PACKAGES", 2, "Pode instalar outros apps."),
        Signal("SEND_SMS", 2, "Envia SMS, que podem ser cobrados."),
        Signal("READ_CALL_LOG", 2, "Lê o histórico de ligações."),
        Signal("PROCESS_OUTGOING_CALLS", 2, "Vê e desvia ligações."),
        Signal("MANAGE_EXTERNAL_STORAGE", 1, "Acessa todos os seus arquivos."),
        Signal("QUERY_ALL_PACKAGES", 1, "Vê a lista de apps instalados."),
        Signal("RECORD_AUDIO", 1, "Usa o microfone."),
        Signal("CAMERA", 1, "Usa a câmera."),
        Signal("ACCESS_BACKGROUND_LOCATION", 1, "Vê sua localização mesmo fechado."),
        Signal("READ_CONTACTS", 1, "Lê seus contatos.")
    )

    const val ACCESSIBILITY = "android.permission.BIND_ACCESSIBILITY_SERVICE"
    const val DEVICE_ADMIN = "android.permission.BIND_DEVICE_ADMIN"

    fun evaluate(facts: AppFacts): RiskReport {
        val reasons = ArrayList<String>()
        var score = 0
        var decisive = false
        if (facts.sameSignatureAsInstalled == false) {
            reasons += "A assinatura é diferente da do app já instalado: não veio do mesmo autor."
            decisive = true
        }
        SIGNALS.filter { PREFIX + it.permission in facts.requestedPermissions }.forEach {
            score += it.weight
            reasons += it.reason
        }
        if (!facts.fromStore) {
            score += 2
            reasons += "Veio de fora das lojas conhecidas."
        }
        if (facts.debuggable) {
            score += 2
            reasons += "Foi compilado em modo de depuração, o que facilita que outros mexam nele."
        }
        if (facts.targetSdk < 28) {
            score += 2
            reasons += "Foi feito para um Android antigo e escapa de proteções mais novas."
        }
        if (facts.isDowngrade) reasons += "É uma versão mais antiga do que a instalada."
        val level = when {
            decisive -> RiskLevel.HIGH
            // App de sistema tem muitas permissões por natureza; marcar todos só esconderia o que importa.
            facts.isSystem -> RiskLevel.LOW
            !facts.fromStore && score >= 7 -> RiskLevel.HIGH
            score >= 5 -> RiskLevel.MEDIUM
            else -> RiskLevel.LOW
        }
        return RiskReport(level, reasons)
    }
}
