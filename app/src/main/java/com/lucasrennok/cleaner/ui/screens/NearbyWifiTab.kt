package com.lucasrennok.cleaner.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lucasrennok.cleaner.AppGraph
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.net.DeviceDetails
import com.lucasrennok.cleaner.core.net.DeviceProbe
import com.lucasrennok.cleaner.core.net.NearbyNetwork
import com.lucasrennok.cleaner.core.net.NearbyWifi
import com.lucasrennok.cleaner.core.net.NetworkReader
import com.lucasrennok.cleaner.core.net.ScanProblem
import com.lucasrennok.cleaner.core.net.WifiSort
import com.lucasrennok.cleaner.core.net.WifiType
import com.lucasrennok.cleaner.core.net.select
import com.lucasrennok.cleaner.core.reports.count
import com.lucasrennok.cleaner.ui.BaseViewModel
import com.lucasrennok.cleaner.ui.appViewModel
import com.lucasrennok.cleaner.ui.components.ActionIcon
import com.lucasrennok.cleaner.ui.components.AppIcon
import com.lucasrennok.cleaner.ui.components.ConfirmDialog
import com.lucasrennok.cleaner.ui.components.EmptyState
import com.lucasrennok.cleaner.ui.components.Hint
import com.lucasrennok.cleaner.ui.components.ItemRow
import com.lucasrennok.cleaner.ui.components.PrimaryButton
import com.lucasrennok.cleaner.ui.components.SecondaryButton
import com.lucasrennok.cleaner.ui.components.Working
import com.lucasrennok.cleaner.ui.components.dateTime
import com.lucasrennok.cleaner.ui.openSettings
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class NearbyState(
    val problem: ScanProblem? = null,
    val networks: List<NearbyNetwork>? = null,
    val scanning: Boolean = false,
    val connected: String? = null,
    val opened: NearbyNetwork? = null,
    /** O que o roteador respondeu, só para a rede em que o celular está. */
    val router: DeviceDetails? = null
)

class NearbyViewModel(graph: AppGraph) : BaseViewModel(graph) {
    private val _state = MutableStateFlow(NearbyState())
    val state = _state.asStateFlow()
    private var waiting: Job? = null
    private var probing: Job? = null

    fun read(context: Context) {
        val nearby = NearbyWifi(context.applicationContext)
        work("Não foi possível ler as redes.") {
            val problem = nearby.problem()
            _state.update { if (problem == null) it.copy(problem = null, networks = nearby.results(), connected = nearby.connectedBssid()) else it.copy(problem = problem) }
        }
    }

    fun scan(context: Context, asked: Boolean) {
        val nearby = NearbyWifi(context.applicationContext)
        if (nearby.problem() != null) return read(context)
        if (!nearby.requestScan()) {
            if (asked) say("O Android permite só quatro buscas a cada dois minutos. Espere um pouco.")
            return read(context)
        }
        _state.update { it.copy(scanning = true) }
        waiting?.cancel()
        // Alguns aparelhos nunca avisam que a busca terminou.
        waiting = work("A busca de redes falhou.") {
            delay(12_000)
            finished(context)
        }
    }

    fun finished(context: Context) {
        waiting?.cancel()
        _state.update { it.copy(scanning = false) }
        read(context)
    }

    fun open(context: Context, network: NearbyNetwork) {
        _state.update { it.copy(opened = network, router = null) }
        if (network.bssid != _state.value.connected) return
        val reader = NetworkReader(context.applicationContext)
        probing?.cancel()
        probing = work("Não foi possível falar com o roteador.") {
            val summary = reader.summary() ?: return@work
            val details = DeviceProbe().probe(summary.address ?: return@work, summary.gateway ?: return@work, isRouter = true)
            _state.update { if (it.opened == network) it.copy(router = details) else it }
        }
    }

    fun close() {
        probing?.cancel()
        _state.update { it.copy(opened = null, router = null) }
    }

    fun connectOld(context: Context, network: NearbyNetwork, password: String) = work("Não foi possível conectar.") {
        say(NearbyWifi(context.applicationContext).connectOld(network, password))
    }

    fun tell(message: String) = say(message)
}

@Composable
fun NearbyWifiTab() {
    val viewModel = appViewModel { NearbyViewModel(it) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var search by rememberSaveable { mutableStateOf("") }
    var onlyWps by rememberSaveable { mutableStateOf(false) }
    var onlyOpen by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableStateOf(WifiSort.NEAREST) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true) viewModel.scan(context, asked = false) else viewModel.tell("Sem a localização precisa o Android não mostra as redes.")
    }
    LaunchedEffect(Unit) {
        viewModel.scan(context, asked = false)
        NearbyWifi(context.applicationContext).updates().collect { viewModel.finished(context) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.read(context) }

    val networks = state.networks
    when (state.problem) {
        ScanProblem.PERMISSION -> EmptyState(R.drawable.ic_location, "O Android pede a localização", "Quem vê as redes ao redor consegue descobrir onde o celular está, por isso o Android exige essa permissão. O app usa só a lista de redes e não envia nada.") {
            PrimaryButton("Permitir") { permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
            SecondaryButton("Abrir permissões do app") { context.openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, forThisApp = true) }
        }
        ScanProblem.LOCATION_OFF -> EmptyState(R.drawable.ic_location, "A localização está desligada", "Com ela desligada o Android entrega a lista de redes vazia.") {
            PrimaryButton("Ligar a localização") { context.openSettings(Settings.ACTION_LOCATION_SOURCE_SETTINGS) }
        }
        ScanProblem.WIFI_OFF -> EmptyState(R.drawable.ic_wifi, "O Wi-Fi está desligado", "Ligue para ver as redes ao redor.") {
            PrimaryButton("Ligar o Wi-Fi") { context.openSettings(Settings.ACTION_WIFI_SETTINGS) }
        }
        null -> {
            val shown = remember(networks, search, onlyWps, onlyOpen, sort) { networks.orEmpty().select(search, onlyWps, onlyOpen, sort) }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
                item(key = "controls") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            search, { search = it }, Modifier.fillMaxWidth(), placeholder = { Text("Procurar rede") }, singleLine = true,
                            leadingIcon = { AppIcon(R.drawable.ic_search) }, trailingIcon = { if (search.isNotEmpty()) ActionIcon(R.drawable.ic_close, "Limpar busca") { search = "" } }
                        )
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WifiSort.entries.forEach { option -> FilterChip(sort == option, { sort = option }, { Text(option.label) }, leadingIcon = if (sort == option) ({ AppIcon(R.drawable.ic_sort) }) else null) }
                            FilterChip(onlyWps, { onlyWps = !onlyWps }, { Text("WPS ativo") })
                            FilterChip(onlyOpen, { onlyOpen = !onlyOpen }, { Text("Sem senha") })
                        }
                        if (state.scanning) Working("Procurando redes") else SecondaryButton("Procurar de novo", icon = R.drawable.ic_refresh) { viewModel.scan(context, asked = true) }
                        if (networks != null) Hint(if (shown.size == networks.size) count(shown.size, "rede", "redes") else "${shown.size} de ${count(networks.size, "rede", "redes")}")
                    }
                }
                items(shown, key = { it.bssid }) { network ->
                    WifiRow(network, network.bssid == state.connected) { viewModel.open(context, network) }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
    state.opened?.let { NetworkSheet(it, it.bssid == state.connected, state.router, viewModel) }
}

private fun iconOf(network: NearbyNetwork): Int = when (network.bars) {
    4 -> R.drawable.ic_wifi4
    3 -> R.drawable.ic_wifi3
    2 -> R.drawable.ic_wifi2
    else -> R.drawable.ic_wifi1
}

@Composable
private fun signalColor(network: NearbyNetwork) = when (network.bars) {
    4, 3 -> MaterialTheme.colorScheme.primary
    2 -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.error
}

@Composable
private fun WifiRow(network: NearbyNetwork, connected: Boolean, onClick: () -> Unit) {
    val facts = listOfNotNull(if (connected) "Conectado" else null, network.type.label.substringBefore(','), if (network.hasWps) "WPS" else null, network.band).joinToString("  ·  ")
    ItemRow(network.title, detail = "$facts\n${network.bssid}", detailLines = 3, icon = iconOf(network), iconTint = signalColor(network), onClick = onClick) {
        if (!network.type.isSafe) AppIcon(R.drawable.ic_warning, "Proteção fraca", Modifier.padding(end = 8.dp), MaterialTheme.colorScheme.tertiary)
        Text("${network.signal}%", style = MaterialTheme.typography.labelLarge, color = signalColor(network))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NetworkSheet(network: NearbyNetwork, connected: Boolean, router: DeviceDetails?, viewModel: NearbyViewModel) {
    val context = LocalContext.current
    var typing by remember { mutableStateOf(false) }
    val confirm = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        NearbyWifi.messageOf(result.resultCode, result.data)?.let(viewModel::tell)
    }
    fun connect(password: String) {
        typing = false
        val intent = NearbyWifi(context.applicationContext).connectIntent(network, password)
        if (intent != null) confirm.launch(intent) else viewModel.connectOld(context, network, password)
    }
    ModalBottomSheet(viewModel::close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(network.title, style = MaterialTheme.typography.titleLarge)
            when {
                connected -> Hint("O celular está conectado aqui.")
                network.isHidden -> Hint("Esta rede esconde o nome. Para entrar, use Adicionar rede nas configurações de Wi-Fi.")
                network.type == WifiType.WEP || network.type == WifiType.ENTERPRISE -> Unit
                else -> PrimaryButton("Conectar", icon = R.drawable.ic_wifi) { if (network.type.needsPassword) typing = true else connect("") }
            }
            if (!connected && (network.isHidden || network.type == WifiType.WEP || network.type == WifiType.ENTERPRISE)) {
                SecondaryButton("Abrir o Wi-Fi do Android", icon = R.drawable.ic_settings) { context.openSettings(Settings.ACTION_WIFI_SETTINGS) }
            }
            CopyRow("Sinal", "${network.signal}% (${network.level} dBm)")
            CopyRow("Proteção", network.type.label)
            if (network.type == WifiType.OPEN) Hint("Quem estiver por perto consegue ver o que passa por ela sem proteção.")
            CopyRow("BSSID", network.bssid)
            CopyRow("Frequência", listOfNotNull(network.band, "canal ${network.channel}".takeIf { network.channel > 0 }, network.width).joinToString(", "))
            network.standard?.let { CopyRow("Padrão", it) }
            CopyRow("Vista em", dateTime(network.seenAt))

            Text("WPS", style = MaterialTheme.typography.titleMedium)
            val wps = network.wps
            if (!network.hasWps && wps == null) {
                Hint("Desligado ou não anunciado.")
            } else {
                CopyRow("Estado", if (wps?.locked == true) "Ativo, com o PIN bloqueado" else "Ativo")
                if (!wps?.methods.isNullOrEmpty()) CopyRow("Formas de conectar", wps.methods.joinToString(", "))
                wps?.configured?.let { CopyRow("Roteador configurado", if (it) "Sim" else "Não") }
                Hint("O PIN do WPS pode ser descoberto por tentativa. Se a rede é sua, desligue o WPS no roteador.")
            }

            Text("Roteador", style = MaterialTheme.typography.titleMedium)
            val facts = listOf(
                "Nome" to (wps?.deviceName ?: router?.names?.firstOrNull()), "Fabricante" to (wps?.manufacturer ?: router?.manufacturer),
                "Modelo" to (wps?.model ?: router?.model), "Número de série" to (wps?.serial ?: router?.serial), "Programa" to router?.system
            ).filter { it.second != null }
            facts.forEach { (name, value) -> CopyRow(name, value.orEmpty()) }
            when {
                connected && router == null -> Working("Perguntando ao roteador")
                facts.isEmpty() -> Hint("Este roteador não anuncia fabricante, modelo nem número de série.")
                facts.none { it.first == "Número de série" } -> Hint("O roteador não anuncia o número de série.")
            }
        }
    }
    if (typing) PasswordDialog(network, { typing = false }, ::connect)
}

@Composable
private fun PasswordDialog(network: NearbyNetwork, onDismiss: () -> Unit, onConnect: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    ConfirmDialog("Conectar a ${network.title}", "Conectar", onDismiss, { onConnect(password) }, danger = false, enabled = NearbyWifi.isValidPassword(password), secret = true) {
        SecretField(password, { password = it }, "Senha do Wi-Fi")
        Hint("De 8 a 63 letras e números. O Android pede a sua confirmação em seguida.")
    }
}
