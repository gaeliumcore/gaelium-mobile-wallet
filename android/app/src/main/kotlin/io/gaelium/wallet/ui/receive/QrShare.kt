package io.gaelium.wallet.ui.receive

/**
 * What the "Share QR code" intent must carry.
 *
 * The image was attached only as EXTRA_STREAM. The Android share sheet
 * (10 and later, Samsung included) builds its preview from the intent's
 * ClipData, which was absent: the preview stayed empty. The same content
 * URI is now also set as ClipData, with read permission granted.
 *
 * Written against [ShareIntentWriter] so that this exact sequence is what
 * the app runs and what the unit test checks; the Android adapter only
 * forwards each call to android.content.Intent.
 */
object QrShare {
    const val MIME_TYPE = "image/png"
    const val CLIP_LABEL = "Gaelium address QR code"
    const val CHOOSER_TITLE = "Share QR code"

    fun <U> fill(writer: ShareIntentWriter<U>, contentUri: U) {
        writer.setType(MIME_TYPE)
        writer.putStream(contentUri)
        writer.setClipData(CLIP_LABEL, contentUri)
        writer.grantReadPermission()
    }
}

/** The few Intent operations the QR share needs. */
interface ShareIntentWriter<U> {
    fun setType(mimeType: String)
    fun putStream(uri: U)
    fun setClipData(label: String, uri: U)
    fun grantReadPermission()
}
