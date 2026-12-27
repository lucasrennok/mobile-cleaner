package com.lucasrennok.cleaner.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import com.lucasrennok.cleaner.AppGraph
import com.lucasrennok.cleaner.core.reports.count
import com.lucasrennok.cleaner.core.vault.BackupPreview
import com.lucasrennok.cleaner.core.vault.OtpFormatException
import com.lucasrennok.cleaner.core.vault.OtpItem
import com.lucasrennok.cleaner.core.vault.OtpSpec
import com.lucasrennok.cleaner.core.vault.OtpUri
import com.lucasrennok.cleaner.core.vault.PasswordItem
import com.lucasrennok.cleaner.core.vault.Totp
import com.lucasrennok.cleaner.core.vault.VaultBlockedException
import com.lucasrennok.cleaner.core.vault.VaultCodec
import com.lucasrennok.cleaner.core.vault.VaultData
import com.lucasrennok.cleaner.core.vault.WrongMasterPasswordException
import com.lucasrennok.cleaner.ui.BaseViewModel
import com.lucasrennok.cleaner.ui.copyText
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class VaultStage { LOADING, CREATE, LOCKED, OPEN }

data class VaultState(
    val stage: VaultStage = VaultStage.LOADING,
    val data: VaultData = VaultData(),
    val busy: Boolean = false,
    val error: String? = null,
    val hasBiometrics: Boolean = false,
    val lastBackupAt: Long = 0,
    val preview: BackupPreview? = null
)

class VaultViewModel(graph: AppGraph) : BaseViewModel(graph) {
    private val vault = graph.vault
    private val mutex = Mutex()
    private val _state = MutableStateFlow(VaultState())
    val state = _state.asStateFlow()

    private var lockTimer: Job? = null
    private var leftAt: Long? = null
    private var graceMillis = 0L

    init {
        use { publish() }
    }

    fun create(password: String) = use { vault.create(password.toCharArray()); publish() }
    fun unlock(password: String) = use { vault.unlock(password.toCharArray()); publish() }

    fun lock() = use { vault.lock(); publish() }

    // Sair da tela ou do app tranca depois do prazo das configurações.

    fun left() {
        if (_state.value.stage != VaultStage.OPEN) return
        val wait = maxOf(TimeUnit.MINUTES.toMillis(graph.settings.current.vaultLockMinutes.toLong()), graceMillis)
        leftAt = SystemClock.elapsedRealtime()
        lockTimer?.cancel()
        if (wait == 0L) {
            lock()
        } else {
            lockTimer = graph.scope.launch {
                delay(wait)
                lock()
            }
        }
    }

    fun returned() {
        lockTimer?.cancel()
        val since = leftAt ?: return
        leftAt = null
        // Com o celular dormindo o timer atrasa; o relógio que conta o sono decide.
        val wait = maxOf(TimeUnit.MINUTES.toMillis(graph.settings.current.vaultLockMinutes.toLong()), graceMillis)
        graceMillis = 0
        if (SystemClock.elapsedRealtime() - since >= wait && _state.value.stage == VaultStage.OPEN) {
            _state.value = VaultState(VaultStage.LOCKED)
            lock()
        }
    }

    /** A câmera e o seletor de arquivos abrem por cima do app; sem uma folga, voltar deles trancaria o cofre. */
    fun goingToPicker() {
        graceMillis = TimeUnit.MINUTES.toMillis(2)
    }

    // Itens

    fun save(item: PasswordItem) = use {
        val valid = VaultCodec.validate(item.copy(updatedAt = System.currentTimeMillis()))
        vault.update { data ->
            val exists = data.passwords.any { it.id == item.id }
            data.copy(passwords = if (exists) data.passwords.map { if (it.id == item.id) valid else it } else data.passwords + valid)
        }
        publish()
    }

    fun deletePassword(id: String) = use { vault.update { data -> data.copy(passwords = data.passwords.filter { it.id != id }) }; publish() }
    fun deleteCode(id: String) = use { vault.update { data -> data.copy(codes = data.codes.filter { it.id != id }) }; publish() }

    fun addCode(spec: OtpSpec) = use { addCodes(listOf(Totp.validate(spec))) }
    fun addFromQr(text: String?) = use { if (text == null) say("Nenhum QR Code encontrado na imagem.") else addCodes(OtpUri.parse(text)) }

    private fun addCodes(specs: List<OtpSpec>) {
        var added = 0
        vault.update { data ->
            val new = specs.distinct().filter { spec -> data.codes.none { it.spec == spec } }
            added = new.size
            data.copy(codes = data.codes + new.map { OtpItem(it) })
        }
        publish()
        say(if (added == 0) "Esse código já estava no cofre." else "${count(added, "código adicionado", "códigos adicionados")}.")
    }

    // Senha mestra e biometria

    fun changePassword(current: String, new: String) = use {
        vault.changePassword(current.toCharArray(), new.toCharArray())
        say("Senha mestra trocada. Backups antigos continuam com a senha antiga.")
        publish()
    }

    fun cipherToEnable(onReady: (Cipher) -> Unit) = use {
        try {
            val cipher = vault.cipherToEnableBiometrics()
            graph.scope.launch(Dispatchers.Main) { onReady(cipher) }
        } catch (_: GeneralSecurityException) {
            say("Cadastre uma digital ou rosto nas configurações do celular antes.")
        }
    }

    fun enableBiometrics(cipher: Cipher) = use { vault.enableBiometrics(cipher); publish() }
    fun disableBiometrics() = use { vault.disableBiometrics(); publish() }

    fun cipherToUnlock(onReady: (Cipher) -> Unit) = use {
        val cipher = vault.cipherToUnlock()
        if (cipher != null) {
            graph.scope.launch(Dispatchers.Main) { onReady(cipher) }
        } else {
            vault.disableBiometrics()
            publish("A biometria do celular mudou. Entre com a senha mestra e ative de novo.")
        }
    }

    fun unlockWithBiometrics(cipher: Cipher) = use { vault.unlockWithBiometrics(cipher); publish() }

    fun biometricError(message: String) = say(message)

    // Backup

    fun backup(password: String, open: () -> OutputStream?) = use {
        val output = open() ?: throw IOException("O destino não pôde ser aberto.")
        output.use { vault.writeBackup(password.toCharArray(), it) }
        say("Backup salvo. Ele só abre com a senha mestra de hoje.")
        publish()
    }

    fun readBackup(password: String, open: () -> InputStream?) = use {
        val input = open() ?: throw IOException("O arquivo não pôde ser aberto.")
        val preview = input.use { vault.readBackup(it, password.toCharArray()) }
        _state.update { it.copy(preview = preview) }
    }

    fun applyBackup() = use {
        val preview = _state.value.preview ?: return@use
        val summary = vault.applyBackup(preview)
        publish()
        val different = if (summary.differentPasswords > 0) " ${summary.differentPasswords} tinham senha diferente e entraram com o nome (do backup)." else ""
        say("${summary.addedPasswords} senhas e ${summary.addedCodes} códigos somados. ${summary.alreadyPresent} já existiam.$different")
    }

    fun dismissPreview() = _state.update { it.copy(preview = null) }
    fun clearError() = _state.update { it.copy(error = null) }

    /** Copia marcado como sensível e limpa depois de 30 segundos. */
    fun copySecret(context: Context, label: String, text: String) {
        val application = context.applicationContext
        application.copyText(label, text, sensitive = true)
        say("$label copiado. Some em 30 segundos.")
        graph.scope.launch {
            delay(TimeUnit.SECONDS.toMillis(30))
            val clipboard = application.getSystemService(ClipboardManager::class.java)
            // Em segundo plano o Android esconde o conteúdo: sem saber, limpa por segurança.
            val current = clipboard.primaryClipDescription?.label
            if (current == null || current == label) clipboard.clearPrimaryClip()
        }
    }

    private fun publish(error: String? = null) {
        val stage = when {
            vault.isOpen -> VaultStage.OPEN
            vault.exists -> VaultStage.LOCKED
            else -> VaultStage.CREATE
        }
        _state.update { VaultState(stage, if (vault.isOpen) vault.data else VaultData(), it.busy, error, vault.hasBiometrics, vault.lastBackupAt) }
    }

    /** O repositório não aceita chamadas simultâneas, e o Argon2id trava a tela se rodar nela. */
    private fun use(block: suspend () -> Unit) {
        graph.scope.launch(Dispatchers.IO) {
            mutex.withLock {
                _state.update { it.copy(busy = true, error = null) }
                try {
                    block()
                } catch (error: WrongMasterPasswordException) {
                    fail(error.message)
                } catch (error: VaultBlockedException) {
                    fail(error.message)
                } catch (error: OtpFormatException) {
                    fail(error.message)
                } catch (error: IOException) {
                    fail(error.message ?: "O cofre não pôde ser gravado.")
                    // Só o tipo do erro: mensagem e conteúdo do cofre nunca vão para o log.
                    graph.errors.record("Falha no cofre.", error.javaClass.name)
                } catch (error: IllegalArgumentException) {
                    fail(error.message)
                } catch (error: GeneralSecurityException) {
                    fail("O Android recusou a chave de segurança. Entre com a senha mestra.")
                    graph.errors.record("Falha no cofre.", error.javaClass.name)
                } finally {
                    _state.update { it.copy(busy = false) }
                }
            }
        }
    }

    private fun fail(message: String?) {
        _state.update { it.copy(error = message) }
        if (_state.value.stage == VaultStage.OPEN && message != null) say(message)
    }

    override fun onCleared() {
        lock()
    }
}
