package com.lucasrennok.cleaner.ui.screens

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.storage.StorageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lucasrennok.cleaner.AppGraph
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.apps.InstalledApp
import com.lucasrennok.cleaner.core.reports.size
import com.lucasrennok.cleaner.ui.BaseViewModel
import com.lucasrennok.cleaner.ui.StorageAccess
import com.lucasrennok.cleaner.ui.appViewModel
import com.lucasrennok.cleaner.ui.components.EmptyState
import com.lucasrennok.cleaner.ui.components.Hint
import com.lucasrennok.cleaner.ui.components.ItemRow
import com.lucasrennok.cleaner.ui.components.PrimaryButton
import com.lucasrennok.cleaner.ui.components.SecondaryButton
import com.lucasrennok.cleaner.ui.components.Working
import com.lucasrennok.cleaner.ui.openSettings
import com.lucasrennok.cleaner.ui.tryStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive

data class CacheState(val apps: List<InstalledApp>? = null, val hasAccess: Boolean = true) {
    val total: Long get() = apps.orEmpty().sumOf { it.cacheBytes ?: 0 }
}

class CacheViewModel(graph: AppGraph) : BaseViewModel(graph) {
    private val _state = MutableStateFlow(CacheState())
    val state = _state.asStateFlow()
    private var loading: Job? = null
    private var before: Long? = null

    fun load() {
        loading?.cancel()
        loading = work("Não foi possível medir o cache.") {
            if (!graph.apps.hasUsageAccess) {
                _state.value = CacheState(emptyList(), hasAccess = false)
                return@work
            }
            val apps = graph.apps.load { isActive }.filter { (it.cacheBytes ?: 0) > 0 }.sortedByDescending { it.cacheBytes }
            if (!isActive) return@work
            _state.value = CacheState(apps)
            // Só dá para saber se a limpeza do Android fez algo medindo de novo.
            before?.let { old ->
                val freed = old - _state.value.total
                say(if (freed > 1024 * 1024) "${size(freed)} de cache liberados." else "O Android não liberou espaço. Limpe app por app na lista.")
                before = null
            }
        }
    }

    fun started() {
        before = _state.value.total
    }

    fun unavailable() {
        before = null
        say("Este celular não tem essa limpeza. Limpe app por app na lista.")
    }
}

/** A limpeza da Xiaomi é um app do sistema; nos outros celulares ela não existe. */
private fun xiaomiCleaner(context: Context): Intent? = Intent("miui.intent.action.GARBAGE_CLEANUP").takeIf { it.resolveActivity(context.packageManager) != null }

@Composable
fun CacheScreen() {
    val viewModel = appViewModel { CacheViewModel(it) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val system = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { viewModel.load() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.load() }

    val apps = state.apps
    if (apps == null) {
        Column(Modifier.padding(16.dp)) { Working("Medindo o cache dos apps") }
    } else if (!state.hasAccess) {
        EmptyState(R.drawable.ic_broom, "Falta o acesso de uso", "O Android só mostra o cache de cada app com essa permissão. Procure Mobile Cleaner na lista e ative.") {
            PrimaryButton("Permitir acesso de uso") { context.openSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS) }
        }
    } else {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
            item(key = "top") {
                Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${size(state.total)} em cache", style = MaterialTheme.typography.headlineSmall)
                    Hint("O Android não deixa um app limpar o cache dos outros sozinho. Dá para pedir a limpeza dele ou ir direto ao app que mais ocupa.")
                    if (Build.VERSION.SDK_INT >= 30 && StorageAccess.isGranted(context)) {
                        PrimaryButton("Limpar tudo pelo Android", icon = R.drawable.ic_broom, enabled = apps.isNotEmpty()) {
                            viewModel.started()
                            try {
                                system.launch(Intent(StorageManager.ACTION_CLEAR_APP_CACHE))
                            } catch (_: android.content.ActivityNotFoundException) {
                                viewModel.unavailable()
                            }
                        }
                    }
                    xiaomiCleaner(context)?.let { intent ->
                        SecondaryButton("Abrir a limpeza da Xiaomi", icon = R.drawable.ic_open) { if (!context.tryStart(intent)) viewModel.unavailable() }
                    }
                    Text("App por app", style = MaterialTheme.typography.titleMedium)
                    Hint("Toque no app, depois em Armazenamento e em Limpar cache. Não use Limpar dados: isso apaga suas contas e conversas.")
                }
            }
            items(apps, key = { it.packageName }) { app ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    PackageIcon(app.packageName)
                    ItemRow(app.label, Modifier.weight(1f), onClick = { context.tryStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${app.packageName}".toUri())) }) { Text(size(app.cacheBytes ?: 0)) }
                }
            }
        }
    }
}
