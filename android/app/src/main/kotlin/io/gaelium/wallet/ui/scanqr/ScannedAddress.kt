package io.gaelium.wallet.ui.scanqr

/**
 * Turns what the camera read into what the recipient field should hold
 * (ported as is from the iOS wallet
 * (GaeliumWallet/UI/Screens/ScanQR/ScannedAddress.swift, commit 5c8fdcc)).
 *
 * A QR made by this app holds the bare address. A QR made elsewhere may
 * follow the BIP-21 shape: `gaelium:<address>?amount=1&label=...`.
 *
 * WHERE THIS SITS: between the scanner and the field, NEVER inside the
 * validation. It only reshapes the input; whether the result is a Gaelium
 * address remains entirely the validator's call, unchanged. Parameters
 * such as `?amount=` are ignored, as on iOS.
 */
object ScannedAddress {

    /** The URI scheme of this chain (GaeliumMainNetParams.getUriScheme()). */
    const val URI_SCHEME = "gaelium"

    /**
     * Whitespace goes, an optional `gaelium:` prefix (any case) goes with the
     * slashes that follow it, and anything from a `?` onwards goes. Never
     * fails and never judges: nonsense comes back trimmed, for the
     * validation to refuse.
     */
    fun clean(raw: String): String {
        var value = raw.trim()

        val prefix = "$URI_SCHEME:"
        if (value.startsWith(prefix, ignoreCase = true)) {
            value = value.substring(prefix.length)
            // Some writers use "gaelium://addr" rather than "gaelium:addr".
            value = value.trimStart('/')
        }

        val query = value.indexOf('?')
        if (query >= 0) value = value.substring(0, query)

        return value.trim()
    }
}
