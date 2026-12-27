package com.lucasrennok.cleaner.ui.screens

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lucasrennok.cleaner.AppGraph
import com.lucasrennok.cleaner.BuildConfig
import com.lucasrennok.cleaner.core.files.RemovalMode
import com.lucasrennok.cleaner.core.settings.Accent
import com.lucasrennok.cleaner.core.settings.AppSettings
import com.lucasrennok.cleaner.core.settings.ThemeMode
import com.lucasrennok.cleaner.core.vigia.VigiaWorker
import com.lucasrennok.cleaner.ui.BaseViewModel
import com.lucasrennok.cleaner.ui.appViewModel
import com.lucasrennok.cleaner.ui.components.Hint
import com.lucasrennok.cleaner.ui.components.ItemRow
import com.lucasrennok.cleaner.ui.components.Section

class SettingsViewModel(graph: AppGraph) : BaseViewModel(graph) {
    val settings = graph.settings.state

    fun change(change: (AppSettings) -> AppSettings) = graph.settings.update(change)

    fun changeVigia(context: Context, change: (AppSettings) -> AppSettings) {
        graph.settings.update(change)
        val current = graph.settings.current
        VigiaWorker.schedule(context.applicationContext, current.vigiaEnabled, current.vigiaHours)
    }
}

@Composable
fun SettingsScreen() {
    val viewModel = appViewModel { SettingsViewModel(it) }
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Section("Aparência") {
            Choices(ThemeMode.entries, settings.theme, { it.label }) { theme -> viewModel.change { it.copy(theme = theme) } }
            Choices(Accent.entries, settings.accent, { it.label }) { accent -> viewModel.change { it.copy(accent = accent) } }
        }
        Section("Vigia") {
            ItemRow("Verificar em segundo plano", detail = "Avisa de apps novos, proteções desligadas, arquivos vigiados e pouco espaço. Não roda com a bateria baixa.", detailLines = 4) {
                Switch(settings.vigiaEnabled, { on ->
                    if (on && Build.VERSION.SDK_INT >= 33) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    viewModel.changeVigia(context) { it.copy(vigiaEnabled = on) }
                }, Modifier.semantics { contentDescription = "Verificar em segundo plano" })
            }
            if (settings.vigiaEnabled) {
                Choices(listOf(6, 12, 24), settings.vigiaHours, { "A cada $it h" }) { hours -> viewModel.changeVigia(context) { it.copy(vigiaHours = hours) } }
                Hint("Em celulares Xiaomi, libere o Início automático do app e tire a restrição de bateria, senão o sistema pode parar o Vigia.")
            }
        }
        Section("Ao apagar") {
            Choices(RemovalMode.entries, settings.removalMode, { it.label }) { mode -> viewModel.change { it.copy(removalMode = mode) } }
            Hint("É só a opção que já vem marcada. O app sempre pede confirmação.")
        }
        Section("Trancar o cofre fora do app") {
            Choices(listOf(0, 1, 2, 5, 10), settings.vaultLockMinutes, { if (it == 0) "Na hora" else "$it min" }) { minutes -> viewModel.change { it.copy(vaultLockMinutes = minutes) } }
        }
        Section("Registros antigos") {
            Choices(listOf(7, 30, 90), settings.logRetentionDays, { "$it dias" }) { days -> viewModel.change { it.copy(logRetentionDays = days) } }
            Hint("Idade usada pelo botão Apagar antigos, em Alertas e erros. Nada é apagado sozinho.")
        }
        Section("Sobre") {
            Text("Mobile Cleaner ${BuildConfig.VERSION_NAME}")
            Hint("Sem conta, sem servidor e sem coleta de dados. Código em github.com/lucasrennok/mobile-cleaner")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { FilterChip(it == selected, { onSelect(it) }, { Text(label(it)) }) }
    }
}
