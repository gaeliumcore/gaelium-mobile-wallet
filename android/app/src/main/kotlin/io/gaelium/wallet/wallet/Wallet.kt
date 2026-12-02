package io.gaelium.wallet.wallet

import io.gaelium.wallet.keys.GaeliumKey
import io.gaelium.wallet.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import kotlinx.serialization.Serializable
import org.bitcoinj.core.NetworkParameters

/**
 * User-owned wallet: a list of ACCOUNTS. One account = one
 * independent Gaelium key = one address, with a name the user can change.
 *
 * Design intentionally simple to match the Gaelium desktop wallet model:
 * no HD derivation, no BIP39 mnemonic. Each key is an independent
 * secp256k1 keypair. Adding an account means generating a new key or
 * importing one via WIF. At most [MAX_KEYS] accounts (the file bound).
 *
 * The name of account 1 is the wallet's name ([name]), so a wallet with a
 * single account is stored exactly as in version 1.0.0.
 *
 * The wallet is serialized to a versioned JSON blob (WalletSnapshot) which
 * is then encrypted by WalletCrypto before hitting disk. This class holds
 * only the in-memory representation.
 *
 * Not stored:
 *  - the NetworkParameters (implied by the platform, always GaeliumMainNet)
 *  - the balance (queried on demand from ElectrumX)
 *  - the ACTIVE account (an index kept in the app preferences)
 *
 * Stored:
 *  - name, createdAt, list of WIF strings, receive/change indexes, and the
 *    account names when there are two accounts or more
 */
class Wallet private constructor(
    accountNames: List<String>,
    val createdAt: Long,
    private val keys: MutableList<GaeliumKey>,
    var defaultReceiveIndex: Int,
    var defaultChangeIndex: Int,
    val params: NetworkParameters,
) {

    private val names: MutableList<String> = accountNames.toMutableList()

    /**
     * Public addresses, kept apart from the keys so that they stay readable
     * after [wipe] (a screen that is being torn down may still read one).
     */
    private val addresses: MutableList<String> = keys.map { it.address.toString() }.toMutableList()

    init {
        require(names.size == keys.size) { "One name per account" }
    }

    @Volatile
    private var wiped = false

    /** The wallet's name, which is also the name of account 1. */
    val name: String get() = names[0]

    /** Number of accounts (one key each). Stays readable after [wipe]. */
    val accountCount: Int get() = addresses.size

    /** Total number of keys held by this wallet (0 once wiped). */
    val keyCount: Int get() = keys.size

    /** True once [wipe] ran: the keys are gone, nothing can be signed. */
    val isWiped: Boolean get() = wiped

    /**
     * Return the key of account [index] or throw if out of range.
     * @throws IllegalStateException once the wallet was wiped (locked)
     */
    fun keyAt(index: Int): GaeliumKey {
        check(!wiped) { "Wallet is locked" }
        return keys[index]
    }

    /** The address of account [index]. */
    fun addressOf(index: Int): String = addresses[index]

    /** The name of account [index]. */
    fun accountName(index: Int): String = names[index]

    /** Convenience: the currently designated receive address. */
    val defaultReceiveAddress: String
        get() = addresses[defaultReceiveIndex]

    /**
     * The first "Account N" (N from 2) that no account is called yet, case
     * and surrounding spaces ignored: the name offered when adding an
     * account, and the one given if the name is left blank.
     */
    fun firstFreeAccountName(): String {
        val taken = names.map { it.trim().lowercase() }.toSet()
        var n = 2
        while (defaultAccountName(n).lowercase() in taken) n++
        return defaultAccountName(n)
    }

    /** All addresses the wallet knows about, in order. */
    fun allAddresses(): List<String> = addresses.toList()

    /**
     * Drop every reference to the private keys (called on lock). After
     * this, [keyAt] and [toSnapshot] throw, so a screen that still holds
     * this object can no longer sign.
     *
     * Limit: bitcoinj's ECKey keeps the private key in an immutable
     * BigInteger that cannot be overwritten. Wiping releases the
     * references; the memory is reclaimed by the garbage collector when it
     * runs, without being zeroed.
     */
    fun wipe() {
        wiped = true
        keys.clear()
    }

    /**
     * Add an account with a freshly generated key. Returns its index.
     * @throws WalletException.AccountLimitReached at [MAX_KEYS] accounts
     */
    fun generateAndAppendKey(name: String? = null): Int =
        append(GaeliumKeyGenerator.generate(params), name)

    /**
     * Add an account from a WIF-encoded private key. Returns its index.
     * @throws IllegalArgumentException if the WIF is not valid for the network
     * @throws WalletException.DuplicateAccount if this key is already an account
     * @throws WalletException.AccountLimitReached at [MAX_KEYS] accounts
     */
    fun importWifAndAppendKey(wif: CharArray, name: String? = null): Int {
        checkRoomForKey()
        return append(GaeliumKeyGenerator.fromWif(wif, params), name)
    }

    private fun append(key: GaeliumKey, name: String?): Int {
        checkRoomForKey()
        val address = key.address.toString()
        if (address in addresses) throw WalletException.DuplicateAccount(addresses.indexOf(address))
        keys.add(key)
        addresses.add(address)
        names.add(validName(name ?: firstFreeAccountName()))
        return keys.size - 1
    }

    /** Rename account [index]. Renaming account 1 renames the wallet. */
    fun renameAccount(index: Int, newName: String) {
        check(!wiped) { "Wallet is locked" }
        require(index in names.indices) { "No account $index" }
        names[index] = validName(newName)
    }

    /**
     * Remove account [index].
     * @throws WalletException.LastAccount if it is the only account
     */
    fun deleteAccount(index: Int) {
        check(!wiped) { "Wallet is locked" }
        require(index in keys.indices) { "No account $index" }
        if (keys.size == 1) throw WalletException.LastAccount()
        keys.removeAt(index)
        addresses.removeAt(index)
        names.removeAt(index)
        defaultReceiveIndex = shiftAfterRemoval(defaultReceiveIndex, index)
        defaultChangeIndex = shiftAfterRemoval(defaultChangeIndex, index)
    }

    private fun shiftAfterRemoval(i: Int, removed: Int): Int = when {
        i == removed -> 0
        i > removed -> i - 1
        else -> i
    }

    /** A wallet saved with more than [MAX_KEYS] keys could not be opened again. */
    private fun checkRoomForKey() {
        check(!wiped) { "Wallet is locked" }
        if (keys.size >= MAX_KEYS) throw WalletException.AccountLimitReached(MAX_KEYS)
    }

    /**
     * Serialize this wallet to a WalletSnapshot for on-disk storage.
     * The account names are written only when there are two accounts or
     * more: a single-account wallet is stored exactly as in version 1.0.0.
     */
    fun toSnapshot(): WalletSnapshot = check(!wiped) { "Wallet is locked" }.let { WalletSnapshot(
        version = SCHEMA_VERSION,
        name = name,
        createdAt = createdAt,
        wifs = keys.map { it.privateKeyWif },
        defaultReceiveIndex = defaultReceiveIndex,
        defaultChangeIndex = defaultChangeIndex,
        accountNames = if (names.size >= 2) names.toList() else null,
    ) }

    companion object {
        const val SCHEMA_VERSION = 1

        /**
         * Most keys a wallet file may hold: the accounts limit. A file
         * with more is refused as corrupted when opened.
         */
        const val MAX_KEYS = 20

        /** Longest account name kept. */
        const val MAX_NAME_LENGTH = 64

        /** "Account 2", "Account 3"... for an account added without a name. */
        fun defaultAccountName(position: Int): String = "Account $position"

        private fun validName(raw: String): String {
            val trimmed = raw.trim()
            require(trimmed.isNotEmpty()) { "Account name must not be blank" }
            require(trimmed.length <= MAX_NAME_LENGTH) { "Account name is longer than $MAX_NAME_LENGTH characters" }
            return trimmed
        }

        /**
         * Create a fresh wallet with a single freshly generated key.
         */
        fun createNew(
            name: String,
            params: NetworkParameters = GaeliumMainNetParams.instance,
        ): Wallet {
            val firstKey = GaeliumKeyGenerator.generate(params)
            return Wallet(
                accountNames = listOf(name),
                createdAt = System.currentTimeMillis(),
                keys = mutableListOf(firstKey),
                defaultReceiveIndex = 0,
                defaultChangeIndex = 0,
                params = params,
            )
        }

        /**
         * Restore a Wallet from a persisted snapshot.
         */
        fun fromSnapshot(
            snapshot: WalletSnapshot,
            params: NetworkParameters = GaeliumMainNetParams.instance,
        ): Wallet {
            require(snapshot.version == SCHEMA_VERSION) {
                "Unsupported wallet schema version: ${snapshot.version} (this build handles $SCHEMA_VERSION)"
            }
            require(snapshot.wifs.isNotEmpty()) {
                "Wallet snapshot must contain at least one key"
            }
            require(snapshot.wifs.size <= MAX_KEYS) {
                "Wallet snapshot holds more than $MAX_KEYS keys"
            }
            val names = snapshot.accountNames
                ?: (listOf(snapshot.name) + (2..snapshot.wifs.size).map { defaultAccountName(it) })
            require(names.size == snapshot.wifs.size) { "Wallet snapshot must name every account" }
            require(names[0] == snapshot.name) { "Account 1 must carry the wallet name" }
            val keys = snapshot.wifs.map { wifString ->
                val chars = wifString.toCharArray()
                try {
                    GaeliumKeyGenerator.fromWif(chars, params)
                } finally {
                    chars.fill('\u0000')
                }
            }.toMutableList()
            require(keys.map { it.address.toString() }.toSet().size == keys.size) {
                "Wallet snapshot holds the same key twice"
            }
            return Wallet(
                accountNames = names,
                createdAt = snapshot.createdAt,
                keys = keys,
                defaultReceiveIndex = snapshot.defaultReceiveIndex,
                defaultChangeIndex = snapshot.defaultChangeIndex,
                params = params,
            )
        }
    }
}

/**
 * Plain data class serialized to JSON and then encrypted on disk.
 * Do not add non-serializable fields.
 *
 * [accountNames] is null, and therefore NOT written (the encoder
 * does not write defaults), for a single-account wallet: its JSON is
 * exactly the one of v1.0.0.
 */
@Serializable
data class WalletSnapshot(
    val version: Int,
    val name: String,
    val createdAt: Long,
    val wifs: List<String>,
    val defaultReceiveIndex: Int,
    val defaultChangeIndex: Int,
    val accountNames: List<String>? = null,
) {
    override fun toString(): String =
        "WalletSnapshot(name=$name, version=$version, keyCount=${wifs.size}, " +
            "defaultReceiveIndex=$defaultReceiveIndex, defaultChangeIndex=$defaultChangeIndex)"
}
