package dev.tessera.app

import androidx.room.Room
import dev.tessera.app.data.AiAccounts
import dev.tessera.app.data.AppSettings
import dev.tessera.app.data.KeystoreKey
import dev.tessera.app.data.Sealer
import dev.tessera.app.data.SecretInfo
import dev.tessera.app.data.TesseraDatabase
import dev.tessera.app.data.Vault
import dev.tessera.core.Secret
import dev.tessera.core.ai.AiConnection
import dev.tessera.core.ai.AiProvider
import dev.tessera.core.ai.ChatGptSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.security.InvalidKeyException
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
class VaultTest {
    private val context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, TesseraDatabase::class.java).build()
    private val preferences = context.getSharedPreferences("test", 0)
    private var key: SecretKey = key(1)
    private val sealer = Sealer { key }
    private val vault = Vault(db.secrets(), sealer)
    private val accounts = AiAccounts(db.accounts(), sealer, preferences)
    private val secret = Secret("github", "api.github.com", "ghp_token")
    private val gemini = AiConnection(AiProvider.GEMINI, "gemini-key", "flash")
    private val azure = AiConnection(AiProvider.AZURE, "azure-key", "gpt", "https://mine.example")

    private fun key(seed: Byte) = SecretKeySpec(ByteArray(32) { seed }, "AES")

    @After fun close() = db.close()

    @Test fun `a saved key can be read, listed, replaced and deleted`() = runBlocking {
        vault.save(secret)
        assertEquals(secret, vault.find("github"))
        assertEquals(listOf(SecretInfo("github", "api.github.com")), vault.secrets.first())
        vault.save(secret.copy(host = "example.com", value = "other"))
        assertEquals("other", vault.find("github")!!.value)
        assertEquals(listOf(SecretInfo("github", "example.com")), vault.secrets.first())
        vault.delete("github")
        assertNull(vault.find("github"))
    }

    @Test fun `the database never holds the text of a key, nor the same bytes twice`() = runBlocking {
        vault.save(secret)
        val first = db.secrets().get("github")!!.sealed
        vault.save(secret)
        val second = db.secrets().get("github")!!.sealed
        assertFalse("ghp_token" in first.decodeToString())
        assertFalse(first.contentEquals(second))
        assertFalse("The random IVs differ", first.take(12) == second.take(12))
    }

    @Test fun `a row that was pointed at another host or name is not readable`() = runBlocking {
        vault.save(secret)
        db.openHelper.writableDatabase.execSQL("UPDATE secrets SET host = 'evil.example'")
        assertNull(vault.find("github"))
        assertTrue(vault.secrets.first().isEmpty())

        vault.save(secret)
        db.openHelper.writableDatabase.execSQL("UPDATE secrets SET name = 'other'")
        assertNull(vault.find("other"))

        accounts.save(azure)
        db.openHelper.writableDatabase.execSQL("UPDATE ai_accounts SET endpoint = 'https://evil.example'")
        assertNull(accounts.connection())
    }

    @Test fun `after the key is lost, entries are missing and can be saved again`() = runBlocking {
        vault.save(secret)
        accounts.save(gemini)
        key = key(2)
        assertNull(vault.find("github"))
        assertTrue(vault.secrets.first().isEmpty())
        assertNull(accounts.connection())
        assertNull(accounts.settings.first().current)
        vault.save(secret)
        accounts.save(gemini)
        assertEquals(secret, vault.find("github"))
        assertEquals("gemini-key", accounts.connection()!!.credential)
    }

    @Test fun `a key that stopped working is renewed when something is saved`() = runBlocking {
        var broken = true
        val vault = Vault(db.secrets(), Sealer { renew ->
            if (renew) broken = false
            if (broken) throw InvalidKeyException() else key
        })
        assertNull(vault.find("github"))
        vault.save(secret)
        assertEquals(secret, vault.find("github"))
    }

    @Test fun `the Keystore key is made once and again only when it is gone`() {
        FakeKeystore.install()
        val sealer = Sealer(KeystoreKey::get)
        val sealed = sealer.seal("text", "a")
        assertEquals("text", sealer.open(sealed, "a"))
        assertNull(sealer.open(sealed, "b"))
        FakeKeystore.keys.clear()
        assertNull(sealer.open(sealed, "a"))
        assertEquals("text", sealer.open(sealer.seal("text", "a"), "a"))
    }

    @Test fun `the provider added or chosen last is the one in use`() = runBlocking {
        assertNull(accounts.connection())
        assertNull(accounts.settings.first().current)
        accounts.save(gemini)
        accounts.save(azure)
        assertEquals(azure, accounts.connection())
        accounts.select(AiProvider.GEMINI)
        assertEquals(gemini, accounts.connection())
        assertEquals(azure, accounts.connection(AiProvider.AZURE))
        accounts.setModel(AiProvider.GEMINI, "pro")
        accounts.saveCredential(AiProvider.GEMINI, "new-key")
        assertEquals(gemini.copy(credential = "new-key", model = "pro"), accounts.connection())
        assertEquals(AiProvider.GEMINI, accounts.settings.first().selected)
        assertEquals(setOf("pro", "gpt"), accounts.settings.first().accounts.map { it.model }.toSet())
        accounts.remove(AiProvider.GEMINI)
        assertNull(accounts.connection(AiProvider.GEMINI))
        assertEquals(azure, accounts.connection())
        accounts.saveCredential(AiProvider.GEMINI, "too late")
        assertNull("A removed provider stays removed", accounts.connection(AiProvider.GEMINI))
    }

    @Test fun `only a ChatGPT plan is labelled with who signed in`() = runBlocking {
        accounts.save(gemini)
        accounts.save(AiConnection(AiProvider.CHATGPT, ChatGptSession("ada@example.com").encode(), "gpt"))
        val labels = accounts.settings.first().accounts.associate { it.provider to it.label }
        assertEquals(mapOf(AiProvider.GEMINI to null, AiProvider.CHATGPT to "ada@example.com"), labels)
    }

    @Test fun `AI credentials are out of reach of templates`() = runBlocking {
        accounts.save(gemini)
        assertTrue(vault.secrets.first().isEmpty())
        AiProvider.entries.forEach { assertNull(vault.find(it.name)); assertNull(vault.find(it.name.lowercase())) }
    }

    @Test fun `the installation id and the gallery address are kept`() = runBlocking {
        val id = accounts.hostId()
        assertTrue(id, id.matches(Regex("urn:uuid:[0-9a-f-]{36}")))
        assertEquals(id, AiAccounts(db.accounts(), sealer, preferences).hostId())
        AppSettings(preferences).setGalleryUrl(" https://example.com/index.json ")
        assertEquals("https://example.com/index.json", AppSettings(preferences).galleryUrl.value)
    }
}
