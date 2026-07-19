package io.gaelium.wallet.electrum

/**
 * Base exception for the Electrum client layer.
 */
sealed class ElectrumException(message: String, cause: Throwable? = null) :
    Exception(message, cause) {

    /** Network-level failure: connect timeout, read timeout, connection refused, etc. */
    class NetworkError(message: String, cause: Throwable? = null) :
        ElectrumException(message, cause)

    /** The server returned a JSON-RPC error response. */
    class ProtocolError(val code: Int, message: String) :
        ElectrumException("Electrum protocol error $code: $message")

    /** The server sent malformed JSON or an unexpected response shape. */
    class InvalidResponse(message: String, cause: Throwable? = null) :
        ElectrumException(message, cause)

    /** The response ID did not match the request ID. */
    class IdMismatch(expected: Long, actual: Long) :
        ElectrumException("Expected response id=$expected but got id=$actual")
}
