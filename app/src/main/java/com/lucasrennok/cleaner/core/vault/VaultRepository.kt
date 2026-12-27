package com.lucasrennok.cleaner.core.vault

import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.core.util.AtomicFile
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import javax.crypto.Cipher
import kotlin.math.min

class VaultBlockedException(val waitSeconds: Long) :
    IOException("Muitas tentativas erradas. Tente de novo em $waitSeconds segundos.")

class BackupPreview(val data: VaultData, val manifest: VaultManifest, val sameVault: Boolean)

/**
 * O cofre no aparelho. Fica em arquivo próprio, separado do banco de logs, para que nenhuma consulta ou
 * exportação de relatório chegue perto das senhas. Não é seguro para uso simultâneo: quem chama serializa.
 */
class VaultRepository(
    directory: File,
    private val preferences: SharedPreferences,
    private val deviceKey: DeviceKey,
    private val biometricKey: BiometricKey = BiometricKey(),
    private val cost: KdfCost = KdfCost(),
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val file = AtomicFile(File(directory, "cofre.bin"))
    private val biometricFile = AtomicFile(File(directory, "biometria.bin"))
    private var session: Session? = null

    private class Session(val key: SealedKey, val vaultId: String, var data: VaultData)

    val exists: Boolean get() = file.baseFile.exists()
    val isOpen: Boolean get() = session != null
    val data: VaultData get() = requireSession().data
    val hasBiometrics: Boolean get() = biometricFile.baseFile.exists()

    fun create(password: CharArray) {
        if (exists) throw IOException("Já existe um cofre neste aparelho.")
        val created = Session(SealedKey.create(password, cost), UUID.randomUUID().toString(), VaultData())
        write(created, created.data)
        session = created
        clearFailures()
    }

    fun unlock(password: CharArray) {
        waitSeconds().let { if (it > 0) throw VaultBlockedException(it) }
        val opened = try {
            SealedKey.unlock(readFile(), password, Purpose.DEVICE_VAULT)
        } catch (error: WrongMasterPasswordException) {
            registerFailure()
            throw error
        }
        clearFailures()
        start(opened)
    }

    fun lock() {
        session?.key?.destroy()
        session = null
    }

    fun update(change: (VaultData) -> VaultData) {
        val current = requireSession()
        val changed = change(current.data)
        // Só muda na memória depois de gravar: se o disco falhar, a tela não mente.
        write(current, changed)
        current.data = changed
    }

    /** Confere a senha antes de ações sensíveis, sem fechar o cofre. */
    fun checkPassword(password: CharArray) {
        waitSeconds().let { if (it > 0) throw VaultBlockedException(it) }
        try {
            SealedKey.unlock(readFile(), password, Purpose.DEVICE_VAULT).key.destroy()
            clearFailures()
        } catch (error: WrongMasterPasswordException) {
            registerFailure()
            throw error
        }
    }

    fun changePassword(current: CharArray, new: CharArray) {
        checkPassword(current)
        val old = requireSession()
        val renewed = Session(SealedKey.rewrap(old.key, new, cost), old.vaultId, old.data)
        write(renewed, renewed.data)
        session = renewed
        old.key.destroy()
    }

    // Biometria

    fun cipherToEnableBiometrics(): Cipher = biometricKey.cipherToEnable()

    fun enableBiometrics(cipher: Cipher) {
        val key = requireSession().key.rawKey()
        biometricFile.write(biometricKey.wrap(cipher, key))
        key.fill(0)
    }

    fun disableBiometrics() {
        biometricFile.delete()
        biometricKey.forget()
    }

    fun cipherToUnlock(): Cipher? = biometricKey.cipherToUnlock(biometricFile.readFully())

    fun unlockWithBiometrics(cipher: Cipher) {
        val key = biometricKey.unwrap(cipher, biometricFile.readFully())
        start(SealedKey.fromRawKey(readFile(), key, Purpose.DEVICE_VAULT))
        clearFailures()
    }

    // Backup

    /** O backup leva uma chave nova, protegida só pela senha, para poder ser aberto em outro celular. */
    fun writeBackup(password: CharArray, output: OutputStream) {
        checkPassword(password)
        val current = requireSession()
        val manifest = VaultManifest(current.vaultId, clock(), current.data.passwords.size, current.data.codes.size)
        val key = SealedKey.create(password, cost)
        output.write(key.seal(VaultCodec.encode(current.data), Purpose.BACKUP, VaultCodec.encodeManifest(manifest)))
        output.flush()
        key.destroy()
        preferences.edit { putLong(LAST_BACKUP, manifest.createdAt) }
    }

    /** Só lê e valida. Nada entra no cofre até [applyBackup], depois de o usuário ver a origem e a data. */
    fun readBackup(input: InputStream, password: CharArray): BackupPreview {
        val current = requireSession()
        val opened = SealedKey.unlock(readLimited(input), password, Purpose.BACKUP)
        opened.key.destroy()
        val manifest = VaultCodec.decodeManifest(opened.manifest)
        val data = VaultCodec.decode(opened.payload)
        opened.payload.fill(0)
        if (manifest.passwords != data.passwords.size || manifest.codes != data.codes.size) {
            throw InvalidVaultFileException("A quantidade de itens não confere com o manifesto.")
        }
        return BackupPreview(data, manifest, manifest.vaultId == current.vaultId)
    }

    fun applyBackup(preview: BackupPreview): MergeSummary {
        lateinit var summary: MergeSummary
        update { current -> VaultCodec.merge(current, preview.data).also { summary = it.second }.first }
        return summary
    }

    val lastBackupAt: Long get() = preferences.getLong(LAST_BACKUP, 0)

    fun waitSeconds(): Long {
        val remaining = preferences.getLong(BLOCKED_UNTIL, 0) - clock()
        // Um limite evita que mexer no relógio do celular deixe o cofre bloqueado por anos.
        return if (remaining <= 0) 0 else min((remaining + 999) / 1000, MAX_WAIT_SECONDS)
    }

    private fun registerFailure() {
        val failures = preferences.getInt(FAILURES, 0) + 1
        val wait = if (failures < FREE_ATTEMPTS) 0 else min(30L shl min(failures - FREE_ATTEMPTS, 10), MAX_WAIT_SECONDS)
        preferences.edit(commit = true) {
            putInt(FAILURES, failures)
            putLong(BLOCKED_UNTIL, if (wait == 0L) 0 else clock() + wait * 1000)
        }
    }

    private fun clearFailures() = preferences.edit { remove(FAILURES).remove(BLOCKED_UNTIL) }

    private fun start(opened: SealedKey.Opened) {
        val manifest = VaultCodec.decodeManifest(opened.manifest)
        session = Session(opened.key, manifest.vaultId, VaultCodec.decode(opened.payload))
        opened.payload.fill(0)
    }

    private fun write(target: Session, data: VaultData) {
        val manifest = VaultManifest(target.vaultId, clock(), data.passwords.size, data.codes.size)
        val sealed = target.key.seal(VaultCodec.encode(data), Purpose.DEVICE_VAULT, VaultCodec.encodeManifest(manifest))
        file.write(deviceKey.protect(sealed))
    }

    private fun readFile(): ByteArray = deviceKey.reveal(file.readFully())

    private fun requireSession(): Session = session ?: throw IOException("O cofre está trancado.")

    private fun readLimited(input: InputStream): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val size = input.read(buffer)
            if (size < 0) return output.toByteArray()
            output.write(buffer, 0, size)
            if (output.size() > SealedKey.MAX_FILE) throw InvalidVaultFileException("O arquivo é grande demais.")
        }
    }

    private fun AtomicFile.write(bytes: ByteArray) {
        val stream = startWrite()
        try {
            stream.write(bytes)
            finishWrite(stream)
        } catch (error: IOException) {
            failWrite(stream)
            throw error
        }
    }

    private companion object {
        const val FAILURES = "vault_failures"
        const val BLOCKED_UNTIL = "vault_blocked_until"
        const val LAST_BACKUP = "vault_last_backup"
        const val FREE_ATTEMPTS = 5
        const val MAX_WAIT_SECONDS = 3600L
    }
}
