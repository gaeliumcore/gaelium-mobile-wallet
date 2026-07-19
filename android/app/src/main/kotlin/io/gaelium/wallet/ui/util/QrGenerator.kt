package io.gaelium.wallet.ui.util

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * Generates a black-on-white QR code Bitmap for a given payload string.
 *
 * Uses ZXing (com.google.zxing:core) with medium error correction (Q level,
 * ~25% redundancy), a small quiet zone margin, and no logo overlay.
 *
 * For a Gaelium address (34 chars), the resulting QR is roughly 33x33
 * modules. Rendering at 512x512 pixels gives a crisp result on any modern
 * phone screen.
 */
object QrGenerator {

    /**
     * Encode [content] as a QR code and render it to a Bitmap.
     *
     * @param content the string to encode (e.g. a Gaelium address)
     * @param sizePx the desired output size in pixels (square)
     * @return a Bitmap ready to display in Compose via asImageBitmap()
     */
    fun encodeToBitmap(content: String, sizePx: Int = 512): Bitmap {
        require(content.isNotEmpty()) { "QR content cannot be empty" }
        require(sizePx in 128..4096) { "sizePx out of reasonable range" }

        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.Q,
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8",
        )

        val writer = QRCodeWriter()
        val matrix = writer.encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)

        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        for (x in 0 until sizePx) {
            for (y in 0 until sizePx) {
                bitmap.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
            }
        }
        return bitmap
    }
}
