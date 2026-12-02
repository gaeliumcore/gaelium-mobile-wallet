package io.gaelium.wallet.ui.receive

import org.junit.Assert.assertEquals
import org.junit.Test

/** The QR share intent carries ClipData (preview) as well as the stream. */
class QrShareTest {

    private class Recorder : ShareIntentWriter<String> {
        val calls = mutableListOf<String>()
        override fun setType(mimeType: String) { calls += "type:$mimeType" }
        override fun putStream(uri: String) { calls += "stream:$uri" }
        override fun setClipData(label: String, uri: String) { calls += "clip:$label:$uri" }
        override fun grantReadPermission() { calls += "grant-read" }
    }

    @Test
    fun `the share intent has ClipData with the same uri as the stream, and read permission`() {
        val uri = "content://io.gaelium.wallet.debug.fileprovider/shared_qr/gaelium_address_qr.png"
        val r = Recorder()
        QrShare.fill(r, uri)
        assertEquals(
            listOf(
                "type:image/png",
                "stream:$uri",
                "clip:Gaelium address QR code:$uri",
                "grant-read",
            ),
            r.calls,
        )
    }
}
