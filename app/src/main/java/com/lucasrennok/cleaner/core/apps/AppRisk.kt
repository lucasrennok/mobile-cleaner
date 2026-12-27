package com.lucasrennok.cleaner.core.apps

data class AppFacts(
    /** Inclui BIND_ACCESSIBILITY_SERVICE e BIND_DEVICE_ADMIN quando o app oferece um desses serviços. */
    val requestedPermissions: Set<String>,
    /** O que está valendo agora em um app instalado. Null em um APK solto: ali só dá para ver o que ele pede. */
    val activePermissions: Set<String>? = null,
    val targetSdk: Int,
    val debuggable: Boolean,
    val fromStore: Boolean,
    val isSystem: Boolean = false,
    val isThisApp: Boolean = false,
    /** Null quando o app ainda não está instalado. */
    val sameSignatureAsInstalled: Boolean? = null,
    val isDowngrade: Boolean = false
)

enum class RiskLevel(val label: String) { LOW("Baixo"), MEDIUM("Atenção"), HIGH("Alto") }

data class RiskReport(val level: RiskLevel, val reasons: List<String>, val signals: List<String> = emptyList())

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

    const val ACCESSIBILITY = PREFIX + "BIND_ACCESSIBILITY_SERVICE"
    const val DEVICE_ADMIN = PREFIX + "BIND_DEVICE_ADMIN"

    /** [canBeOff]: o Android só vale a permissão depois que o usuário liga. */
    private class Signal(val permission: String, val weight: Int, val reason: String, val canBeOff: Boolean = true, val strong: String? = null)

    private val SIGNALS = listOf(
        Signal("BIND_ACCESSIBILITY_SERVICE", 3, "Pode ler a tela e tocar nela por você (acessibilidade).", strong = "tela"),
        Signal("BIND_DEVICE_ADMIN", 3, "É administrador do aparelho, ou pede para ser.", strong = "admin"),
        Signal("RECEIVE_SMS", 3, "Recebe seus SMS, inclusive códigos de banco.", strong = "sms"),
        Signal("READ_SMS", 3, "Lê seus SMS, inclusive códigos de banco.", strong = "sms"),
        Signal("SYSTEM_ALERT_WINDOW", 2, "Pode desenhar por cima de outros apps, o que permite imitar telas de senha.", canBeOff = false),
        Signal("REQUEST_INSTALL_PACKAGES", 2, "Pode pedir para instalar outros apps.", canBeOff = false),
        Signal("SEND_SMS", 2, "Envia SMS, que podem ser cobrados."),
        Signal("READ_CALL_LOG", 2, "Lê o histórico de ligações."),
        Signal("PROCESS_OUTGOING_CALLS", 2, "Vê e desvia ligações."),
        Signal("MANAGE_EXTERNAL_STORAGE", 1, "Pode acessar todos os seus arquivos.", canBeOff = false),
        Signal("QUERY_ALL_PACKAGES", 1, "Vê a lista de apps instalados.", canBeOff = false),
        Signal("RECORD_AUDIO", 1, "Usa o microfone."),
        Signal("CAMERA", 1, "Usa a câmera."),
        Signal("ACCESS_BACKGROUND_LOCATION", 1, "Vê sua localização mesmo fechado."),
        Signal("READ_CONTACTS", 1, "Lê seus contatos.")
    )

    /**
     * Permissão comum, sozinha, não é risco: gerenciadores de arquivos e mensageiros pedem várias.
     * O nível alto fica para as combinações que os golpes usam, em apps de fora das lojas.
     */
    fun evaluate(facts: AppFacts): RiskReport {
        val active = SIGNALS.filter { signal ->
            val permission = PREFIX + signal.permission
            permission in facts.requestedPermissions && (!signal.canBeOff || facts.activePermissions == null || permission in facts.activePermissions)
        }
        val names = active.mapTo(HashSet()) { it.permission }
        // Mesma assinatura do que já está instalado: é uma atualização do mesmo autor.
        val known = facts.fromStore || facts.sameSignatureAsInstalled == true
        val old = facts.targetSdk < 28
        val score = active.sumOf { it.weight } + (if (known) 0 else 2) + (if (facts.debuggable) 2 else 0) + (if (old) 2 else 0)
        val strong = active.mapNotNullTo(HashSet()) { it.strong }.size
        val takesOver = "SYSTEM_ALERT_WINDOW" in names || "REQUEST_INSTALL_PACKAGES" in names
        val otherAuthor = facts.sameSignatureAsInstalled == false

        val reasons = buildList {
            if (otherAuthor) add("A assinatura é diferente da do app já instalado: não veio do mesmo autor.")
            active.forEach { add(it.reason) }
            if (facts.sameSignatureAsInstalled == true) add("Tem a mesma assinatura do app que você já tem.")
            else if (!known) add("Veio de fora das lojas conhecidas.")
            if (facts.debuggable) add("Foi compilado em modo de depuração, o que facilita que outros mexam nele.")
            if (old) add("Foi feito para um Android antigo e escapa de proteções mais novas.")
            if (facts.isDowngrade) add("É uma versão mais antiga do que a instalada.")
        }
        val level = when {
            otherAuthor -> RiskLevel.HIGH
            // App de sistema tem muitas permissões por natureza; marcar todos só esconderia o que importa.
            facts.isSystem || facts.isThisApp -> RiskLevel.LOW
            !known && (strong >= 2 || strong == 1 && takesOver) -> RiskLevel.HIGH
            !known && (strong == 1 || score >= 9) || strong >= 2 -> RiskLevel.MEDIUM
            else -> RiskLevel.LOW
        }
        return RiskReport(level, reasons, active.map { it.permission } + listOfNotNull("FORA_DA_LOJA".takeIf { !known }))
    }
}
