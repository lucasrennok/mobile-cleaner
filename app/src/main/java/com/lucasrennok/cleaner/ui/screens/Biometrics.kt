package com.lucasrennok.cleaner.ui.screens

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import javax.crypto.Cipher

/** Pede a digital ou o rosto e devolve a chave do Keystore liberada por ela. */
fun Context.askBiometrics(title: String, cipher: Cipher, onError: (String) -> Unit, onSuccess: (Cipher) -> Unit) {
    val builder = BiometricPrompt.Builder(this).setTitle(title).setNegativeButton("Usar a senha mestra", mainExecutor) { _, _ -> }
    if (Build.VERSION.SDK_INT >= 30) builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
    builder.build().authenticate(
        BiometricPrompt.CryptoObject(cipher), CancellationSignal(), mainExecutor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                result.cryptoObject?.cipher?.let(onSuccess)
            }

            override fun onAuthenticationError(errorCode: Int, message: CharSequence) {
                val cancelled = errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED || errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                if (!cancelled) onError(message.toString())
            }
        }
    )
}
