package io.gaelium.wallet.notify

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID

/** An account as the payment watch sees it: a PUBLIC address and its name. Nothing else. */
data class AccountRef(val address: String, val name: String)

/** A txid already handled for an address, with the last height seen (<= 0: mempool). */
@Serializable
data class SeenTx(val txid: String, val height: Long)

/** One watched address and its tracking state. */
@Serializable
data class WatchedAddress(
    val address: String,
    val name: String,
    /** Id of this address's starting point: a new one each time it enters the list. */
    val token: String,
    /** True until a pass has taken the existing history as the starting point. */
    val needsStart: Boolean = true,
    /** Last Electrum status fully handled, or null. */
    val status: String? = null,
    /** Every confirmed transaction at or below this height is old. */
    val floor: Long = -1,
    /** Transactions above [floor] or in the mempool already handled, oldest first. */
    val seen: List<SeenTx> = emptyList(),
)

@Serializable
internal data class WatchFile(
    val version: Int = VERSION,
    val enabled: Boolean = false,
    val accounts: List<WatchedAddress> = emptyList(),
    /** Txids the app broadcast itself, oldest first. */
    val sent: List<String> = emptyList(),
) {
    companion object {
        const val VERSION = 1
    }
}

/** Records the txid of a transaction the app is about to broadcast. */
fun interface SentTxidRecorder {
    fun record(txid: String)

    object None : SentTxidRecorder {
        override fun record(txid: String) = Unit
    }
}

/** True if [txid] is a transaction the app broadcast itself: never notified. */
internal fun sentByApp(sent: Collection<String>, txid: String): Boolean = txid in sent

/**
 * What the payment notifications keep outside the encrypted wallet file
 * and NOTHING else: whether the option is on, the PUBLIC
 * addresses of the accounts, their names, and the tracking state (status,
 * height floor, txids seen, txids sent by the app), each bounded.
 *
 * Never a key, never a WIF, never the wallet file: this class only ever
 * receives [AccountRef]s. It lives in `filesDir/payment-watch/`, outside
 * `wallets/`, so it is not part of the phone-to-phone transfer.
 * Turning the option off deletes the whole directory.
 *
 * The worker and the screens run in the same process: every read and
 * write holds [LOCK]. Writes are atomic (temporary file, sync, rename).
 */
class PaymentWatchStore(filesDir: File) {

    val directory: File = File(filesDir, DIR_NAME)
    private val file = File(directory, FILE_NAME)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun isEnabled(): Boolean = synchronized(LOCK) { read().enabled }

    fun accounts(): List<WatchedAddress> = synchronized(LOCK) { read().accounts }

    fun sentTxids(): List<String> = synchronized(LOCK) { read().sent }

    /** Turns the option on for [accounts]: each takes its history as the starting point. */
    fun enable(accounts: List<AccountRef>) = synchronized(LOCK) {
        write(WatchFile(enabled = true, accounts = fresh(accounts)))
    }

    /** Turns the option off: addresses and state are erased. */
    fun disable() = synchronized(LOCK) {
        directory.listFiles()?.forEach { it.delete() }
        directory.delete()
        Unit
    }

    /**
     * The accounts of the unlocked wallet (add, rename, delete, unlock).
     * Kept addresses keep their state (a rename only changes the name); a
     * new address gets a new starting point; a removed one is dropped.
     * Does nothing if the option is off.
     */
    fun syncAccounts(accounts: List<AccountRef>) = synchronized(LOCK) {
        val current = read()
        if (!current.enabled) return@synchronized
        val byAddress = current.accounts.associateBy { it.address }
        val next = accounts.distinctBy { it.address }.take(MAX_ACCOUNTS).map { ref ->
            byAddress[ref.address]?.copy(name = ref.name) ?: newEntry(ref)
        }
        if (next != current.accounts) write(current.copy(accounts = next))
    }

    /**
     * Wallet replaced, restored or swapped: the list and the sent txids are
     * erased. The option stays on; the list is rebuilt at the next unlock.
     */
    fun clearAccounts() = synchronized(LOCK) {
        val current = read()
        if (!current.enabled) return@synchronized
        write(current.copy(accounts = emptyList(), sent = emptyList()))
    }

    /** Remembers a txid broadcast by the app, only if the option is on. */
    fun recordSent(txid: String) = synchronized(LOCK) {
        val id = txid.lowercase()
        if (!TXID.matches(id)) return@synchronized
        val current = read()
        if (!current.enabled || id in current.sent) return@synchronized
        write(current.copy(sent = (current.sent + id).takeLast(MAX_SENT)))
    }

    internal fun snapshot(): WatchFile = synchronized(LOCK) { read() }

    /**
     * Stores the result of a pass for one address and returns the payments
     * to show. Applied only if the option is still on and the address is
     * still in the list with the SAME starting point: an address removed,
     * a list erased or an option turned off during the pass comes back to
     * life with nothing, and nothing is shown for it. Payments whose txid
     * was recorded as sent in the meantime are dropped.
     */
    internal fun commit(updated: WatchedAddress, payments: List<ReceivedPayment>): List<ReceivedPayment> =
        synchronized(LOCK) {
            val current = read()
            if (!current.enabled) return@synchronized emptyList()
            val index = current.accounts.indexOfFirst { it.address == updated.address && it.token == updated.token }
            if (index < 0) return@synchronized emptyList()
            val kept = current.accounts[index]
            val next = current.accounts.toMutableList()
            next[index] = updated.copy(name = kept.name)
            write(current.copy(accounts = next))
            payments
                .filter { !sentByApp(current.sent, it.txid) }
                .map { it.copy(accountName = kept.name) }
        }

    private fun fresh(accounts: List<AccountRef>): List<WatchedAddress> =
        accounts.distinctBy { it.address }.take(MAX_ACCOUNTS).map { newEntry(it) }

    private fun newEntry(ref: AccountRef) =
        WatchedAddress(address = ref.address, name = ref.name, token = UUID.randomUUID().toString())

    /** The stored state; a missing file is "off", a damaged one is erased (off). */
    private fun read(): WatchFile {
        if (!file.isFile) return WatchFile()
        return try {
            if (file.length() > MAX_FILE_BYTES) throw IOException("too large")
            val decoded = json.decodeFromString(WatchFile.serializer(), file.readText(Charsets.UTF_8))
            if (decoded.version != WatchFile.VERSION) throw IOException("version")
            decoded
        } catch (_: Exception) {
            disable()
            WatchFile()
        }
    }

    private fun write(state: WatchFile) {
        directory.mkdirs()
        val tmp = File(directory, "$FILE_NAME.tmp")
        tmp.outputStream().use { out ->
            out.write(json.encodeToString(WatchFile.serializer(), state).toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IOException("Could not store the payment notification state")
        }
    }

    companion object {
        const val DIR_NAME = "payment-watch"
        const val FILE_NAME = "state.json"

        /** Same limit as the wallet. */
        const val MAX_ACCOUNTS = 20
        const val MAX_SEEN_PER_ADDRESS = 1_000
        const val MAX_SENT = 500
        const val MAX_FILE_BYTES = 1L shl 20

        internal val TXID = Regex("^[0-9a-f]{64}$")

        /** One lock for the whole process (worker and screens). */
        private val LOCK = Any()
    }
}
