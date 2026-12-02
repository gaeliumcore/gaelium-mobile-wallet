package io.gaelium.wallet.legacy.v100.keys

import io.gaelium.wallet.network.GaeliumMainNetParams
import org.bitcoinj.core.Address
import org.bitcoinj.core.ECKey
import org.bitcoinj.core.NetworkParameters
import org.bitcoinj.script.Script.ScriptType

/**
 * Standalone Gaelium key material.
 *
 * Wraps a bitcoinj ECKey with helpers to derive the Gaelium address (G prefix)
 * and the WIF-encoded private key (compatible with dumpprivkey / importprivkey
 * on the Gaelium desktop wallet).
 *
 * Each GaeliumKey is INDEPENDENT of any other key. There is no HD derivation
 * hierarchy in this design, aligned with the Bitcoin Core wallet.dat model
 * inherited from the Gaelium daemon.
 */
data class GaeliumKey(
    private val ecKey: ECKey,
    private val params: NetworkParameters,
) {
    /** The Gaelium address derived from this key (P2PKH, starts with G). */
    val address: Address get() = Address.fromKey(params, ecKey, ScriptType.P2PKH)

    /** WIF representation of the private key, ready for import into the desktop wallet. */
    val privateKeyWif: String get() = ecKey.getPrivateKeyAsWiF(params)

    /** Hex representation of the compressed public key. */
    val publicKeyHex: String get() = ecKey.publicKeyAsHex

    /** Raw ECKey for lower-level bitcoinj operations. */
    fun asECKey(): ECKey = ecKey

    /** Safe representation that only shows the public address — never the private key. */
    override fun toString(): String = "GaeliumKey(address=$address)"
}

/**
 * Utility to generate and import Gaelium keys.
 */
object GaeliumKeyGenerator {

    /**
     * Generate a fresh secp256k1 key using cryptographically secure randomness.
     *
     * The generated key is a fresh random key, unrelated to any other key.
     * The caller is responsible for storing it safely.
     */
    fun generate(params: NetworkParameters = GaeliumMainNetParams.instance): GaeliumKey {
        val ec = ECKey()
        return GaeliumKey(ec, params)
    }

    /**
     * Import a Gaelium key from a WIF-encoded private key.
     *
     * Accepts [CharArray] so the caller can zero the secret after use.
     * Internally converts to String for bitcoinj's DumpedPrivateKey API;
     * the String is short-lived and confined to this function scope.
     *
     * @throws IllegalArgumentException if the WIF is malformed or wrong network
     */
    fun fromWif(
        wif: CharArray,
        params: NetworkParameters = GaeliumMainNetParams.instance,
    ): GaeliumKey {
        val ec = try {
            val wifString = String(wif)
            org.bitcoinj.core.DumpedPrivateKey.fromBase58(params, wifString).key
        } catch (e: Exception) {
            throw IllegalArgumentException(
                "Not a valid Gaelium WIF private key (wrong network prefix or checksum)",
                e,
            )
        }
        return GaeliumKey(ec, params)
    }
}
