package com.lucasrennok.cleaner.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lucasrennok.cleaner.AppGraph
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.apps.AppGroup
import com.lucasrennok.cleaner.core.net.FirewallService
import com.lucasrennok.cleaner.core.net.LanDevice
import com.lucasrennok.cleaner.core.net.LanScanner
import com.lucasrennok.cleaner.core.net.NetworkReader
import com.lucasrennok.cleaner.core.net.NetworkSummary
import com.lucasrennok.cleaner.core.net.WifiSecurity
import com.lucasrennok.cleaner.core.reports.count
import com.lucasrennok.cleaner.ui.BaseViewModel
import com.lucasrennok.cleaner.ui.appViewModel
import com.lucasrennok.cleaner.ui.components.Hint
import com.lucasrennok.cleaner.ui.components.ItemRow
import com.lucasrennok.cleaner.ui.components.SecondaryButton
import com.lucasrennok.cleaner.ui.components.Section
import com.lucasrennok.cleaner.ui.components.Working
import com.lucasrennok.cleaner.ui.openSettings
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive

data class BlockableApp(val packageName: String, val label: String)

data class NetworkState(
    val loaded: Boolean = false,
    val summary: NetworkSummary? = null,
    val usb: List<String> = emptyList(),
    val devices: List<LanDevice>? = null,
    val scanning: Int? = null,
    val apps: List<BlockableApp> = emptyList()
)

class NetworkViewModel(graph: AppGraph) : BaseViewModel(graph) {
    private val _state = MutableStateFlow(NetworkState())
    val state = _state.asStateFlow()
    val settings = graph.settings.state
    private var scan: Job? = null

    fun refresh(context: Context) {
        val reader = NetworkReader(context.applicationContext)
        work("Não foi possível ler a rede.") {
            _state.update { it.copy(loaded = true, summary = reader.summary(), usb = reader.usbDevices()) }
            val apps = graph.apps.load { isActive }
                .filter { Manifest.permission.INTERNET in it.facts.requestedPermissions && it.packageName != context.packageName && it.group != AppGroup.SYSTEM }
                .map { BlockableApp(it.packageName, it.label) }.sortedBy { it.label.lowercase() }
            _state.update { it.copy(apps = apps) }
        }
    }

    fun scan() {
        val summary = _state.value.summary ?: return
        val own = summary.address ?: return
        scan?.cancel()
        _state.update { it.copy(scanning = 0) }
        scan = work("A busca de aparelhos falhou.", onEnd = { _state.update { it.copy(scanning = null) } }) {
            val devices = LanScanner().scan(own, summary.gateway) { done -> _state.update { it.copy(scanning = done) } }
            _state.update { it.copy(devices = devices) }
        }
    }

    fun setBlocked(context: Context, packageName: String, blocked: Boolean) {
        graph.settings.update { it.copy(blockedApps = if (blocked) it.blockedApps + packageName else it.blockedApps - packageName) }
        FirewallService.refresh(context, graph.settings.current.blockedApps)
    }

    fun permissionDenied() = say("Sem essa permissão o bloqueio não funciona.")
}

@Composable
fun NetworkScreen() {
    val viewModel = appViewModel { NetworkViewModel(it) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val active by FirewallService.active.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var waiting by remember { mutableStateOf<String?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val packageName = waiting
        waiting = null
        if (result.resultCode == Activity.RESULT_OK && packageName != null) viewModel.setBlocked(context, packageName, true) else viewModel.permissionDenied()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh(context) }
    fun change(packageName: String, block: Boolean) {
        val request = if (block) VpnService.prepare(context) else null
        if (request == null) {
            viewModel.setBlocked(context, packageName, block)
        } else {
            waiting = packageName
            permission.launch(request)
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item(key = "connection") { ConnectionCard(state) }
        item(key = "devices") { DevicesCard(state, viewModel::scan) }
        item(key = "firewall") {
            Column(Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Bloqueio de internet", style = MaterialTheme.typography.titleMedium)
                Hint("Corta a internet dos apps que você marcar. O Android mostra uma chave porque isso usa uma VPN que existe só dentro do celular. Não funciona junto com outra VPN.")
                if (settings.blockedApps.isNotEmpty()) {
                    Text(if (active) "Ativo para ${count(settings.blockedApps.size, "app", "apps")}" else "Parado: outra VPN pode estar ligada", color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    Hint("Para valer também depois de reiniciar, ligue a VPN sempre ativa do Mobile Cleaner. Deixe desligada a opção de bloquear conexões sem VPN, senão o celular todo fica sem internet.")
                    SecondaryButton("Abrir configurações de VPN") { context.openSettings(android.provider.Settings.ACTION_VPN_SETTINGS) }
                }
            }
        }
        if (state.apps.isEmpty()) item(key = "loading") { Working("Lendo os apps") }
        items(state.apps, key = { it.packageName }) { app ->
            val blocked = app.packageName in settings.blockedApps
            ItemRow(app.label, detail = if (blocked) "Sem internet" else null) {
                Switch(blocked, { change(app.packageName, it) }, Modifier.semantics { contentDescription = "Bloquear internet de ${app.label}" })
            }
        }
    }
}

@Composable
private fun ConnectionCard(state: NetworkState) {
    val summary = state.summary
    Section("Conexão") {
        if (summary == null) {
            Hint(if (state.loaded) "Sem conexão agora." else "Lendo a rede")
        } else {
            ItemRow(
                summary.kind, icon = R.drawable.ic_wifi, detail = summary.wifiSecurity?.label,
                iconTint = if (summary.wifiSecurity == WifiSecurity.OPEN || summary.wifiSecurity == WifiSecurity.WEP) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
            )
            summary.address?.let { Text("Endereço: $it") }
            summary.gateway?.let { Text("Roteador: $it") }
            if (summary.dns.isNotEmpty()) Text("DNS: ${summary.dns.joinToString()}")
            Hint(if (summary.privateDns) "DNS privado ligado: ninguém na rede vê quais sites você procura." else "DNS privado desligado. Ligue nas configurações de rede para esconder quais sites você procura.")
    }
    }
}

@Composable
private fun DevicesCard(state: NetworkState, onScan: () -> Unit) {
    Section("Aparelhos conectados", Modifier.padding(top = 12.dp)) {
        state.usb.forEach { ItemRow(it, detail = "Ligado no USB", icon = R.drawable.ic_usb) }
        if (state.summary?.kind != "Wi-Fi") {
            Hint("Conecte a um Wi-Fi para procurar aparelhos na rede.")
        } else {
            Hint("Procura só na sua rede. Aparelhos em modo de economia podem não responder, e o Android não mostra o endereço físico (MAC).")
            if (state.scanning != null) Working("Procurando: ${state.scanning} de 254", state.scanning / 254f)
            else SecondaryButton(if (state.devices == null) "Procurar aparelhos" else "Procurar de novo", icon = R.drawable.ic_search, onClick = onScan)
            state.devices?.forEach { device ->
                ItemRow(device.role ?: device.name ?: "Aparelho", detail = listOfNotNull(device.address, device.name.takeIf { device.role != null }).joinToString("  ·  "), icon = if (device.role == "Roteador") R.drawable.ic_router else R.drawable.ic_phone)
            }
        }
    }
}
