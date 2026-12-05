// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/**
 * Lecture d'un QR dans une image de la caméra, entièrement sur le téléphone (ZXing) : aucun
 * service Google, aucune connexion. Seule la luminance sert ; un QR tourné est lu aussi.
 */
object QrDecoder {
    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.CHARACTER_SET to "UTF-8"
    )

    /** Texte du QR trouvé dans la luminance [y] ([width]×[height], lignes de [rowStride] octets), ou null. */
    fun decode(y: ByteArray, width: Int, height: Int, rowStride: Int): String? {
        val source = PlanarYUVLuminanceSource(y, rowStride, height, 0, 0, width, height, false)
        val reader = QRCodeReader()
        for (s in listOf(source, source.invert())) {
            try {
                return reader.decode(BinaryBitmap(HybridBinarizer(s)), hints).text
            } catch (e: ReaderException) {
                reader.reset()
            }
        }
        return null
    }
}
