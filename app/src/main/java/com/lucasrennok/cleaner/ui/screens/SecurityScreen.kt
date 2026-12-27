package com.lucasrennok.cleaner.ui.screens

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lucasrennok.cleaner.AppGraph
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.reports.ReportContent
import com.lucasrennok.cleaner.core.reports.ReportWriter
import com.lucasrennok.cleaner.core.reports.count
import com.lucasrennok.cleaner.core.security.DeviceAudit
import com.lucasrennok.cleaner.core.security.DeviceFactsReader
import com.lucasrennok.cleaner.core.security.Finding
import com.lucasrennok.cleaner.core.security.Severity
import com.lucasrennok.cleaner.ui.BaseViewModel
import com.lucasrennok.cleaner.ui.Route
import com.lucasrennok.cleaner.ui.appViewModel
import com.lucasrennok.cleaner.ui.components.AppIcon
import com.lucasrennok.cleaner.ui.components.Hint
import com.lucasrennok.cleaner.ui.components.PrimaryButton
import com.lucasrennok.cleaner.ui.components.SecondaryButton
import com.lucasrennok.cleaner.ui.components.Working
import com.lucasrennok.cleaner.ui.openSettings
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDate
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive

class SecurityViewModel(graph: AppGraph) : BaseViewModel(graph) {
    val findings = graph.lastFindings
    private var running: Job? = null

    fun check(context: Context) {
        val application = context.applicationContext
        running?.cancel()
        running = work("A verificação não terminou.") {
            val apps = graph.apps.load { isActive }
            if (isActive) findings.value = DeviceAudit.evaluate(DeviceFactsReader(application).read(apps, graph.settings.current.trustedApps), LocalDate.now())
        }
    }

    fun export(html: Boolean, open: () -> OutputStream?) = work("Não foi possível salvar o relatório.") {
        val content = ReportContent(
            createdAt = System.currentTimeMillis(), storage = graph.lastStorage.value, findings = findings.value,
            errors = graph.dao.selectRecentErrorLogs(), notifications = graph.dao.selectRecentNotifications()
        )
        val output = open() ?: throw IOException("O destino não pôde ser aberto.")
        if (html) ReportWriter.writeHtml(content, output) else ReportWriter.writeText(content, output)
        say("Relatório salvo.")
    }
}

@Composable
fun SecurityScreen(open: (Route) -> Unit) {
    val viewModel = appViewModel { SecurityViewModel(it) }
    val findings by viewModel.findings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val html = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri ->
        if (uri != null) viewModel.export(html = true) { context.contentResolver.openOutputStream(uri, "wt") }
    }
    val text = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) viewModel.export(html = false) { context.contentResolver.openOutputStream(uri, "wt") }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.check(context) }

    val list = findings
    if (list == null) {
        Column(Modifier.padding(16.dp)) { Working("Verificando o celular") }
    } else {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = "summary") {
                val problems = list.count { it.severity >= Severity.WARNING }
                Text(if (problems == 0) "Nenhum problema encontrado" else "${count(problems, "ponto", "pontos")} para resolver", style = MaterialTheme.typography.headlineSmall)
                Hint("A verificação só lê o celular. Ela não substitui um antivírus.")
            }
            items(list, key = { it.id }) { FindingCard(it, open) }
            item(key = "report") {
                Hint("O relatório junta esta verificação, a última análise de espaço, os alertas e os erros. Ele tem nomes de apps e pastas; o cofre nunca entra.", Modifier.padding(top = 12.dp))
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Salvar HTML", icon = R.drawable.ic_report) { html.launch("mobile-cleaner-relatorio.html") }
                    SecondaryButton("Salvar TXT") { text.launch("mobile-cleaner-relatorio.txt") }
                }
            }
        }
    }
}

@Composable
private fun FindingCard(finding: Finding, open: (Route) -> Unit) {
    val context = LocalContext.current
    val (icon, tint) = when (finding.severity) {
        Severity.DANGER -> R.drawable.ic_danger to MaterialTheme.colorScheme.error
        Severity.WARNING -> R.drawable.ic_warning to MaterialTheme.colorScheme.tertiary
        Severity.INFO -> R.drawable.ic_info to MaterialTheme.colorScheme.onSurfaceVariant
        Severity.OK -> R.drawable.ic_ok to MaterialTheme.colorScheme.primary
    }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            AppIcon(icon, finding.severity.label, tint = tint)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(finding.title, style = MaterialTheme.typography.titleMedium)
                Hint(finding.explanation)
                finding.tip?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                if (finding.id == "apps") SecondaryButton("Ver apps") { open(Route.RISKY_APPS) }
                finding.settingsAction?.takeIf { finding.severity != Severity.OK }?.let { action -> SecondaryButton("Abrir configuração") { context.openSettings(action) } }
            }
        }
    }
}
