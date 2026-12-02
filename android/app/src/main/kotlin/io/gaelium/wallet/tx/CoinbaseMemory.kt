package io.gaelium.wallet.tx

import java.io.File
import java.io.IOException

/**
 * Remembers, per txid, whether the transaction is a mining reward
 * (coinbase). That never changes for a txid (the txid is the hash of the
 * transaction itself), so once known it does not need to be fetched again
 * (a miner's refresh used to refetch up to 99 parents).
 *
 * Only [CoinScanner] writes here, and only AFTER the parent check: the parent
 * bytes were received and their recomputed txid equals the txid asked for.
 * Nothing announced by a server without verification is ever stored, and
 * no amount is stored at all.
 */
interface CoinbaseMemory {
    /** True / false if known, null if never verified. */
    fun isCoinbase(txid: String): Boolean?

    /** Called only with a verified answer. */
    fun remember(txid: String, coinbase: Boolean)

    /** Remembers nothing (tests, or no cache available). */
    object None : CoinbaseMemory {
        override fun isCoinbase(txid: String): Boolean? = null
        override fun remember(txid: String, coinbase: Boolean) = Unit
    }
}

/**
 * [CoinbaseMemory] in a file of the app's private CACHE directory: Android
 * may clear it at any time, and clearing it breaks nothing (the parents are
 * simply fetched and verified again). One line per txid: `<txid> c` or
 * `<txid> n`. A line that is not exactly that (damaged file) is ignored.
 */
class FileCoinbaseMemory(
    private val file: File,
    private val maxEntries: Int = MAX_ENTRIES,
) : CoinbaseMemory {

    private val lock = Any()
    private var known: HashMap<String, Boolean>? = null

    override fun isCoinbase(txid: String): Boolean? = synchronized(lock) {
        entries()[txid.lowercase()]
    }

    override fun remember(txid: String, coinbase: Boolean) {
        val id = txid.lowercase()
        if (!TXID.matches(id)) return
        synchronized(lock) {
            val map = entries()
            if (map[id] == coinbase) return
            try {
                if (map.size >= maxEntries) {
                    // Bounded: start over rather than grow without limit.
                    map.clear()
                    file.delete()
                }
                file.parentFile?.mkdirs()
                file.appendText("$id ${if (coinbase) 'c' else 'n'}\n")
                map[id] = coinbase
            } catch (_: IOException) {
                // A cache: failing to write only costs a fetch next time.
            }
        }
    }

    private fun entries(): HashMap<String, Boolean> {
        known?.let { return it }
        val map = HashMap<String, Boolean>()
        try {
            if (file.exists()) {
                file.forEachLine { line ->
                    val m = LINE.matchEntire(line) ?: return@forEachLine
                    if (map.size < maxEntries) map[m.groupValues[1]] = m.groupValues[2] == "c"
                }
            }
        } catch (_: IOException) {
            map.clear()
        }
        known = map
        return map
    }

    companion object {
        const val FILE_NAME = "coinbase-memory.txt"
        const val MAX_ENTRIES = 20_000
        private val TXID = Regex("^[0-9a-f]{64}$")
        private val LINE = Regex("^([0-9a-f]{64}) ([cn])$")
    }
}
