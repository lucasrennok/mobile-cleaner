package com.lucasrennok.cleaner.core.vault

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.CharBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters

class WrongMasterPasswordException : IOException("Senha mestra incorreta, ou o arquivo foi alterado.")
class InvalidVaultFileException(message: String) : IOException(message)

/** Custo do Argon2id. Fica gravado no arquivo para poder subir no futuro sem perder cofres antigos. */
data class KdfCost(val memoryKib: Int = 64 * 1024, val iterations: Int = 3, val parallelism: Int = 1) {
    /** Um arquivo forjado não pode pedir um custo fraco demais nem um que trave o celular. */
    val isAcceptable: Boolean get() = memoryKib in 19 * 1024..256 * 1024 && iterations in 2..10 && parallelism in 1..4
}

enum class Purpose(val id: Int) { DEVICE_VAULT(1), BACKUP(2) }

/**
 * Formato dos arquivos do cofre e dos backups.
 *
 * Uma chave aleatória cifra o conteúdo e a senha mestra protege essa chave (Argon2id + AES-256-GCM).
 * O cabeçalho inteiro entra como dado autenticado: mudar um único byte, trocar a data ou usar um backup
 * no lugar do cofre faz a abertura falhar.
 */
class SealedKey private constructor(private val header: ByteArray, private val key: ByteArray) {

    fun seal(payload: ByteArray, purpose: Purpose, manifest: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).apply {
            write(MAGIC)
            writeByte(VERSION)
            write(header)
            writeByte(purpose.id)
            writeInt(manifest.size)
            write(manifest)
        }
        val authenticated = output.toByteArray()
        val nonce = randomBytes(NONCE)
        output.write(nonce)
        output.write(crypt(Cipher.ENCRYPT_MODE, key, nonce, payload, authenticated))
        return output.toByteArray()
    }

    /** Abre um arquivo que usa esta mesma chave, sem pedir a senha de novo (biometria). */
    fun open(file: ByteArray, purpose: Purpose): Opened {
        val parsed = parse(file, purpose)
        return Opened(this, decryptPayload(parsed, key), parsed.manifest)
    }

    fun rawKey(): ByteArray = key.copyOf()

    fun destroy() = key.fill(0)

    class Opened(val key: SealedKey, val payload: ByteArray, val manifest: ByteArray)

    private class Parsed(
        val header: ByteArray, val cost: KdfCost, val salt: ByteArray, val wrapNonce: ByteArray, val wrappedKey: ByteArray,
        val manifest: ByteArray, val authenticated: ByteArray, val nonce: ByteArray, val ciphertext: ByteArray
    )

    companion object {
        private val MAGIC = "MCVT".toByteArray()
        private const val VERSION = 1
        private const val SALT = 16
        private const val NONCE = 12
        private const val KEY = 32
        private const val TAG = 16
        private const val MAX_MANIFEST = 4096
        const val MAX_FILE = 16 * 1024 * 1024
        private val random = SecureRandom()

        fun create(password: CharArray, cost: KdfCost = KdfCost()): SealedKey = wrap(randomBytes(KEY), password, cost)

        /** Troca a senha mestra mantendo a chave do conteúdo. */
        fun rewrap(current: SealedKey, newPassword: CharArray, cost: KdfCost = KdfCost()): SealedKey =
            wrap(current.rawKey(), newPassword, cost)

        fun unlock(file: ByteArray, password: CharArray, purpose: Purpose): Opened {
            val parsed = parse(file, purpose)
            val wrappingKey = derive(password, parsed.salt, parsed.cost)
            val key = try {
                crypt(Cipher.DECRYPT_MODE, wrappingKey, parsed.wrapNonce, parsed.wrappedKey, costBytes(parsed.cost, parsed.salt))
            } catch (_: GeneralSecurityException) {
                throw WrongMasterPasswordException()
            } finally {
                wrappingKey.fill(0)
            }
            return Opened(SealedKey(parsed.header, key), decryptPayload(parsed, key), parsed.manifest)
        }

        /** Usado pela biometria, que devolve a chave já aberta. */
        fun fromRawKey(file: ByteArray, key: ByteArray, purpose: Purpose): Opened {
            if (key.size != KEY) throw InvalidVaultFileException("Chave inválida.")
            return SealedKey(parse(file, purpose).header, key).open(file, purpose)
        }

        private fun wrap(key: ByteArray, password: CharArray, cost: KdfCost): SealedKey {
            require(cost.isAcceptable) { "Custo do Argon2id fora do permitido." }
            val salt = randomBytes(SALT)
            val nonce = randomBytes(NONCE)
            val wrappingKey = derive(password, salt, cost)
            val wrapped = crypt(Cipher.ENCRYPT_MODE, wrappingKey, nonce, key, costBytes(cost, salt))
            wrappingKey.fill(0)
            return SealedKey(costBytes(cost, salt) + nonce + wrapped, key)
        }

        private fun decryptPayload(parsed: Parsed, key: ByteArray): ByteArray = try {
            crypt(Cipher.DECRYPT_MODE, key, parsed.nonce, parsed.ciphertext, parsed.authenticated)
        } catch (_: GeneralSecurityException) {
            throw InvalidVaultFileException("O arquivo foi alterado ou está corrompido.")
        }

        private fun parse(file: ByteArray, purpose: Purpose): Parsed {
            if (file.size > MAX_FILE) throw InvalidVaultFileException("O arquivo é grande demais.")
            try {
                val input = DataInputStream(ByteArrayInputStream(file))
                if (!input.exactly(MAGIC.size).contentEquals(MAGIC)) throw InvalidVaultFileException("Este arquivo não é do Mobile Cleaner.")
                if (input.readUnsignedByte() != VERSION) throw InvalidVaultFileException("O arquivo é de uma versão mais nova do app.")
                val cost = KdfCost(input.readInt(), input.readInt(), input.readInt())
                if (!cost.isAcceptable) throw InvalidVaultFileException("O arquivo pede uma proteção fora do permitido.")
                val salt = input.exactly(SALT)
                val wrapNonce = input.exactly(NONCE)
                val wrapped = input.exactly(KEY + TAG)
                if (input.readUnsignedByte() != purpose.id) throw InvalidVaultFileException("Este arquivo não serve para isso.")
                val size = input.readInt()
                if (size !in 0..MAX_MANIFEST) throw InvalidVaultFileException("O arquivo está corrompido.")
                val manifest = input.exactly(size)
                val authenticated = file.copyOfRange(0, file.size - input.available())
                val nonce = input.exactly(NONCE)
                return Parsed(costBytes(cost, salt) + wrapNonce + wrapped, cost, salt, wrapNonce, wrapped, manifest, authenticated, nonce, input.exactly(input.available()))
            } catch (_: java.io.EOFException) {
                throw InvalidVaultFileException("O arquivo está incompleto.")
            }
        }

        private fun DataInputStream.exactly(size: Int) = ByteArray(size).also { readFully(it) }

        private fun costBytes(cost: KdfCost, salt: ByteArray): ByteArray = ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).apply {
                writeInt(cost.memoryKib)
                writeInt(cost.iterations)
                writeInt(cost.parallelism)
                write(salt)
            }
        }.toByteArray()

        private fun derive(password: CharArray, salt: ByteArray, cost: KdfCost): ByteArray {
            val encoded = Charsets.UTF_8.encode(CharBuffer.wrap(password))
            val bytes = ByteArray(encoded.remaining()).also { encoded.get(it) }
            encoded.array().fill(0)
            val generator = Argon2BytesGenerator()
            generator.init(
                Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                    .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                    .withMemoryAsKB(cost.memoryKib)
                    .withIterations(cost.iterations)
                    .withParallelism(cost.parallelism)
                    .withSalt(salt)
                    .build()
            )
            return ByteArray(KEY).also {
                generator.generateBytes(bytes, it)
                bytes.fill(0)
            }
        }

        private fun crypt(mode: Int, key: ByteArray, nonce: ByteArray, data: ByteArray, authenticated: ByteArray): ByteArray =
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, nonce))
                updateAAD(authenticated)
                doFinal(data)
            }

        private fun randomBytes(size: Int) = ByteArray(size).also(random::nextBytes)
    }
}
