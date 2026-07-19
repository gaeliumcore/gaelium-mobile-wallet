package io.gaelium.wallet.electrum

import kotlinx.serialization.Serializable

/**
 * Typed response of the Electrum method blockchain.headers.subscribe.
 *
 * Reference (Electrum protocol 1.4):
 *   {
 *     "height": 18275,
 *     "hex": "00000020abcd..."
 *   }
 *
 * The [hex] field is the raw block header as hexadecimal bytes. For Gaelium
 * mainnet it is either 80 bytes (genesis, x16r) or 120 bytes (all other
 * blocks, KawPoW). The client does not verify the header here, verification
 * belongs to a higher layer if needed.
 */
@Serializable
data class BlockchainHeaders(
    val height: Long,
    val hex: String,
)
