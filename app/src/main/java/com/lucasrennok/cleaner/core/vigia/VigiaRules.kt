package com.lucasrennok.cleaner.core.vigia

import com.lucasrennok.cleaner.core.apps.InstalledApp
import com.lucasrennok.cleaner.core.apps.RiskLevel
import com.lucasrennok.cleaner.core.security.Finding
import com.lucasrennok.cleaner.core.security.Severity
import com.lucasrennok.cleaner.data.db.IntegrityEntity

data class VigiaAlert(val title: String, val message: String, val route: String)

/** O que a última rodada viu. Null na primeira vez, que serve só de referência. */
data class VigiaSnapshot(val packages: Set<String>, val problems: Set<String>, val downloadedApks: Set<String>, val lowSpace: Boolean)

/** Só avisa do que é novo desde a última rodada. */
object VigiaRules {
    fun isLowSpace(free: Long, total: Long) = total > 0 && free * 100 / total < 8

    fun snapshot(apps: List<InstalledApp>, findings: List<Finding>, apks: Set<String>, lowSpace: Boolean) = VigiaSnapshot(
        packages = apps.mapTo(HashSet()) { it.packageName },
        problems = findings.filter { it.severity >= Severity.WARNING }.mapTo(HashSet()) { it.id },
        downloadedApks = apks,
        lowSpace = lowSpace
    )

    fun alerts(before: VigiaSnapshot?, now: VigiaSnapshot, apps: List<InstalledApp>, findings: List<Finding>, changedFiles: List<IntegrityEntity>): List<VigiaAlert> = buildList {
        changedFiles.forEach {
            add(VigiaAlert("Arquivo vigiado mudou", it.path.substringAfterLast('/'), "integrity"))
        }
        if (before == null) return@buildList
        apps.filter { it.packageName !in before.packages && !it.isSystem && (!it.facts.fromStore || it.risk.level != RiskLevel.LOW) }.forEach {
            add(VigiaAlert("App novo para conferir: ${it.label}", it.risk.reasons.firstOrNull() ?: "Instalado desde a última verificação.", "apps"))
        }
        findings.filter { it.id in now.problems && it.id !in before.problems && it.id != "apps" }.forEach {
            add(VigiaAlert(it.title, it.tip ?: it.explanation, "security"))
        }
        (now.downloadedApks - before.downloadedApks).forEach {
            add(VigiaAlert("Instalador novo em Download", "$it. Analise antes de instalar.", "files"))
        }
        if (now.lowSpace && !before.lowSpace) add(VigiaAlert("Pouco espaço livre", "Restam menos de 8%. Veja o que dá para limpar.", "cleaner"))
    }
}
