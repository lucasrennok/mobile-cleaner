package com.lucasrennok.cleaner.ui.screens

import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.vault.BackupPreview
import com.lucasrennok.cleaner.core.vault.OtpItem
import com.lucasrennok.cleaner.core.vault.OtpSpec
import com.lucasrennok.cleaner.core.vault.PasswordGenerator
import com.lucasrennok.cleaner.core.vault.PasswordItem
import com.lucasrennok.cleaner.core.vault.QrImage
import com.lucasrennok.cleaner.core.vault.Totp
import com.lucasrennok.cleaner.ui.appViewModel
import com.lucasrennok.cleaner.ui.components.ActionIcon
import com.lucasrennok.cleaner.ui.components.ConfirmDialog
import com.lucasrennok.cleaner.ui.components.EmptyState
import com.lucasrennok.cleaner.ui.components.Hint
import com.lucasrennok.cleaner.ui.components.PrimaryButton
import com.lucasrennok.cleaner.ui.components.SecondaryButton
import com.lucasrennok.cleaner.ui.components.Working
import com.lucasrennok.cleaner.ui.components.dateTime
import com.lucasrennok.cleaner.ui.findActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun VaultScreen() {
    val viewModel = appViewModel { VaultViewModel(it) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val activity = LocalContext.current.findActivity()
    // Capturas, gravações, miniatura dos recentes e janelas de outros apps ficam de fora enquanto o cofre aparece.
    DisposableEffect(activity) {
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 31) window?.setHideOverlayWindows(true)
        viewModel.returned()
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            if (Build.VERSION.SDK_INT >= 31) window?.setHideOverlayWindows(false)
            if (activity?.isChangingConfigurations != true) viewModel.left()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.returned() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) viewModel.left() }

    when (state.stage) {
        VaultStage.LOADING -> Unit
        VaultStage.CREATE -> CreateVault(state, viewModel)
        VaultStage.LOCKED -> UnlockVault(state, viewModel)
        VaultStage.OPEN -> OpenVault(state, viewModel)
    }
}

@Composable
private fun CreateVault(state: VaultState, viewModel: VaultViewModel) {
    var password by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    val problem = PasswordGenerator.masterProblem(password)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Criar o cofre", style = MaterialTheme.typography.headlineSmall)
        Hint("A senha mestra protege suas senhas e códigos. Ela não fica gravada em lugar nenhum e não existe recuperação: se você esquecer, o conteúdo se perde.")
        SecretField(password, { password = it }, "Senha mestra", error = problem?.takeIf { password.isNotEmpty() })
        SecretField(repeated, { repeated = it }, "Repita a senha mestra", error = if (repeated.isNotEmpty() && repeated != password) "As senhas são diferentes." else null)
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (state.busy) Working("Criando a chave") else PrimaryButton("Criar cofre", icon = R.drawable.ic_lock, enabled = problem == null && password == repeated) { viewModel.create(password) }
    }
}

@Composable
private fun UnlockVault(state: VaultState, viewModel: VaultViewModel) {
    val context = LocalContext.current
    var password by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Cofre trancado", style = MaterialTheme.typography.headlineSmall)
        SecretField(password, { password = it }, "Senha mestra", error = state.error)
        if (state.busy) {
            Working("Abrindo")
        } else {
            PrimaryButton("Abrir", icon = R.drawable.ic_key, enabled = password.isNotEmpty()) { viewModel.unlock(password) }
            if (state.hasBiometrics) SecondaryButton("Usar biometria", icon = R.drawable.ic_fingerprint) {
                viewModel.cipherToUnlock { cipher -> context.askBiometrics("Abrir o cofre", cipher, viewModel::biometricError, viewModel::unlockWithBiometrics) }
            }
    }
    }
}

private enum class VaultDialog { PASSWORD, CODE, BACKUP, CHANGE_PASSWORD }

@Composable
private fun OpenVault(state: VaultState, viewModel: VaultViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var dialog by remember { mutableStateOf<VaultDialog?>(null) }
    var editing by remember { mutableStateOf<PasswordItem?>(null) }
    var backupPassword by remember { mutableStateOf("") }
    var restoring by remember { mutableStateOf<Uri?>(null) }

    val scanner = rememberLauncherForActivityResult(ScanContract()) { result -> result.contents?.let(viewModel::addFromQr) }
    val image = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.Default) {
                runCatching {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        // Fotos de 100 MP estourariam a memória, e o QR Code não precisa disso.
                        decoder.setTargetSampleSize((maxOf(info.size.width, info.size.height) / 2048).coerceAtLeast(1))
                    }
                }.getOrNull()?.let(QrImage::read)
            }
            viewModel.addFromQr(text)
        }
    }
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val password = backupPassword
        backupPassword = ""
        if (uri != null) viewModel.backup(password) { context.contentResolver.openOutputStream(uri, "wt") }
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { restoring = it }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Hint(if (state.lastBackupAt == 0L) "Sem backup ainda" else "Backup em ${dateTime(state.lastBackupAt)}", Modifier.weight(1f))
            if (state.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            ActionIcon(R.drawable.ic_lock, "Trancar") { viewModel.lock() }
            VaultMenu(
                state,
                onBackup = { dialog = VaultDialog.BACKUP },
                onRestore = { viewModel.goingToPicker(); openBackup.launch(arrayOf("*/*")) },
                onChangePassword = { dialog = VaultDialog.CHANGE_PASSWORD },
                onBiometrics = {
                    if (state.hasBiometrics) viewModel.disableBiometrics()
                    else viewModel.cipherToEnable { cipher -> context.askBiometrics("Ativar a biometria", cipher, viewModel::biometricError, viewModel::enableBiometrics) }
                }
            )
        }
        PrimaryTabRow(tab, containerColor = MaterialTheme.colorScheme.background) {
            Tab(tab == 0, { tab = 0 }, text = { Text("Senhas (${state.data.passwords.size})") })
            Tab(tab == 1, { tab = 1 }, text = { Text("Códigos (${state.data.codes.size})") })
        }
        if (tab == 0) {
            PasswordList(state.data.passwords, viewModel, Modifier.weight(1f), onEdit = { editing = it })
            PrimaryButton("Adicionar senha", Modifier.fillMaxWidth().padding(16.dp), icon = R.drawable.ic_add) { dialog = VaultDialog.PASSWORD }
        } else {
            CodeList(state.data.codes, viewModel, Modifier.weight(1f))
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Ler QR Code", icon = R.drawable.ic_qr) {
                    viewModel.goingToPicker()
                    scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false).setOrientationLocked(false).setPrompt("Aponte para o QR Code do site"))
                }
                SecondaryButton("Imagem", icon = R.drawable.ic_image) { viewModel.goingToPicker(); image.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                ActionIcon(R.drawable.ic_edit, "Digitar a chave") { dialog = VaultDialog.CODE }
            }
        }
    }

    if (dialog == VaultDialog.PASSWORD || editing != null) {
        PasswordDialog(editing ?: PasswordItem(""), isNew = editing == null, onDismiss = { dialog = null; editing = null }) { dialog = null; editing = null; viewModel.save(it) }
    }
    when (dialog) {
        VaultDialog.CODE -> CodeDialog({ dialog = null }) { dialog = null; viewModel.addCode(it) }
        VaultDialog.BACKUP -> TextDialog("Backup criptografado", "Senha mestra", "Escolher onde salvar", secret = true, onDismiss = { dialog = null }) {
            dialog = null
            backupPassword = it
            viewModel.goingToPicker()
            saveBackup.launch("mobile-cleaner-cofre.mcbak")
        }
        VaultDialog.CHANGE_PASSWORD -> ChangePasswordDialog({ dialog = null }) { current, new -> dialog = null; viewModel.changePassword(current, new) }
        else -> Unit
    }
    restoring?.let { uri ->
        TextDialog("Abrir backup", "Senha mestra do backup", "Conferir", secret = true, onDismiss = { restoring = null }) { password ->
            restoring = null
            viewModel.readBackup(password) { context.contentResolver.openInputStream(uri) }
        }
    }
    state.preview?.let { RestoreDialog(it, viewModel) }
}

@Composable
private fun VaultMenu(state: VaultState, onBackup: () -> Unit, onRestore: () -> Unit, onChangePassword: () -> Unit, onBiometrics: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        ActionIcon(R.drawable.ic_more, "Opções do cofre") { open = true }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text("Fazer backup") }, { open = false; onBackup() })
            DropdownMenuItem({ Text("Restaurar backup") }, { open = false; onRestore() })
            DropdownMenuItem({ Text("Trocar a senha mestra") }, { open = false; onChangePassword() })
            DropdownMenuItem({ Text(if (state.hasBiometrics) "Desativar a biometria" else "Ativar a biometria") }, { open = false; onBiometrics() })
        }
    }
}

@Composable
private fun RestoreDialog(preview: BackupPreview, viewModel: VaultViewModel) {
    ConfirmDialog("Somar este backup?", "Somar ao cofre", viewModel::dismissPreview, viewModel::applyBackup, danger = false) {
        Text("Feito em ${dateTime(preview.manifest.createdAt)}, com ${preview.manifest.passwords} senhas e ${preview.manifest.codes} códigos.")
        if (preview.sameVault) {
            Text("Saiu deste mesmo cofre.")
        } else {
            Text("Saiu de OUTRO cofre. Continue só se foi você que fez, em outro celular ou antes de reinstalar o app.", color = MaterialTheme.colorScheme.error)
        }
        Hint("Nada que já está no cofre é trocado ou apagado.")
    }
}

@Composable
private fun PasswordList(items: List<PasswordItem>, viewModel: VaultViewModel, modifier: Modifier, onEdit: (PasswordItem) -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<PasswordItem?>(null) }
    val shown = remember(items, text) {
        items.filter { text.isBlank() || it.title.contains(text, true) || it.username.contains(text, true) || it.url.contains(text, true) }.sortedBy { it.title.lowercase() }
    }
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp)) {
        if (items.isEmpty()) item { EmptyState(R.drawable.ic_key, "Nenhuma senha ainda", "Tudo fica cifrado neste celular. Faça um backup depois de adicionar.") }
        if (items.size > 5) item(key = "search") { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), placeholder = { Text("Procurar") }, singleLine = true) }
        items(shown, key = { it.id }) { item ->
            Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Ver e editar") { onEdit(item) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(item.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (item.username.isNotEmpty()) Text(item.username, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                ActionIcon(R.drawable.ic_copy, "Copiar senha de ${item.title}") { viewModel.copySecret(context, "Senha", item.password) }
                ActionIcon(R.drawable.ic_trash, "Apagar ${item.title}") { deleting = item }
            }
        }
    }
    deleting?.let { item ->
        ConfirmDialog("Apagar ${item.title}?", "Apagar", { deleting = null }, { deleting = null; viewModel.deletePassword(item.id) }) { Text("A senha some do cofre. Ela só volta se estiver em um backup.") }
    }
}

@Composable
private fun CodeList(items: List<OtpItem>, viewModel: VaultViewModel, modifier: Modifier) {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var deleting by remember { mutableStateOf<OtpItem?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000 - now % 1000)
        }
    }
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp)) {
        if (items.isEmpty()) item { EmptyState(R.drawable.ic_qr, "Nenhum código ainda", "Leia o QR Code que o site mostra ao ativar a verificação em duas etapas. A exportação do Google Authenticator também funciona.") }
        items(items, key = { it.id }) { item ->
            val code = Totp.code(item.spec, now)
            val left = Totp.secondsLeft(item.spec, now)
            Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Copiar") { viewModel.copySecret(context, "Código", code) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(listOf(item.spec.issuer, item.spec.account).filter { it.isNotBlank() }.joinToString("  ·  "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        code.chunked((code.length + 1) / 2).joinToString(" "), style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace,
                        color = if (left <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onBackground
                    )
                }
                Text("$left s", style = MaterialTheme.typography.bodyMedium)
                CircularProgressIndicator(progress = { left / item.spec.periodSeconds.toFloat() }, modifier = Modifier.padding(start = 10.dp).size(24.dp), strokeWidth = 3.dp)
                ActionIcon(R.drawable.ic_trash, "Apagar ${item.spec.issuer}") { deleting = item }
            }
        }
        if (items.isNotEmpty()) item(key = "hint") { Hint("Se o site recusar um código, confira se o relógio do celular está em automático.", Modifier.padding(top = 12.dp)) }
    }
    deleting?.let { item ->
        ConfirmDialog("Apagar o código?", "Apagar", { deleting = null }, { deleting = null; viewModel.deleteCode(item.id) }) {
            Text("Desative antes a verificação em duas etapas no site de ${item.spec.issuer.ifBlank { item.spec.account }}. Sem o código, você pode perder o acesso à conta.")
        }
    }
}

@Composable
private fun PasswordDialog(initial: PasswordItem, isNew: Boolean, onDismiss: () -> Unit, onSave: (PasswordItem) -> Unit) {
    var item by remember { mutableStateOf(initial) }
    ConfirmDialog(if (isNew) "Nova senha" else "Editar senha", "Salvar", onDismiss, { onSave(item) }, danger = false, enabled = item.title.isNotBlank()) {
        OutlinedTextField(item.title, { item = item.copy(title = it) }, Modifier.fillMaxWidth(), label = { Text("Nome") }, singleLine = true)
        OutlinedTextField(item.username, { item = item.copy(username = it) }, Modifier.fillMaxWidth(), label = { Text("Usuário ou e-mail") }, singleLine = true)
        SecretField(item.password, { item = item.copy(password = it) }, "Senha")
        SecondaryButton("Gerar senha forte", icon = R.drawable.ic_casino) { item = item.copy(password = PasswordGenerator.generate()) }
        OutlinedTextField(item.url, { item = item.copy(url = it) }, Modifier.fillMaxWidth(), label = { Text("Site") }, singleLine = true)
        OutlinedTextField(item.notes, { item = item.copy(notes = it) }, Modifier.fillMaxWidth(), label = { Text("Notas e códigos de recuperação") }, minLines = 2)
    }
}

@Composable
private fun CodeDialog(onDismiss: () -> Unit, onSave: (OtpSpec) -> Unit) {
    var issuer by remember { mutableStateOf("") }
    var account by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    ConfirmDialog("Digitar a chave", "Adicionar", onDismiss, { onSave(OtpSpec(issuer, account, secret)) }, danger = false, enabled = issuer.isNotBlank() && secret.isNotBlank()) {
        OutlinedTextField(issuer, { issuer = it }, Modifier.fillMaxWidth(), label = { Text("Site ou app") }, singleLine = true)
        OutlinedTextField(account, { account = it }, Modifier.fillMaxWidth(), label = { Text("Conta") }, singleLine = true)
        SecretField(secret, { secret = it }, "Chave")
        Hint("No site, procure por \"não consigo ler o QR Code\" para ver a chave em texto.")
    }
}

@Composable
private fun ChangePasswordDialog(onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    val problem = PasswordGenerator.masterProblem(new)
    ConfirmDialog("Trocar a senha mestra", "Trocar", onDismiss, { onSave(current, new) }, danger = false, enabled = current.isNotEmpty() && problem == null && new == repeated) {
        SecretField(current, { current = it }, "Senha atual")
        SecretField(new, { new = it }, "Senha nova", error = problem?.takeIf { new.isNotEmpty() })
        SecretField(repeated, { repeated = it }, "Repita a senha nova", error = if (repeated.isNotEmpty() && repeated != new) "As senhas são diferentes." else null)
    }
}
