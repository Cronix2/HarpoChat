// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class QrDecoderTest {
    private val invite = "AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyAhIiMkJSY"
    private val safety = "057637374592855305221992297207090979532806464264135902572575"

    /**
     * Image de caméra simulée (luminance seule, lignes plus longues que l'image) : le QR de [text]
     * posé sur un fond gris bruité, à l'endroit ou tourné d'un quart de tour.
     */
    private fun frame(text: String, w: Int = 640, h: Int = 480, qr: Int = 300, rowStride: Int = w + 32, turned: Boolean = false): ByteArray {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, qr, qr, mapOf(EncodeHintType.MARGIN to 2))
        val rnd = Random(1)
        val out = ByteArray(rowStride * h) { (110 + rnd.nextInt(30)).toByte() }
        val x0 = (w - qr) / 2; val y0 = (h - qr) / 2
        for (y in 0 until qr) for (x in 0 until qr) {
            val (sx, sy) = if (turned) (qr - 1 - y) to x else x to y
            out[(y0 + y) * rowStride + x0 + x] = if (m[sx, sy]) 20 else 235.toByte()
        }
        return out
    }

    @Test fun lit_une_invitation() = assertEquals(invite, QrDecoder.decode(frame(invite), 640, 480, 672))

    @Test fun lit_un_code_de_securite() = assertEquals(safety, QrDecoder.decode(frame(safety), 640, 480, 672))

    @Test fun lit_un_qr_tourne() = assertEquals(invite, QrDecoder.decode(frame(invite, turned = true), 640, 480, 672))

    @Test fun lit_un_petit_qr_dans_une_grande_image() =
        assertEquals(invite, QrDecoder.decode(frame(invite, 1280, 720, qr = 220, rowStride = 1280), 1280, 720, 1280))

    @Test fun rien_sans_qr() {
        val rnd = Random(2)
        val noise = ByteArray(640 * 480) { rnd.nextInt(256).toByte() }
        assertNull(QrDecoder.decode(noise, 640, 480, 640))
    }

    @Test fun image_unie() = assertNull(QrDecoder.decode(ByteArray(320 * 240) { 128.toByte() }, 320, 240, 320))
}
