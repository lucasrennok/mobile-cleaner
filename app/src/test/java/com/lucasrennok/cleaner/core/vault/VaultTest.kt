package com.lucasrennok.cleaner.core.vault

import com.lucasrennok.cleaner.FakeDeviceKey
import com.lucasrennok.cleaner.FakePreferences
import com.lucasrennok.cleaner.TEST_COST
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VaultTest {
    @get:Rule val folder = TemporaryFolder()
    private val password = "frase com quatro palavras"
    private val preferences = HashMap<String, FakePreferences>()
    private var now = 1_800_000_000_000L
    private val item = PasswordItem("Banco", "ana", "s3gr3d0-visivel", "https://banco.exemplo", "nota")
    private val code = OtpItem(OtpSpec("Site", "ana", "JBSWY3DPEHPK3PXP"))

    private fun repository(name: String = "a"): VaultRepository {
        val directory = File(folder.root, name).apply { mkdirs() }
        return VaultRepository(directory, preferences.getOrPut(name) { FakePreferences() }, FakeDeviceKey(), cost = TEST_COST, clock = { now })
    }

    private fun filled(name: String = "a", secret: String = password) = repository(name).apply {
        create(secret.toCharArray())
        update { VaultData(listOf(item), listOf(code)) }
    }

    private fun VaultRepository.backup(secret: String = password) = ByteArrayOutputStream().also { writeBackup(secret.toCharArray(), it) }.toByteArray()
    private fun VaultRepository.read(bytes: ByteArray, secret: String = password) = readBackup(ByteArrayInputStream(bytes), secret.toCharArray())

    @Test fun `o conteudo volta com a senha certa e nao aparece no arquivo`() {
        filled().lock()
        val reopened = repository()
        assertThrows(IOException::class.java) { reopened.data }
        assertThrows(WrongMasterPasswordException::class.java) { reopened.unlock("errada".toCharArray()) }
        reopened.unlock(password.toCharArray())
        assertEquals(VaultData(listOf(item), listOf(code)), reopened.data)
        val raw = FakeDeviceKey().reveal(File(folder.root, "a/cofre.bin").readBytes())
        assertFalse(String(raw, Charsets.ISO_8859_1).contains("s3gr3d0"))
        assertFalse(String(raw, Charsets.ISO_8859_1).contains("Banco"))
    }

    @Test fun `erros seguidos fazem esperar cada vez mais`() {
        filled().lock()
        val vault = repository()
        repeat(4) { assertThrows(WrongMasterPasswordException::class.java) { vault.unlock("x".toCharArray()) } }
        assertEquals(0, vault.waitSeconds())
        assertThrows(WrongMasterPasswordException::class.java) { vault.unlock("x".toCharArray()) }
        assertEquals(30, vault.waitSeconds())
        assertThrows(VaultBlockedException::class.java) { vault.unlock(password.toCharArray()) }
        // Reabrir o app não zera a espera.
        assertEquals(30, repository().waitSeconds())
        now += 31_000
        assertThrows(WrongMasterPasswordException::class.java) { vault.unlock("x".toCharArray()) }
        assertEquals(60, vault.waitSeconds())
        now += 61_000
        vault.unlock(password.toCharArray())
        assertEquals(0, vault.waitSeconds())
    }

    @Test fun `trocar a senha mestra`() {
        val vault = filled()
        assertThrows(WrongMasterPasswordException::class.java) { vault.changePassword("errada".toCharArray(), "outra frase bem longa".toCharArray()) }
        vault.changePassword(password.toCharArray(), "outra frase bem longa".toCharArray())
        assertEquals(listOf(item), vault.data.passwords)
        vault.lock()
        assertThrows(WrongMasterPasswordException::class.java) { repository().unlock(password.toCharArray()) }
        repository().unlock("outra frase bem longa".toCharArray())
    }

    @Test fun `backup abre em outro aparelho e avisa que veio de outro cofre`() {
        val bytes = filled("a").backup()
        val other = repository("b").apply { create("senha do outro aparelho".toCharArray()) }
        val preview = other.read(bytes)
        assertFalse(preview.sameVault)
        assertEquals(1, preview.manifest.passwords)
        assertTrue(other.data.passwords.isEmpty())
        val summary = other.applyBackup(preview)
        assertEquals(MergeSummary(1, 1, 0, 0), summary)
        assertEquals("s3gr3d0-visivel", other.data.passwords.single().password)
    }

    @Test fun `mudar qualquer byte do backup faz ele ser recusado`() {
        val vault = filled()
        val bytes = vault.backup()
        // Cada tentativa que chega ao Argon2 custa caro; os campos do cabeçalho e uma amostra do resto cobrem o formato.
        val positions = (0 until 17) + (17 until bytes.size step 23) + (bytes.size - 1)
        positions.forEach { position ->
            val forged = bytes.copyOf().also { it[position] = (it[position].toInt() xor 1).toByte() }
            assertThrows("byte $position", IOException::class.java) { vault.read(forged) }
        }
        listOf(0, 10, 100, bytes.size - 1).forEach { size -> assertThrows(IOException::class.java) { vault.read(bytes.copyOf(size)) } }
        assertEquals(VaultData(listOf(item), listOf(code)), vault.data)
    }

    @Test fun `backup forjado por outra pessoa nao abre com a minha senha`() {
        val forged = filled("invasor", "senha do invasor aqui").let { it.backup("senha do invasor aqui") }
        assertThrows(WrongMasterPasswordException::class.java) { filled("vitima").read(forged) }
    }

    @Test fun `o arquivo do cofre nao passa por backup`() {
        val vault = filled()
        val raw = FakeDeviceKey().reveal(File(folder.root, "a/cofre.bin").readBytes())
        assertThrows(InvalidVaultFileException::class.java) { vault.read(raw) }
    }

    @Test fun `custo absurdo no cabecalho e recusado antes de gastar memoria`() {
        val vault = filled()
        val bytes = vault.backup()
        listOf(Int.MAX_VALUE, 1, -1).forEach { memory ->
            val forged = bytes.copyOf().also { ByteBuffer.wrap(it).putInt(5, memory) }
            assertThrows(InvalidVaultFileException::class.java) { vault.read(forged) }
        }
    }

    @Test fun `itens invalidos dentro de um backup legitimo sao recusados`() {
        val valid = String(VaultCodec.encode(VaultData(listOf(item), listOf(code))))
        listOf(
            valid.replace("JBSWY3DPEHPK3PXP", "'; DROP TABLE x"), valid.replace("\"digits\":6", "\"digits\":99"), valid.replace("\"SHA1\"", "\"MD5\""),
            valid.replace("Banco", ""), valid.replace("Banco", "x".repeat(300)), valid.replace(item.id, "../../x"), "[]", "{}", "lixo"
        ).forEach { assertThrows(it.take(40), InvalidVaultFileException::class.java) { VaultCodec.decode(it.toByteArray()) } }
    }

    @Test fun `somar um backup nunca troca o que ja existe`() {
        val current = VaultData(listOf(item), listOf(code))
        val incoming = VaultData(listOf(item.copy(id = java.util.UUID.randomUUID().toString()), item.copy(password = "trocada")), listOf(code))
        val (merged, summary) = VaultCodec.merge(current, incoming)
        assertEquals(item, merged.passwords.first())
        assertEquals("Banco (do backup)", merged.passwords.last().title)
        assertEquals(MergeSummary(1, 0, 2, 1), summary)
        // Repetir o mesmo backup não pode ir enchendo o cofre.
        assertEquals(2, VaultCodec.merge(current, VaultData(listOf(item))).first.let { VaultCodec.merge(it, VaultData(listOf(item.copy(password = "nova")))).first.passwords.size })
    }

    @Test fun `chave aberta pela biometria le o mesmo cofre`() {
        val created = SealedKey.create(password.toCharArray(), TEST_COST)
        val file = created.seal("oi".toByteArray(), Purpose.DEVICE_VAULT, ByteArray(0))
        assertArrayEquals("oi".toByteArray(), SealedKey.fromRawKey(file, created.rawKey(), Purpose.DEVICE_VAULT).payload)
        assertThrows(InvalidVaultFileException::class.java) { SealedKey.fromRawKey(file, ByteArray(32), Purpose.DEVICE_VAULT) }
    }

    @Test fun `senhas geradas e senha mestra`() {
        val generated = List(50) { PasswordGenerator.generate() }
        assertEquals(50, generated.toSet().size)
        assertTrue(generated.all { text -> text.length == 20 && text.any { it.isDigit() } && text.any { it.isUpperCase() } && text.any { !it.isLetterOrDigit() } })
        assertNull(PasswordGenerator.masterProblem(password))
        listOf("curta", "aaaaaaaaaaaa", "minhasenha123", "482915730264").forEach { assertTrue(it, PasswordGenerator.masterProblem(it) != null) }
    }
}
