package com.example.safenotes

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Fingerprint unlock. A key is made inside the phone's secure hardware (Android Keystore) that
 * can only be used right after a strong fingerprint/face check, and it's wiped by Android if a
 * new fingerprint is added. That key encrypts a copy of the vault key. Without your finger, the
 * copy is useless; the password still works as a backup.
 */
object Biometrics {
    private const val ALIAS = "safenotes_fingerprint_key"
    private const val NONCE = 12

    fun available(activity: FragmentActivity): Boolean =
        BiometricManager.from(activity).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun newKey(): SecretKey {
        keyStore().deleteEntry(ALIAS)
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
            .apply {
                if (Build.VERSION.SDK_INT >= 30) {
                    setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                } else {
                    @Suppress("DEPRECATION")
                    setUserAuthenticationValidityDurationSeconds(-1)
                }
            }
            .build()
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(spec)
        return gen.generateKey()
    }

    fun remove() {
        runCatching { keyStore().deleteEntry(ALIAS) }
    }

    private fun prompt(
        activity: FragmentActivity,
        title: String,
        cipher: Cipher,
        onOk: (Cipher) -> Unit,
        onFail: (String?) -> Unit,
    ) {
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setNegativeButtonText("Use password")
            .setAllowedAuthenticators(BIOMETRIC_STRONG)
            .build()
        val bp = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val c = result.cryptoObject?.cipher
                    if (c == null) onFail("Fingerprint didn't unlock the key") else onOk(c)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    val cancelled = errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    onFail(if (cancelled) null else errString.toString())
                }
            },
        )
        bp.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }

    /** Asks for a fingerprint, then returns (via [onDone]) the encrypted copy of [vaultKey] to store. */
    fun enroll(activity: FragmentActivity, vaultKey: ByteArray, onDone: (ByteArray) -> Unit, onFail: (String?) -> Unit) {
        val cipher = try {
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, newKey()) }
        } catch (e: Exception) {
            vaultKey.fill(0)
            onFail("This phone can't make a fingerprint key: ${e.message}")
            return
        }
        prompt(activity, "Turn on fingerprint unlock", cipher, onOk = { c ->
            try {
                val blob = c.iv + c.doFinal(vaultKey)
                onDone(blob)
            } catch (e: Exception) {
                onFail(e.message)
            } finally {
                vaultKey.fill(0)
            }
        }, onFail = { vaultKey.fill(0); onFail(it) })
    }

    /**
     * Asks for a fingerprint and decrypts the vault key. [onInvalid] runs if Android wiped the key
     * (a fingerprint was added or removed): the password is needed once, then turn it back on.
     */
    fun unlock(
        activity: FragmentActivity,
        blob: ByteArray,
        onKey: (ByteArray) -> Unit,
        onFail: (String?) -> Unit,
        onInvalid: () -> Unit,
    ) {
        val cipher = try {
            val key = keyStore().getKey(ALIAS, null) as? SecretKey ?: run { onInvalid(); return }
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob, 0, NONCE))
            }
        } catch (e: KeyPermanentlyInvalidatedException) {
            remove()
            onInvalid()
            return
        } catch (e: Exception) {
            onFail(e.message)
            return
        }
        prompt(activity, "Unlock Safe Notes", cipher, onOk = { c ->
            try {
                onKey(c.doFinal(blob, NONCE, blob.size - NONCE))
            } catch (e: Exception) {
                onFail(e.message)
            }
        }, onFail = onFail)
    }
}
