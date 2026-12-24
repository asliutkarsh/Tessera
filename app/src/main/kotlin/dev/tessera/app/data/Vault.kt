package dev.tessera.app.data

import dev.tessera.core.Secret
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** A saved key without its value, to show in a list. */
data class SecretInfo(val name: String, val host: String)

/**
 * Keys that templates refer to as `{{ secret.name }}`, encrypted with a key that never leaves the Android Keystore.
 * An entry that can no longer be decrypted is treated as missing, so the user is asked for it again.
 */
class Vault(private val dao: SecretDao, private val sealer: Sealer) {
    val secrets: Flow<List<SecretInfo>> = dao.observeAll()
        .map { all -> all.filter { open(it) != null }.map { SecretInfo(it.name, it.host) } }
        .flowOn(Dispatchers.IO)

    suspend fun find(name: String): Secret? = withContext(Dispatchers.IO) {
        dao.get(name)?.let { stored -> open(stored)?.let { Secret(stored.name, stored.host, it) } }
    }

    suspend fun save(secret: Secret) = withContext(Dispatchers.IO) {
        dao.upsert(StoredSecret(secret.name, secret.host, sealer.seal(secret.value, context(secret.name, secret.host))))
    }

    suspend fun delete(name: String) = dao.delete(name)

    private fun open(stored: StoredSecret): String? = sealer.open(stored.sealed, context(stored.name, stored.host))

    /** Covers the host too, so an edited row cannot send a key somewhere else. */
    private fun context(name: String, host: String) = "secret\n$name\n$host"
}
