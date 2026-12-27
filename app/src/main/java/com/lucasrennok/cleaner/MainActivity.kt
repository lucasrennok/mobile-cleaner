package com.lucasrennok.cleaner

import android.content.Intent
import android.graphics.Color
import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.lucasrennok.cleaner.core.net.FirewallService
import com.lucasrennok.cleaner.core.vigia.VigiaNotifier
import com.lucasrennok.cleaner.ui.CleanerRoot
import com.lucasrennok.cleaner.ui.MainViewModel
import com.lucasrennok.cleaner.ui.Route
import com.lucasrennok.cleaner.ui.theme.CleanerTheme
import com.lucasrennok.cleaner.ui.theme.isDark

class MainActivity : ComponentActivity() {
    private lateinit var viewModel: MainViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as CleanerApp).graph
        viewModel = ViewModelProvider(this, viewModelFactory { initializer { MainViewModel(graph) } })[MainViewModel::class.java]
        // Ao girar a tela o intent antigo continua aqui; só vale na primeira abertura.
        if (savedInstanceState == null) openRouteFrom(intent)
        val blocked = graph.settings.current.blockedApps
        if (blocked.isNotEmpty() && VpnService.prepare(this) == null) FirewallService.refresh(this, blocked)
        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val dark = isDark(settings.theme)
            LaunchedEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(style, style)
            }
            CleanerTheme(settings.theme, settings.accent) { CleanerRoot(viewModel) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openRouteFrom(intent)
    }

    private fun openRouteFrom(intent: Intent) {
        intent.getStringExtra(VigiaNotifier.EXTRA_TARGET_ROUTE)?.let { viewModel.open(Route.of(it)) }
    }
}
