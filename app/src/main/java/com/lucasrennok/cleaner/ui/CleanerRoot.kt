package com.lucasrennok.cleaner.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lucasrennok.cleaner.ui.viewer.ViewerHost
import com.lucasrennok.cleaner.ui.viewer.viewerViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.ui.components.ActionIcon
import com.lucasrennok.cleaner.ui.components.AppIcon
import com.lucasrennok.cleaner.ui.screens.AppsScreen
import com.lucasrennok.cleaner.ui.screens.CacheScreen
import com.lucasrennok.cleaner.ui.screens.CleanScreen
import com.lucasrennok.cleaner.ui.screens.FilesScreen
import com.lucasrennok.cleaner.ui.screens.HomeScreen
import com.lucasrennok.cleaner.ui.screens.IntegrityScreen
import com.lucasrennok.cleaner.ui.screens.LogsScreen
import com.lucasrennok.cleaner.ui.screens.NetworkScreen
import com.lucasrennok.cleaner.ui.screens.SecurityScreen
import com.lucasrennok.cleaner.ui.screens.SettingsScreen
import com.lucasrennok.cleaner.ui.screens.TrashScreen
import com.lucasrennok.cleaner.ui.screens.VaultScreen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanerRoot(viewModel: MainViewModel) {
    val stack by viewModel.stack.collectAsStateWithLifecycle()
    val route = stack.last()
    val snackbar = remember { SnackbarHostState() }
    val saved = rememberSaveableStateHolder()
    LaunchedEffect(Unit) { viewModel.messages.collect { snackbar.showSnackbar(it) } }
    BackHandler(enabled = stack.size > 1, onBack = viewModel::back)
    val viewer = viewerViewModel()
    val viewing = viewer.state.collectAsStateWithLifecycle().value.page != null

    // Com um arquivo aberto por cima, o leitor de tela não deve passar pelo que está atrás.
    Scaffold(
        modifier = if (viewing) Modifier.clearAndSetSemantics { } else Modifier,
        topBar = {
            TopAppBar(
                title = { Text(if (route == Route.HOME) "Mobile Cleaner" else route.title) },
                navigationIcon = { if (!route.inBar) ActionIcon(R.drawable.ic_back, "Voltar", onClick = viewModel::back) },
                actions = { if (route == Route.HOME) ActionIcon(R.drawable.ic_settings, "Configurações") { viewModel.open(Route.SETTINGS) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        snackbarHost = { if (!viewing) SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                Route.entries.filter { it.inBar }.forEach { item ->
                    NavigationBarItem(
                        selected = stack.last { it.inBar } == item,
                        onClick = { viewModel.open(item) },
                        icon = { AppIcon(item.icon) },
                        label = { Text(item.title, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall, letterSpacing = 0.sp) }
                    )
                }
            }
        }
    ) { padding ->
        Box(Modifier.padding(padding)) {
            saved.SaveableStateProvider(route.id) {
                when (route) {
                    Route.HOME -> HomeScreen(viewModel::open)
                    Route.FILES -> FilesScreen()
                    Route.CLEANER -> CleanScreen(viewModel::open)
                    Route.SECURITY -> SecurityScreen(viewModel::open)
                    Route.VAULT -> VaultScreen()
                    Route.APPS -> AppsScreen(onlyRisky = false)
                    Route.RISKY_APPS -> AppsScreen(onlyRisky = true)
                    Route.CACHE -> CacheScreen()
                    Route.NETWORK -> NetworkScreen()
                    Route.INTEGRITY -> IntegrityScreen()
                    Route.TRASH -> TrashScreen()
                    Route.LOGS -> LogsScreen(viewModel::open)
                    Route.SETTINGS -> SettingsScreen()
                }
            }
        }
    }
    if (viewing) {
        ViewerHost(viewer)
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(bottom = 80.dp), contentAlignment = Alignment.BottomCenter) { SnackbarHost(snackbar) }
    }
}
