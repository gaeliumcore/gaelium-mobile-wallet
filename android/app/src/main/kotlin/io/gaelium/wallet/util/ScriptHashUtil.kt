package io.gaelium.wallet.util

import org.bitcoinj.core.Address
import org.bitcoinj.core.NetworkParameters
import org.bitcoinj.core.Utils
import org.bitcoinj.script.ScriptBuilder
import java.security.MessageDigest

/**
 * Utilities for converting Gaelium addresses to Electrum scripthashes.
 *
 * The Electrum protocol does NOT accept addresses directly on blockchain.*
 * methods. Instead it expects a "scripthash", defined as:
 *
 *   scripthash = reverse( sha256( scriptPubKey(address) ) )  encoded as lowercase hex
 *
 * The reversal is critical (little-endian on the wire) and easy to miss.
 * See https://electrumx.readthedocs.io/en/latest/protocol-basics.html#script-hashes
 */
object ScriptHashUtil {

    /**
     * Convert a Gaelium address (base58check, G prefix) into the Electrum
     * scripthash for use with blockchain.scripthash.* methods.
     *
     * @param address the human-readable Gaelium address string
     * @param params the NetworkParameters, currently GaeliumMainNetParams.instance
     * @return the scripthash as lowercase hex (64 chars, 32 bytes)
     * @throws IllegalArgumentException if the address is malformed for the given network
     */
    fun addressToScriptHash(address: String, params: NetworkParameters): String {
        val decoded = try {
            Address.fromString(params, address)
        } catch (e: Exception) {
            throw IllegalArgumentException(
                "Not a valid Gaelium address for network ${params.id}: $address",
                e,
            )
        }

        val script = ScriptBuilder.createOutputScript(decoded).program
        val sha256 = MessageDigest.getInstance("SHA-256").digest(script)

        // Electrum wire format: little-endian, so reverse the SHA-256 output.
        val reversed = sha256.reversedArray()

        return Utils.HEX.encode(reversed)
    }
}
