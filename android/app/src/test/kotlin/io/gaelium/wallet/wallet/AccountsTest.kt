package io.gaelium.wallet.wallet

import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Accounts. One account = one key = one address with a name;
 * at most 20; a key already present is refused; every change asks for the
 * password, rewrites the file atomically and never touches previous.wallet.
 * Keys generated on the fly: no real key.
 */
class AccountsTest {

    @get:Rule val tmp = TemporaryFolder()

    private val params = GaeliumMainNetParams.instance
    private val password = "accounts password"
    private val wrong = "not the password"

    private fun walletFile() = File(tmp.root, "wallets/default.wallet")
    private fun previousFile() = File(tmp.root, "wallets/previous.wallet")

    private fun holderWith(accounts: Int = 1): WalletStateHolder = runBlocking {
        val holder = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        holder.createNew("Main", password.toCharArray())
        if (accounts > 1) {
            // Built directly (each holder operation costs two key derivations).
            val w = WalletRepository(tmp.root).load(password.toCharArray())
            repeat(accounts - 1) { w.generateAndAppendKey() }
            WalletRepository(tmp.root).update(w, password.toCharArray())
            holder.lock()
            holder.unlock(password.toCharArray())
        }
        holder
    }

    private fun unlocked(holder: WalletStateHolder) = (holder.state.value as WalletState.Unlocked).wallet

    private fun reloaded() = WalletRepository(tmp.root).load(password.toCharArray())

    private inline fun <reified E : Throwable> refusedWithoutWriting(block: () -> Unit): E {
        val before = walletFile().readBytes()
        val previousBefore = previousFile().takeIf { it.exists() }?.readBytes()
        val error = try {
            block()
            fail("expected ${E::class.simpleName}")
            throw AssertionError()
        } catch (e: Throwable) {
            if (e !is E) throw e
            e
        }
        assertArrayEquals("the wallet file must be byte for byte the same", before, walletFile().readBytes())
        assertArrayEquals(previousBefore, previousFile().takeIf { it.exists() }?.readBytes())
        return error
    }

    // ---- 1. up to 20 accounts, duplicates refused ----

    @Test
    fun `up to 20 accounts, the 21st is refused and nothing is written`() = runBlocking {
        val holder = holderWith(accounts = 19)
        assertEquals(19, unlocked(holder).accountCount)
        assertEquals(19, holder.addAccount(password.toCharArray())) // the 20th, index 19
        assertEquals(20, reloaded().accountCount)
        val e = refusedWithoutWriting<WalletException.AccountLimitReached> {
            runBlocking { holder.addAccount(password.toCharArray()) }
        }
        assertEquals("A wallet holds at most 20 accounts", e.message)
    }

    @Test
    fun `importing a key that is already an account is refused with a clear error`() = runBlocking {
        val holder = holderWith()
        val wif = GaeliumKeyGenerator.generate(params).privateKeyWif
        assertEquals(1, holder.addAccountFromWif(wif.toCharArray(), password.toCharArray(), "Imported"))
        val e = refusedWithoutWriting<WalletException.DuplicateAccount> {
            runBlocking { holder.addAccountFromWif(wif.toCharArray(), password.toCharArray()) }
        }
        assertEquals("This key is already in the wallet (account 2)", e.message)
        // Account 1's own key too.
        val ownWif = reloaded().keyAt(0).privateKeyWif
        refusedWithoutWriting<WalletException.DuplicateAccount> {
            runBlocking { holder.addAccountFromWif(ownWif.toCharArray(), password.toCharArray()) }
        }
        assertEquals(2, reloaded().accountCount)
    }

    @Test
    fun `import adds an account, the wallet is not replaced`() = runBlocking {
        val holder = holderWith()
        val firstAddress = unlocked(holder).addressOf(0)
        val key = GaeliumKeyGenerator.generate(params)
        holder.addAccountFromWif(key.privateKeyWif.toCharArray(), password.toCharArray(), "Savings")
        val w = reloaded()
        assertEquals(listOf(firstAddress, key.address.toString()), w.allAddresses())
        assertEquals(listOf("Main", "Savings"), (0 until w.accountCount).map { w.accountName(it) })
        assertFalse("an added account never creates previous.wallet", previousFile().exists())
    }

    // ---- 2. wrong password: refused, file identical ----

    @Test
    fun `rename, add and delete with a wrong password are refused, file identical`() {
        val holder = holderWith(accounts = 2)
        refusedWithoutWriting<WalletException.DecryptionFailed> {
            runBlocking { holder.renameAccount(1, "New name", wrong.toCharArray()) }
        }
        refusedWithoutWriting<WalletException.DecryptionFailed> {
            runBlocking { holder.addAccount(wrong.toCharArray()) }
        }
        refusedWithoutWriting<WalletException.DecryptionFailed> {
            runBlocking {
                holder.addAccountFromWif(GaeliumKeyGenerator.generate(params).privateKeyWif.toCharArray(), wrong.toCharArray())
            }
        }
        refusedWithoutWriting<WalletException.DecryptionFailed> {
            runBlocking { holder.deleteAccount(1, wrong.toCharArray()) }
        }
    }

    // ---- 3. the last account ----

    @Test
    fun `deleting the last account is refused`() {
        val holder = holderWith()
        val e = refusedWithoutWriting<WalletException.LastAccount> {
            runBlocking { holder.deleteAccount(0, password.toCharArray()) }
        }
        assertEquals("The last account cannot be deleted", e.message)
    }

    @Test
    fun `rename, add and delete with the right password are stored`() = runBlocking {
        val holder = holderWith(accounts = 3)
        val before = reloaded()
        holder.renameAccount(1, "  Savings  ", password.toCharArray())
        holder.deleteAccount(0, password.toCharArray())
        val w = reloaded()
        assertEquals(listOf(before.addressOf(1), before.addressOf(2)), w.allAddresses())
        assertEquals("Savings", w.accountName(0))
        assertEquals("Savings", w.name) // account 1 carries the wallet name
        assertEquals("Account 3", w.accountName(1))
        assertTrue("the unlocked wallet is the new one", unlocked(holder).allAddresses() == w.allAddresses())
        assertFalse(previousFile().exists())
    }

    @Test
    fun `the wallet held before a change is wiped`() = runBlocking {
        val holder = holderWith()
        val old = unlocked(holder)
        holder.addAccount(password.toCharArray())
        assertTrue(old.isWiped)
        assertEquals(2, unlocked(holder).accountCount)
    }

    // ---- 4. crash during each write ----

    @Test
    fun `a crash during the write of a rename, an add or a delete leaves the old wallet intact`() {
        holderWith(accounts = 2)
        val changes: List<Pair<String, (Wallet) -> Unit>> = listOf(
            "rename" to { w -> w.renameAccount(1, "Renamed") },
            "add" to { w -> w.generateAndAppendKey() },
            "import" to { w -> w.importWifAndAppendKey(GaeliumKeyGenerator.generate(params).privateKeyWif.toCharArray()) },
            "delete" to { w -> w.deleteAccount(1) },
        )
        for ((label, change) in changes) {
            for (step in listOf(StorageFaults.Step.PARTIAL_WRITE, StorageFaults.Step.BEFORE_RENAME)) {
                val bytes = walletFile().readBytes()
                val crashing = WalletRepository(tmp.root, StorageFaults { if (it == step) throw RuntimeException("crash") })
                val w = crashing.load(password.toCharArray())
                change(w)
                try {
                    crashing.update(w, password.toCharArray())
                    fail("$label $step: crash expected")
                } catch (_: RuntimeException) {
                }
                assertArrayEquals("$label $step", bytes, walletFile().readBytes())
                val again = reloaded() // a fresh repository: as after a restart
                assertEquals("$label $step", 2, again.accountCount)
                assertEquals("$label $step", "Account 2", again.accountName(1))
            }
        }
    }

    // ---- storage format ----

    @Test
    fun `a single-account wallet is stored without account names, as before`() {
        holderWith()
        val single = Json.parseToJsonElement(snapshotJson()).jsonObject
        assertEquals(setOf("version", "name", "createdAt", "wifs", "defaultReceiveIndex", "defaultChangeIndex"), single.keys)
    }

    @Test
    fun `two accounts or more store every name`() = runBlocking {
        val holder = holderWith()
        holder.addAccount(password.toCharArray(), "Second")
        val obj = Json.parseToJsonElement(snapshotJson()).jsonObject
        assertTrue(obj.containsKey("accountNames"))
        assertEquals(listOf("Main", "Second"), reloaded().let { w -> (0 until w.accountCount).map { w.accountName(it) } })
    }

    /** The decrypted snapshot JSON of the stored file. */
    private fun snapshotJson(): String {
        val env = io.gaelium.wallet.storage.WalletCrypto.fromJson(walletFile().readText())
        return io.gaelium.wallet.storage.WalletCrypto.decrypt(env, password.toCharArray()).single()
    }
}
