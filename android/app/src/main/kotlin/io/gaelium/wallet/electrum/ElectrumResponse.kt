package io.gaelium.wallet.electrum

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * JSON-RPC 2.0 response envelope received from an ElectrumX server.
 *
 * Success format:
 *   {"jsonrpc":"2.0","id":1,"result":<any>}
 *
 * Error format:
 *   {"jsonrpc":"2.0","id":1,"error":{"code":-32601,"message":"Method not found"}}
 *
 * Both [result] and [error] are nullable because exactly one is set per response.
 * The caller is expected to check [error] first, then [result].
 */
@Serializable
data class ElectrumResponse(
    val jsonrpc: String = "2.0",
    val id: Long,
    val result: JsonElement? = null,
    val error: ElectrumError? = null,
)

@Serializable
data class ElectrumError(
    val code: Int,
    val message: String,
)
