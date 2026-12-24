package dev.tessera.app.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-GCM. What is sealed for one [context][seal] can only be opened for the same one.
 * [key] gives the key to use, or a new one when asked to renew a key that no longer works.
 */
class Sealer(private val key: (renew: Boolean) -> SecretKey) {

    fun seal(text: String, context: String): ByteArray =
        try {
            seal(text, context, key(false))
        } catch (_: GeneralSecurityException) {
            // Whatever the broken key had sealed is lost already, so nothing is gained by keeping it.
            seal(text, context, key(true))
        }

    private fun seal(text: String, context: String, key: SecretKey): ByteArray {
        val cipher = Cipher.getInstance(ALGORITHM)
        // The cipher picks a random IV. The Keystore does not accept one from the app.
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(context.toByteArray())
        return cipher.iv + cipher.doFinal(text.toByteArray())
    }

    /** Null when this was sealed with a lost key or for another context, or was changed since. */
    fun open(sealed: ByteArray, context: String): String? {
        if (sealed.size < IV_BYTES) return null
        return try {
            val cipher = Cipher.getInstance(ALGORITHM)
            cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
            cipher.updateAAD(context.toByteArray())
            cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES).decodeToString()
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: ProviderException) {
            null
        }
    }

    private companion object {
        const val ALGORITHM = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

/** A key that never leaves the Android Keystore. It is made on first use. */
object KeystoreKey {
    private const val PROVIDER = "AndroidKeyStore"
    private const val ALIAS = "tessera"

    /** One at a time, or two first uses would each make a key and only one of them would last. */
    @Synchronized
    fun get(renew: Boolean): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        if (!renew) (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        // Not tied to unlocking the phone, because widgets also refresh while it is locked.
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
    }
}
