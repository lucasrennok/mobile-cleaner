package com.lucasrennok.cleaner.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lucasrennok.cleaner.AppGraph
import com.lucasrennok.cleaner.core.reports.count
import com.lucasrennok.cleaner.core.reports.size
import com.lucasrennok.cleaner.core.vigia.VigiaRules
import com.lucasrennok.cleaner.ui.BaseViewModel
import com.lucasrennok.cleaner.ui.Route
import com.lucasrennok.cleaner.ui.StorageAccess
import com.lucasrennok.cleaner.ui.appViewModel
import com.lucasrennok.cleaner.ui.components.ItemRow
import com.lucasrennok.cleaner.ui.components.Section
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class VolumeSpace(val name: String, val used: Long, val total: Long)
data class NextStep(val title: String, val detail: String, val route: Route)
data class HomeState(val volumes: List<VolumeSpace> = emptyList(), val steps: List<NextStep> = emptyList())

class HomeViewModel(graph: AppGraph) : BaseViewModel(graph) {
    private val _state = MutableStateFlow(HomeState())
    val state = _state.asStateFlow()

    fun refresh(storageGranted: Boolean) = work("Não foi possível ler o armazenamento.") {
        val volumes = graph.guard.volumes.mapIndexed { index, volume ->
            VolumeSpace(if (index == 0) "Armazenamento interno" else "Cartão SD", volume.totalSpace - volume.usableSpace, volume.totalSpace)
        }
        _state.value = HomeState(volumes, steps(volumes, storageGranted).take(3))
    }

    private suspend fun steps(volumes: List<VolumeSpace>, storageGranted: Boolean) = buildList {
        if (!storageGranted) add(NextStep("Liberar o acesso aos arquivos", "Sem isso não dá para explorar nem limpar.", Route.FILES))
        if (volumes.any { VigiaRules.isLowSpace(it.total - it.used, it.total) }) add(NextStep("Liberar espaço", "Resta pouco espaço livre.", Route.CLEANER))
        val since = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        val alerts = graph.dao.selectRecentNotifications(20).count { it.createdAt >= since }
        if (alerts > 0) add(NextStep("Ver ${count(alerts, "alerta", "alertas")} de hoje", "O Vigia encontrou mudanças.", Route.LOGS))
        val vault = graph.vault
        if (vault.exists && System.currentTimeMillis() - vault.lastBackupAt > TimeUnit.DAYS.toMillis(30)) {
            add(NextStep("Fazer backup do cofre", "Se o celular quebrar, só o backup traz as senhas de volta.", Route.VAULT))
        }
        if (!vault.exists) add(NextStep("Criar o cofre", "Guarde senhas e códigos de 6 dígitos.", Route.VAULT))
        if (!graph.settings.current.vigiaEnabled) add(NextStep("Ligar o Vigia", "Avisa de apps novos e proteções desligadas.", Route.SETTINGS))
    }
}

@Composable
fun HomeScreen(open: (Route) -> Unit) {
    val viewModel = appViewModel { HomeViewModel(it) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh(StorageAccess.isGranted(context)) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        state.volumes.forEach { SpaceMeter(it) }
        if (state.steps.isNotEmpty()) {
            Section("O que fazer agora") {
                state.steps.forEach { step -> ItemRow(step.title, detail = step.detail, icon = step.route.icon, iconTint = MaterialTheme.colorScheme.primary, onClick = { open(step.route) }) }
            }
        }
        Section("Ferramentas") {
            Route.entries.filter { !it.inBar && it.description.isNotEmpty() }.forEachIndexed { index, route ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ItemRow(route.title, detail = route.description, icon = route.icon, onClick = { open(route) })
            }
        }
    }
}

@Composable
private fun SpaceMeter(volume: VolumeSpace) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(volume.name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(size(volume.total - volume.used), style = MaterialTheme.typography.displaySmall)
            Text("livres de ${size(volume.total)}", Modifier.padding(bottom = 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LinearProgressIndicator(progress = { if (volume.total > 0) volume.used.toFloat() / volume.total else 0f }, modifier = Modifier.fillMaxWidth())
    }
}
