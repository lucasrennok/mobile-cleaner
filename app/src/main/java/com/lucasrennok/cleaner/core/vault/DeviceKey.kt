package com.lucasrennok.cleaner.core.vault

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Camada extra presa ao aparelho: copiar o arquivo do cofre para outro lugar não serve para nada. */
interface DeviceKey {
    fun protect(data: ByteArray): ByteArray

    @Throws(IOException::class)
    fun reveal(data: ByteArray): ByteArray
}

class KeystoreDeviceKey : DeviceKey {
    override fun protect(data: ByteArray): ByteArray = Cipher.getInstance(TRANSFORMATION).run {
        init(Cipher.ENCRYPT_MODE, KeystoreKeys.getOrCreate(ALIAS))
        iv + doFinal(data)
    }

    override fun reveal(data: ByteArray): ByteArray = try {
        Cipher.getInstance(TRANSFORMATION).run {
            init(Cipher.DECRYPT_MODE, KeystoreKeys.getOrCreate(ALIAS), GCMParameterSpec(128, data, 0, IV))
            doFinal(data, IV, data.size - IV)
        }
    } catch (error: GeneralSecurityException) {
        throw InvalidVaultFileException("Este cofre não abre neste aparelho. Restaure a partir de um backup.")
    } catch (error: IllegalArgumentException) {
        throw InvalidVaultFileException("O arquivo do cofre está incompleto.")
    }

    private companion object {
        const val ALIAS = "cofre-aparelho"
        const val IV = 12
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

/** Guarda a chave do cofre atrás da digital ou do rosto. Cadastrar uma biometria nova invalida a chave. */
class BiometricKey {
    fun cipherToEnable(): Cipher {
        KeystoreKeys.delete(ALIAS)
        return Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, KeystoreKeys.getOrCreate(ALIAS, biometric = true)) }
    }

    /** Null quando a biometria do celular mudou e é preciso usar a senha mestra. */
    fun cipherToUnlock(stored: ByteArray): Cipher? = try {
        KeystoreKeys.find(ALIAS)?.let { key ->
            Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, stored, 0, IV)) }
        }
    } catch (_: KeyPermanentlyInvalidatedException) {
        null
    } catch (_: GeneralSecurityException) {
        null
    }

    fun wrap(cipher: Cipher, key: ByteArray): ByteArray = cipher.iv + cipher.doFinal(key)

    fun unwrap(cipher: Cipher, stored: ByteArray): ByteArray = cipher.doFinal(stored, IV, stored.size - IV)

    fun forget() = KeystoreKeys.delete(ALIAS)

    private companion object {
        const val ALIAS = "cofre-biometria"
        const val IV = 12
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

private object KeystoreKeys {
    private const val PROVIDER = "AndroidKeyStore"

    fun find(alias: String): SecretKey? = store().getKey(alias, null) as? SecretKey

    fun delete(alias: String) = store().deleteEntry(alias)

    fun getOrCreate(alias: String, biometric: Boolean = false): SecretKey = find(alias) ?: KeyGenerator
        .getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        .apply {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setUserAuthenticationRequired(biometric)
                    .apply { if (biometric) setInvalidatedByBiometricEnrollment(true) }
                    .build()
            )
        }
        .generateKey()

    private fun store(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
}
