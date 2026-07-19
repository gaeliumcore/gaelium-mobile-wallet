package io.gaelium.wallet.electrum

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * JSON-RPC 2.0 request envelope sent to an ElectrumX server.
 *
 * Format expected on the wire (one line, terminated by \n):
 *   {"jsonrpc":"2.0","id":1,"method":"server.version","params":["Gaelium/0.1","1.4"]}
 *
 * The [params] field is a JsonElement to accept any of:
 *   - an array of positional args: ["arg1", "arg2"]
 *   - a keyed object for named args: {"key":"value"}
 *   - a null / absent value: []
 */
@Serializable
data class ElectrumRequest(
    val jsonrpc: String = "2.0",
    val id: Long,
    val method: String,
    val params: JsonElement,
)
