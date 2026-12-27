package com.lucasrennok.cleaner.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.VpnService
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lucasrennok.cleaner.AppGraph
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.apps.AppGroup
import com.lucasrennok.cleaner.core.net.DeviceDetails
import com.lucasrennok.cleaner.core.net.DeviceProbe
import com.lucasrennok.cleaner.core.net.FirewallService
import com.lucasrennok.cleaner.core.net.LanDevice
import com.lucasrennok.cleaner.core.net.LanScanner
import com.lucasrennok.cleaner.core.net.NetworkReader
import com.lucasrennok.cleaner.core.net.NetworkSummary
import com.lucasrennok.cleaner.core.net.PublicIp
import com.lucasrennok.cleaner.core.net.WifiSecurity
import com.lucasrennok.cleaner.core.reports.count
import com.lucasrennok.cleaner.ui.BaseViewModel
import com.lucasrennok.cleaner.ui.appViewModel
import com.lucasrennok.cleaner.ui.components.ActionIcon
import com.lucasrennok.cleaner.ui.components.AppIcon
import com.lucasrennok.cleaner.ui.components.Hint
import com.lucasrennok.cleaner.ui.components.ItemRow
import com.lucasrennok.cleaner.ui.components.SecondaryButton
import com.lucasrennok.cleaner.ui.components.Section
import com.lucasrennok.cleaner.ui.components.Working
import com.lucasrennok.cleaner.ui.openSettings
import com.lucasrennok.cleaner.ui.tryStart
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
    /** Null enquanto a lista não foi lida. */
    val apps: List<BlockableApp>? = null,
    val opened: LanDevice? = null,
    val details: DeviceDetails? = null,
    val lookingUp: Boolean = false,
    val publicIp: PublicIp? = null
)

class NetworkViewModel(graph: AppGraph) : BaseViewModel(graph) {
    private val _state = MutableStateFlow(NetworkState())
    val state = _state.asStateFlow()
    val settings = graph.settings.state
    private var scan: Job? = null
    private var probing: Job? = null

    fun refresh(context: Context) {
        val reader = NetworkReader(context.applicationContext)
        work("Não foi possível ler a rede.") {
            _state.update { it.copy(loaded = true, summary = reader.summary(), usb = reader.usbDevices()) }
            val apps = graph.apps.load { isActive }
                .filter { Manifest.permission.INTERNET in it.facts.requestedPermissions && it.packageName != context.packageName && (it.hasLauncher || it.group != AppGroup.SYSTEM) }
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

    fun openDevice(device: LanDevice) {
        _state.update { it.copy(opened = device, details = null) }
        val summary = _state.value.summary ?: return
        val own = summary.address ?: return
        if (device.address == own) return
        probing?.cancel()
        probing = work("Não foi possível falar com o aparelho.") {
            val details = DeviceProbe().probe(own, device.address, device.address == summary.gateway)
            _state.update { if (it.opened == device) it.copy(details = details) else it }
        }
    }

    fun closeDevice() {
        probing?.cancel()
        _state.update { it.copy(opened = null, details = null) }
    }

    fun lookUpPublicIp() {
        _state.update { it.copy(lookingUp = true) }
        work("Não foi possível consultar. Veja se há internet.", onEnd = { _state.update { it.copy(lookingUp = false) } }) {
            val found = PublicIp.lookUp()
            _state.update { it.copy(publicIp = found) }
        }
    }

    fun setBlocked(context: Context, packages: Set<String>, blocked: Boolean) {
        graph.settings.update { it.copy(blockedApps = if (blocked) it.blockedApps + packages else it.blockedApps - packages) }
        FirewallService.refresh(context, graph.settings.current.blockedApps)
    }

    fun permissionDenied() = say("Sem essa permissão o bloqueio não funciona.")
}

private enum class NetworkTab(val label: String) { CONNECTION("Conexão"), NEARBY("Ao redor"), SAVED("Salvas"), FIREWALL("Bloqueio") }

@Composable
fun NetworkScreen() {
    val viewModel = appViewModel { NetworkViewModel(it) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(NetworkTab.CONNECTION) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh(context) }

    Column(Modifier.fillMaxSize()) {
        PrimaryScrollableTabRow(tab.ordinal, containerColor = MaterialTheme.colorScheme.background, edgePadding = 0.dp, minTabWidth = 80.dp) {
            NetworkTab.entries.forEach { option -> Tab(tab == option, { tab = option }, text = { Text(option.label) }) }
        }
        when (tab) {
            NetworkTab.CONNECTION -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
                item(key = "connection") { ConnectionCard(state) }
                item(key = "public") { PublicIpCard(state, viewModel::lookUpPublicIp) }
                item(key = "devices") { DevicesCard(state, viewModel::scan, viewModel::openDevice) }
            }
            NetworkTab.NEARBY -> NearbyWifiTab()
            NetworkTab.SAVED -> SavedWifiTab()
            NetworkTab.FIREWALL -> FirewallTab(state, viewModel)
        }
    }
    state.opened?.let { DeviceSheet(it, state.details, viewModel::closeDevice) }
}

@Composable
private fun FirewallTab(state: NetworkState, viewModel: NetworkViewModel) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val active by FirewallService.active.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var waiting by remember { mutableStateOf<Set<String>?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val packages = waiting
        waiting = null
        if (result.resultCode == Activity.RESULT_OK && packages != null) viewModel.setBlocked(context, packages, true) else viewModel.permissionDenied()
    }
    fun change(packages: Set<String>, block: Boolean) {
        val request = if (block) VpnService.prepare(context) else null
        if (request == null) {
            viewModel.setBlocked(context, packages, block)
        } else {
            waiting = packages
            permission.launch(request)
        }
    }

    val apps = state.apps.orEmpty()
    val all = remember(apps) { apps.mapTo(HashSet()) { it.packageName } }
    val shown = remember(apps, search) { apps.filter { it.label.contains(search.trim(), ignoreCase = true) || it.packageName.contains(search.trim(), ignoreCase = true) } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item(key = "firewall") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Bloqueio de internet", style = MaterialTheme.typography.titleMedium)
                Hint("Corta a internet dos apps que você marcar. O Android mostra uma chave porque isso usa uma VPN que existe só dentro do celular. Não funciona junto com outra VPN.")
                if (settings.blockedApps.isNotEmpty()) {
                    Text(if (active) "Ativo para ${count(settings.blockedApps.size, "app", "apps")}" else "Parado: outra VPN pode estar ligada", color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    Hint("Para valer também depois de reiniciar, ligue a VPN sempre ativa do Mobile Cleaner. Deixe desligada a opção de bloquear conexões sem VPN, senão o celular todo fica sem internet.")
                    SecondaryButton("Abrir configurações de VPN") { context.openSettings(android.provider.Settings.ACTION_VPN_SETTINGS) }
                }
            }
        }
        if (state.apps == null) {
            item(key = "loading") { Working("Lendo os apps") }
        } else {
            item(key = "search") {
                OutlinedTextField(
                    search, { search = it }, Modifier.fillMaxWidth().padding(top = 12.dp), placeholder = { Text("Procurar app") }, singleLine = true,
                    leadingIcon = { AppIcon(R.drawable.ic_search) }, trailingIcon = { if (search.isNotEmpty()) ActionIcon(R.drawable.ic_close, "Limpar busca") { search = "" } }
                )
            }
            if (search.isBlank() && apps.isNotEmpty()) item(key = "all") {
                ItemRow("Todos os apps (${all.size})", detail = "Ligações e SMS continuam. Um app instalado depois começa com internet.") {
                    Switch(settings.blockedApps.containsAll(all), { change(all, it) }, Modifier.semantics { contentDescription = "Bloquear internet de todos os apps" })
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            if (shown.isEmpty()) item(key = "none") { Hint(if (apps.isEmpty()) "Nenhum app instalado usa a internet." else "Nenhum app com esse nome.", Modifier.padding(vertical = 16.dp)) }
        }
        items(shown, key = { it.packageName }) { app ->
            val blocked = app.packageName in settings.blockedApps
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                PackageIcon(app.packageName)
                ItemRow(app.label, Modifier.weight(1f), detail = if (blocked) "Sem internet" else null) {
                    Switch(blocked, { change(setOf(app.packageName), it) }, Modifier.semantics { contentDescription = "Bloquear internet de ${app.label}" })
                }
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
private fun PublicIpCard(state: NetworkState, onLookUp: () -> Unit) {
    val context = LocalContext.current
    val found = state.publicIp
    Section("IP público", Modifier.padding(top = 12.dp)) {
        Hint("É o endereço que os sites veem. A consulta usa o serviço ${PublicIp.SERVICE}, só quando você toca no botão.")
        when {
            state.lookingUp -> Working("Consultando")
            else -> SecondaryButton(if (found == null) "Consultar meu IP" else "Consultar de novo", icon = R.drawable.ic_globe, onClick = onLookUp)
        }
        if (found != null) {
            CopyRow("Endereço", found.address)
            listOf(
                "Tipo" to found.version, "Operadora" to found.provider, "Empresa" to found.organization.takeIf { it != found.provider }, "Rede da operadora (ASN)" to found.asn,
                "Site da operadora" to found.domain, "Cidade" to found.city, "Estado" to found.region, "País" to found.country, "Continente" to found.continent,
                "CEP" to found.postalCode, "Fuso horário" to found.timeZone
            ).forEach { (name, value) -> if (value != null) CopyRow(name, value) }
            if (found.latitude != null && found.longitude != null) {
                val place = "${found.latitude},${found.longitude}"
                CopyRow("Coordenadas", place)
                SecondaryButton("Ver no mapa", icon = R.drawable.ic_location) { context.tryStart(Intent(Intent.ACTION_VIEW, "geo:$place?q=$place".toUri())) }
            }
            Hint("O lugar é o da operadora, não o seu. Pode errar de cidade, e com VPN mostra o lugar da VPN.")
        }
    }
}

@Composable
private fun DevicesCard(state: NetworkState, onScan: () -> Unit, onOpen: (LanDevice) -> Unit) {
    Section("Aparelhos conectados", Modifier.padding(top = 12.dp)) {
        state.usb.forEach { ItemRow(it, detail = "Ligado no USB", icon = R.drawable.ic_usb) }
        if (state.summary?.kind != "Wi-Fi") {
            Hint("Conecte a um Wi-Fi para procurar aparelhos na rede.")
        } else {
            Hint("Procura só na sua rede. Toque em um aparelho para ver mais. Aparelhos em modo de economia podem não responder, e o Android não mostra o endereço físico (MAC).")
            if (state.scanning != null) Working("Procurando: ${state.scanning} de 254", state.scanning / 254f)
            else SecondaryButton(if (state.devices == null) "Procurar aparelhos" else "Procurar de novo", icon = R.drawable.ic_search, onClick = onScan)
            state.devices?.forEach { device ->
                ItemRow(device.role ?: device.name ?: "Aparelho", detail = listOfNotNull(device.address, device.name.takeIf { device.role != null }).joinToString("  ·  "), icon = if (device.role == "Roteador") R.drawable.ic_router else R.drawable.ic_phone, onClick = { onOpen(device) })
            }
        }
    }
}
