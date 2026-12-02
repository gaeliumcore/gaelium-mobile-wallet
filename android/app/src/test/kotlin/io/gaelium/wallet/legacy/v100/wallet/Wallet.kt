package io.gaelium.wallet.legacy.v100.wallet

import io.gaelium.wallet.legacy.v100.keys.GaeliumKey
import io.gaelium.wallet.legacy.v100.keys.GaeliumKeyGenerator
import io.gaelium.wallet.network.GaeliumMainNetParams
import kotlinx.serialization.Serializable
import org.bitcoinj.core.NetworkParameters

/**
 * User-owned wallet: a named collection of independent Gaelium keys.
 *
 * Design intentionally simple to match the Gaelium desktop wallet model:
 * no HD derivation, no BIP39 mnemonic. Each key is an independent
 * secp256k1 keypair. Adding an address means generating a new key or
 * importing one via WIF.
 *
 * The wallet is serialized to a versioned JSON blob (WalletSnapshot) which
 * is then encrypted by WalletCrypto before hitting disk. This class holds
 * only the in-memory representation.
 *
 * Not stored:
 *  - the NetworkParameters (implied by the platform, always GaeliumMainNet
 *    for v0)
 *  - the balance (queried on demand from ElectrumX)
 *
 * Stored:
 *  - name, createdAt, list of WIF strings, receive/change indexes
 */
class Wallet private constructor(
    val name: String,
    val createdAt: Long,
    private val keys: MutableList<GaeliumKey>,
    var defaultReceiveIndex: Int,
    var defaultChangeIndex: Int,
    val params: NetworkParameters,
) {

    /** Total number of keys held by this wallet. */
    val keyCount: Int get() = keys.size

    /** Return the key at [index] or throw if out of range. */
    fun keyAt(index: Int): GaeliumKey = keys[index]

    /** Convenience: the currently designated receive address. */
    val defaultReceiveAddress: String
        get() = keys[defaultReceiveIndex].address.toString()

    /** All addresses the wallet knows about, in order. */
    fun allAddresses(): List<String> = keys.map { it.address.toString() }

    /**
     * Generate a fresh key and append it to the wallet. Returns the new
     * key's index.
     */
    fun generateAndAppendKey(): Int {
        val newKey = GaeliumKeyGenerator.generate(params)
        keys.add(newKey)
        return keys.size - 1
    }

    /**
     * Import a WIF-encoded private key and append it. Returns the new
     * key's index. Throws IllegalArgumentException if the WIF is not
     * valid for the wallet's network.
     */
    fun importWifAndAppendKey(wif: CharArray): Int {
        val newKey = GaeliumKeyGenerator.fromWif(wif, params)
        keys.add(newKey)
        return keys.size - 1
    }

    /**
     * Serialize this wallet to a WalletSnapshot for on-disk storage.
     * The snapshot is a plain data class ready to be JSON-serialized and
     * then encrypted by WalletCrypto.
     */
    fun toSnapshot(): WalletSnapshot = WalletSnapshot(
        version = SCHEMA_VERSION,
        name = name,
        createdAt = createdAt,
        wifs = keys.map { it.privateKeyWif },
        defaultReceiveIndex = defaultReceiveIndex,
        defaultChangeIndex = defaultChangeIndex,
    )

    companion object {
        const val SCHEMA_VERSION = 1

        /**
         * Create a fresh wallet with a single freshly generated key.
         */
        fun createNew(
            name: String,
            params: NetworkParameters = GaeliumMainNetParams.instance,
        ): Wallet {
            val firstKey = GaeliumKeyGenerator.generate(params)
            return Wallet(
                name = name,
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
            val keys = snapshot.wifs.map { wifString ->
                val chars = wifString.toCharArray()
                try {
                    GaeliumKeyGenerator.fromWif(chars, params)
                } finally {
                    chars.fill('\u0000')
                }
            }.toMutableList()
            return Wallet(
                name = snapshot.name,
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
 */
@Serializable
data class WalletSnapshot(
    val version: Int,
    val name: String,
    val createdAt: Long,
    val wifs: List<String>,
    val defaultReceiveIndex: Int,
    val defaultChangeIndex: Int,
) {
    override fun toString(): String =
        "WalletSnapshot(name=$name, version=$version, keyCount=${wifs.size}, " +
            "defaultReceiveIndex=$defaultReceiveIndex, defaultChangeIndex=$defaultChangeIndex)"
}
