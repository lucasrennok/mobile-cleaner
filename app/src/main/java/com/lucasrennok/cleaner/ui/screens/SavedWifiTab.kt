package com.lucasrennok.cleaner.ui.screens

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lucasrennok.cleaner.AppGraph
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.media.Previews
import com.lucasrennok.cleaner.core.net.SavedNetwork
import com.lucasrennok.cleaner.core.net.SavedWifi
import com.lucasrennok.cleaner.core.net.ShellAccess
import com.lucasrennok.cleaner.core.net.WifiQr
import com.lucasrennok.cleaner.core.reports.count
import com.lucasrennok.cleaner.core.vault.QrImage
import com.lucasrennok.cleaner.ui.BaseViewModel
import com.lucasrennok.cleaner.ui.appViewModel
import com.lucasrennok.cleaner.ui.components.ActionIcon
import com.lucasrennok.cleaner.ui.components.AppIcon
import com.lucasrennok.cleaner.ui.components.ConfirmDialog
import com.lucasrennok.cleaner.ui.components.Hint
import com.lucasrennok.cleaner.ui.components.ItemRow
import com.lucasrennok.cleaner.ui.components.PrimaryButton
import com.lucasrennok.cleaner.ui.components.SecondaryButton
import com.lucasrennok.cleaner.ui.components.Section
import com.lucasrennok.cleaner.ui.components.Working
import com.lucasrennok.cleaner.ui.findActivity
import com.lucasrennok.cleaner.ui.openSettings
import com.lucasrennok.cleaner.ui.tryStart
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import rikka.shizuku.Shizuku

/** Uma senha na tela. Some ao fechar e nunca é gravada. */
data class ShownPassword(val network: String, val password: String?)

data class SavedState(
    val access: ShellAccess? = null,
    val networks: List<SavedNetwork>? = null,
    val busy: String? = null,
    val opened: SavedNetwork? = null,
    val shown: ShownPassword? = null
)

class SavedWifiViewModel(graph: AppGraph) : BaseViewModel(graph) {
    private val _state = MutableStateFlow(SavedState())
    val state = _state.asStateFlow()

    fun check(context: Context) {
        val access = SavedWifi(context.applicationContext).access()
        _state.update { it.copy(access = access) }
        if (access == ShellAccess.READY && _state.value.networks == null) load(context)
    }

    fun load(context: Context) = run("Lendo as redes salvas", "Não foi possível ler as redes salvas.") {
        val networks = SavedWifi(context.applicationContext).networks()
        _state.update { it.copy(networks = networks) }
    }

    fun askPermission() {
        try {
            if (Shizuku.shouldShowRequestPermissionRationale()) say("Você já recusou antes. Autorize o Mobile Cleaner dentro do app Shizuku.") else Shizuku.requestPermission(REQUEST)
        } catch (_: IllegalStateException) {
            say("O Shizuku parou. Abra o app dele e inicie de novo.")
        }
    }

    fun open(network: SavedNetwork?) = _state.update { it.copy(opened = network) }

    fun reveal(context: Context, network: SavedNetwork) = run("Lendo a senha", "Não foi possível ler a senha.") {
        val password = SavedWifi(context.applicationContext).password(network.id)
        _state.update { it.copy(shown = ShownPassword(network.name, password)) }
    }

    fun forget(context: Context, network: SavedNetwork) = run("Apagando a rede", "Não foi possível apagar a rede.") {
        val wifi = SavedWifi(context.applicationContext)
        if (!wifi.forget(network.id)) throw IOException("O Android não deixou apagar ${network.name}.")
        say("${network.name} foi apagada do celular.")
        _state.update { it.copy(opened = null) }
        val networks = wifi.networks()
        _state.update { it.copy(networks = networks) }
    }

    /** Lê a captura de tela do QR Code que o Android mostra ao compartilhar uma rede. */
    fun readQr(context: Context, uri: Uri) = run("Lendo a imagem", "Não foi possível abrir a imagem.") {
        val text = QrImage.read(Previews.decodeImage(ImageDecoder.createSource(context.contentResolver, uri), 1600))
        val network = text?.let(WifiQr::parse) ?: throw IOException("Essa imagem não tem o QR Code de uma rede Wi-Fi.")
        _state.update { it.copy(shown = ShownPassword(network.name, network.password)) }
    }

    fun hidePassword() = _state.update { it.copy(shown = null) }

    fun tell(message: String) = say(message)

    private fun run(label: String, failure: String, block: suspend () -> Unit) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = label) }
        work(failure, onEnd = { _state.update { it.copy(busy = null) } }) { block() }
    }

    companion object {
        const val REQUEST = 41
    }
}

@Composable
fun SavedWifiTab() {
    val viewModel = appViewModel { SavedWifiViewModel(it) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var search by rememberSaveable { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) viewModel.readQr(context.applicationContext, uri) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.check(context) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.hidePassword() }
    DisposableEffect(Unit) {
        val answered = Shizuku.OnRequestPermissionResultListener { _, result ->
            if (result == PackageManager.PERMISSION_GRANTED) viewModel.check(context) else viewModel.tell("Sem a autorização o app não consegue ler as redes salvas.")
        }
        val started = Shizuku.OnBinderReceivedListener { viewModel.check(context) }
        val stopped = Shizuku.OnBinderDeadListener { viewModel.check(context) }
        Shizuku.addRequestPermissionResultListener(answered)
        Shizuku.addBinderReceivedListener(started)
        Shizuku.addBinderDeadListener(stopped)
        onDispose {
            Shizuku.removeRequestPermissionResultListener(answered)
            Shizuku.removeBinderReceivedListener(started)
            Shizuku.removeBinderDeadListener(stopped)
            viewModel.hidePassword()
        }
    }

    val networks = state.networks.orEmpty()
    val shown = remember(networks, search) { networks.filter { it.name.contains(search.trim(), ignoreCase = true) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        if (state.busy != null) item(key = "busy") { Working(state.busy.orEmpty()) }
        if (state.access == ShellAccess.READY) {
            if (state.networks != null) item(key = "controls") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        search, { search = it }, Modifier.fillMaxWidth(), placeholder = { Text("Procurar rede salva") }, singleLine = true,
                        leadingIcon = { AppIcon(R.drawable.ic_search) }, trailingIcon = { if (search.isNotEmpty()) ActionIcon(R.drawable.ic_close, "Limpar busca") { search = "" } }
                    )
                    Hint(count(shown.size, "rede salva", "redes salvas"))
                }
            }
            items(shown, key = { it.id }) { network ->
                ItemRow(network.name, detail = labelOf(network.security), icon = if (network.hasPassword) R.drawable.ic_lock else R.drawable.ic_wifi, onClick = { viewModel.open(network) })
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            if (state.busy == null) item(key = "again") { SecondaryButton("Ler de novo", Modifier.padding(top = 12.dp), icon = R.drawable.ic_refresh) { viewModel.load(context) } }
        } else {
            state.access?.let { access -> item(key = "shizuku") { ShizukuCard(access, viewModel) } }
            item(key = "android") {
                Section("Sem instalar nada", Modifier.padding(top = 12.dp)) {
                    Hint("O Android mostra e apaga as redes salvas na própria tela de Wi-Fi. Para ver uma senha, toque na rede e em Compartilhar.")
                    SecondaryButton("Abrir o Wi-Fi do Android", icon = R.drawable.ic_settings) { context.openSettings(Settings.ACTION_WIFI_SETTINGS) }
                    Hint("Apareceu só o QR Code? Tire uma captura da tela e escolha a imagem aqui para ler a senha.")
                    SecondaryButton("Ler QR Code de uma imagem", icon = R.drawable.ic_qr) { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                }
            }
        }
    }
    state.opened?.let { SavedSheet(it, viewModel) }
    state.shown?.let { shownPassword ->
        ConfirmDialog(shownPassword.network, "Pronto", viewModel::hidePassword, viewModel::hidePassword, danger = false, secret = true) {
            if (shownPassword.password == null) Hint("Esta rede não tem senha guardada.") else CopyRow("Senha", shownPassword.password, secret = true)
        }
    }
}

private fun labelOf(security: List<String>): String = security.joinToString(" e ") {
    when (it) {
        "OPEN" -> "Sem senha"
        "OWE" -> "Aberta com criptografia"
        "EAP" -> "Corporativa"
        else -> it
    }
}

@Composable
private fun ShizukuCard(access: ShellAccess, viewModel: SavedWifiViewModel) {
    val context = LocalContext.current
    Section("Ver as redes salvas aqui") {
        if (access == ShellAccess.UNSUPPORTED) {
            Hint("Precisa do Android 11 ou mais novo.")
        } else {
            Hint("O Android não deixa um app comum ler as redes salvas nem as senhas delas. Com o Shizuku, um app gratuito e de código aberto, você dá essa permissão sem root.")
            when (access) {
                ShellAccess.MISSING -> {
                    Hint("Instale, inicie pela depuração sem fio seguindo o passo a passo dele e volte aqui. É preciso iniciar de novo sempre que o celular reiniciar.")
                    PrimaryButton("Instalar o Shizuku", icon = R.drawable.ic_open) { context.tryStart(Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=${SavedWifi.SHIZUKU}".toUri())) }
                }
                ShellAccess.STOPPED -> {
                    Hint("O Shizuku está instalado, mas parado. Abra e toque em Iniciar.")
                    PrimaryButton("Abrir o Shizuku", icon = R.drawable.ic_open) { context.packageManager.getLaunchIntentForPackage(SavedWifi.SHIZUKU)?.let(context::tryStart) }
                }
                else -> PrimaryButton("Autorizar", icon = R.drawable.ic_check, onClick = viewModel::askPermission)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SavedSheet(network: SavedNetwork, viewModel: SavedWifiViewModel) {
    val context = LocalContext.current
    var asking by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    ModalBottomSheet({ viewModel.open(null) }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(network.name, style = MaterialTheme.typography.titleLarge)
            CopyRow("Proteção", labelOf(network.security))
            CopyRow("Conexões feitas", "${network.uses}")
            CopyRow("Conecta sozinho", if (network.autojoin) "Sim" else "Não")
            CopyRow("Rede escondida", if (network.hidden) "Sim" else "Não")
            CopyRow("Endereço físico (MAC)", if (network.randomMac) "Aleatório nesta rede" else "O verdadeiro do celular")
            network.bssid?.let { CopyRow("BSSID", it) }
            network.creator?.let { CopyRow("Salva por", it) }
            if (network.hasPassword) PrimaryButton("Ver a senha", icon = R.drawable.ic_visibility) { asking = true }
            SecondaryButton("Apagar esta rede", icon = R.drawable.ic_delete_forever) { removing = true }
        }
    }
    if (asking) {
        ConfirmDialog("Ver a senha?", "Ver a senha", { asking = false }, {
            asking = false
            context.findActivity()?.askScreenLock("Ver a senha de ${network.name}", viewModel::tell) { viewModel.reveal(context, network) }
        }, danger = false) { Text("Tem certeza de que quer ver a senha de ${network.name}? Confira se não há ninguém olhando para a tela.") }
    }
    if (removing) {
        ConfirmDialog("Apagar ${network.name}?", "Apagar", { removing = false }, { removing = false; viewModel.forget(context, network) }) {
            Text("O celular esquece a senha e não entra mais sozinho nessa rede. Para voltar, será preciso digitar a senha.")
        }
    }
}
