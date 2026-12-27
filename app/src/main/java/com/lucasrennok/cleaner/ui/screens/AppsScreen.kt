package com.lucasrennok.cleaner.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lucasrennok.cleaner.AppGraph
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.apps.AppGroup
import com.lucasrennok.cleaner.core.apps.AppGroups
import com.lucasrennok.cleaner.core.apps.InstalledApp
import com.lucasrennok.cleaner.core.apps.RiskLevel
import com.lucasrennok.cleaner.core.reports.size
import com.lucasrennok.cleaner.ui.BaseViewModel
import com.lucasrennok.cleaner.ui.appViewModel
import com.lucasrennok.cleaner.ui.components.AppIcon
import com.lucasrennok.cleaner.ui.components.Hint
import com.lucasrennok.cleaner.ui.components.ItemRow
import com.lucasrennok.cleaner.ui.components.PrimaryButton
import com.lucasrennok.cleaner.ui.components.SecondaryButton
import com.lucasrennok.cleaner.ui.components.Working
import com.lucasrennok.cleaner.ui.components.date
import com.lucasrennok.cleaner.ui.openSettings
import com.lucasrennok.cleaner.ui.tryStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

data class AppsState(val apps: List<InstalledApp>? = null, val usageAccess: Boolean = false)

class AppsViewModel(graph: AppGraph) : BaseViewModel(graph) {
    private val _state = MutableStateFlow(AppsState())
    val state = _state.asStateFlow()
    val settings = graph.settings.state

    fun setTrusted(app: InstalledApp, trusted: Boolean) = graph.settings.update { current ->
        val others = current.trustedApps.filterNot { it.startsWith("${app.packageName}|") }.toSet()
        current.copy(trustedApps = if (trusted) others + app.trustKey else others)
    }
    private var loading: Job? = null

    /** Ao voltar da desinstalação ou das configurações, a lista pode ter mudado. */
    fun load() {
        loading?.cancel()
        loading = work("Não foi possível listar os apps.") {
            val apps = graph.apps.load { isActive }
            if (isActive) _state.value = AppsState(apps, graph.apps.hasUsageAccess)
        }
    }
}

@Composable
fun AppsScreen(onlyRisky: Boolean) {
    val viewModel = appViewModel { AppsViewModel(it) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var group by rememberSaveable { mutableStateOf(AppGroup.USER) }
    var text by rememberSaveable { mutableStateOf("") }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.load() }

    val apps = state.apps
    if (apps == null) {
        Column(Modifier.padding(16.dp)) { Working("Lendo os apps instalados") }
    } else {
        val shown = remember(apps, group, text, settings.trustedApps) {
            apps.filter { (if (onlyRisky) it.needsAttention(settings.trustedApps) else it.group == group) && (text.isBlank() || it.label.contains(text, true) || it.packageName.contains(text, true)) }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
            item(key = "filter") {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), placeholder = { Text("Procurar app") }, leadingIcon = { AppIcon(R.drawable.ic_search) }, singleLine = true)
                if (onlyRisky) Hint("Sinal não é prova: apps bons também pedem essas permissões. Se você conhece o app, abra e marque que confia.", Modifier.padding(vertical = 8.dp))
                else Row(Modifier.padding(vertical = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppGroup.entries.forEach { option -> FilterChip(group == option, { group = option }, { Text("${option.label} (${apps.count { it.group == option }})") }) }
                }
                if (!state.usageAccess && !onlyRisky) {
                    Hint("Sem o acesso de uso, o tamanho mostrado é só o do instalador e não dá para ver o último uso.")
                    SecondaryButton("Permitir acesso de uso", Modifier.padding(vertical = 8.dp)) { context.openSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS) }
                }
            }
            items(shown, key = { it.packageName }) { app -> AppRow(app, app.needsAttention(settings.trustedApps)) { opened = app.packageName } }
            if (shown.isEmpty()) item(key = "none") { Hint(if (onlyRisky) "Nenhum app com sinais de risco." else "Nenhum app aqui.", Modifier.padding(vertical = 16.dp)) }
        }
        apps.firstOrNull { it.packageName == opened }?.let { AppSheet(it, trusted = it.trustKey in settings.trustedApps, onTrust = { value -> viewModel.setTrusted(it, value) }, onDismiss = { opened = null }) }
    }
}

@Composable
private fun AppRow(app: InstalledApp, warn: Boolean, onClick: () -> Unit) {
    val used = app.lastUsedAt?.let { ", usado em ${date(it)}" }.orEmpty()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        PackageIcon(app.packageName)
        ItemRow(app.label, Modifier.weight(1f), detail = size(app.sizeBytes) + used, onClick = onClick) {
            if (warn) AppIcon(R.drawable.ic_warning, "Risco: ${app.risk.level.label}", tint = riskColor(app.risk.level))
        }
    }
}

/** O ícone é carregado só quando a linha aparece, fora da linha principal. */
@Composable
fun PackageIcon(packageName: String) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.IO) { runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(96, 96).asImageBitmap() }.getOrNull() }
    }
    icon?.let { Image(it, null, Modifier.size(36.dp)) } ?: AppIcon(R.drawable.ic_apk, modifier = Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppSheet(app: InstalledApp, trusted: Boolean, onTrust: (Boolean) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(app.label, style = MaterialTheme.typography.titleLarge)
            Hint("${app.packageName}\nVersão ${app.version}, ${size(app.sizeBytes)}${app.cacheBytes?.let { ", ${size(it)} de cache" }.orEmpty()}\nInstalado em ${date(app.installedAt)}")
            if (!app.isSystem) ItemRow("Risco: ${app.risk.level.label}", icon = if (app.risk.level == RiskLevel.LOW) R.drawable.ic_ok else R.drawable.ic_warning, iconTint = riskColor(app.risk.level))
            app.risk.reasons.forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium) }
            when {
                app.facts.isThisApp -> Hint("Este é o próprio Mobile Cleaner. As permissões acima são as que ele usa para explorar, limpar e analisar.")
                trusted -> {
                    Hint("Você marcou que confia. O aviso volta se o app ganhar uma permissão perigosa nova.")
                    SecondaryButton("Deixar de confiar") { onTrust(false) }
                }
                app.risk.level != RiskLevel.LOW -> SecondaryButton("Confio neste app", icon = R.drawable.ic_verified) { onTrust(true) }
            }
            SecondaryButton("Permissões, cache e armazenamento", icon = R.drawable.ic_settings) {
                context.tryStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${app.packageName}".toUri()))
            }
            if (!app.isSystem) {
                PrimaryButton("Desinstalar", icon = R.drawable.ic_trash, danger = true) {
                    onDismiss()
                    context.tryStart(Intent(Intent.ACTION_DELETE, "package:${app.packageName}".toUri()))
                }
            } else {
                val command = AppGroups.adbCommand(app.packageName)
                if (command == null) {
                    Hint("Não remova este app: o celular pode parar de ligar ou perder ligações e atualizações.")
                } else {
                    Hint("App do sistema não sai pelo celular sem root. Dá para tirar do seu usuário pelo computador, com a depuração USB. Pesquise o nome antes: alguns fazem falta.")
                    CopyRow("Remover", command)
                    CopyRow("Trazer de volta", "adb shell cmd package install-existing ${app.packageName}")
                }
            }
        }
    }
}
