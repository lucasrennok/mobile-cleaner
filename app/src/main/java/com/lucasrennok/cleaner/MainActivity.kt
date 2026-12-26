package com.lucasrennok.cleaner

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModelProvider
import com.lucasrennok.cleaner.core.vigia.VigiaNotifier
import com.lucasrennok.cleaner.ui.CleanerViewModel

class MainActivity : ComponentActivity() {
    private lateinit var viewModel: CleanerViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel = ViewModelProvider(this)[CleanerViewModel::class.java]
        handleIntentRoute(intent?.getStringExtra(VigiaNotifier.EXTRA_TARGET_ROUTE))
        setContent { CleanerRoot(viewModel = viewModel) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntentRoute(intent.getStringExtra(VigiaNotifier.EXTRA_TARGET_ROUTE))
    }

    private fun handleIntentRoute(route: String?) {
        if (route != null) viewModel.selectRoute(route)
    }
}

@Composable
fun CleanerRoot(viewModel: CleanerViewModel) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingExport by remember { mutableStateOf<ExportKind?>(null) }
    var exportOnlyOldLogs by remember { mutableStateOf(false) }

    val activity = context as? ComponentActivity
    LaunchedEffect(state.flagSecureEnabled) {
        activity?.window?.let { win ->
            if (state.flagSecureEnabled) win.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            else win.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    val createDocumentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri: Uri? ->
        val kind = pendingExport
        val onlyOld = exportOnlyOldLogs
        pendingExport = null
        exportOnlyOldLogs = false
        if (uri == null || kind == null) return@rememberLauncherForActivityResult
        if (onlyOld) {
            viewModel.exportOldLogs(uri, kind) { target -> context.contentResolver.openOutputStream(target) }
        }
    }

    LaunchedEffect(state.lastCleanupResult, state.statusMessage) {
        val result = state.lastCleanupResult
        val message = when {
            result != null && result.failedCount > 0 -> "Limpeza: ${result.deletedCount} removidos, ${result.failedCount} falha(s)."
            result != null -> "Limpeza concluída: ${result.deletedCount} removidos."
            !state.statusMessage.isNullOrBlank() -> state.statusMessage
            else -> null
        }
        if (message != null) {
            val actionLabel = if (result != null && result.failedCount > 0) "Ver log" else null
            val snackbarResult = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = actionLabel,
                duration = if (actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short
            )
            viewModel.consumeFeedback()
            if (snackbarResult == SnackbarResult.ActionPerformed) {
                viewModel.refreshLogs()
                viewModel.selectRoute("logs")
            }
        }
    }

    state.pendingCleanupPlan?.let { plan ->
        CleanupConfirmDialog(plan = plan, onDismiss = viewModel::dismissCleanupDialog, onConfirm = viewModel::confirmCleanup)
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            NavigationBar {
                listOf("cleaner" to "Limpeza", "security" to "Vigia", "vault" to "Cofre", "logs" to "Logs").forEach { (route, label) ->
                    NavigationBarItem(selected = state.activeRoute == route, onClick = { viewModel.selectRoute(route) }, label = { Text(label) }, icon = {})
                }
            }
        }
    ) { innerPadding ->
        when (state.activeRoute) {
            "logs" -> LogsScreen(
                errors = state.errors,
                notifications = state.notifications,
                pendingRetentionCutoffMillis = state.pendingRetentionCutoffMillis,
                lastExportedCutoffMillis = state.lastExportedCutoffMillis,
                onSelectRoute = viewModel::selectRoute,
                onPostStatus = viewModel::postStatusMessage,
                onBeginRetention = viewModel::beginOldLogsRetention,
                onCancelRetention = viewModel::cancelOldLogsRetention,
                onRequestExportOldLogs = { kind ->
                    pendingExport = kind
                    exportOnlyOldLogs = true
                    createDocumentLauncher.launch(kind.defaultFileName)
                },
                onConfirmClearOldLogs = viewModel::confirmClearOldLogs,
                modifier = Modifier.padding(innerPadding)
            )
            else -> Text("Aba ativa: ${state.activeRoute}", modifier = Modifier.padding(innerPadding))
        }
    }
}
