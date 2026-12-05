// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import app.calc.scientific.security.AppLock
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** QR en noir sur blanc avec ZXing core (sans la bibliothèque qui exigeait la caméra). */
internal fun renderQr(text: String, size: Int): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val pixels = IntArray(size * size) { i -> if (matrix[i % size, i / size]) AndroidColor.BLACK else AndroidColor.WHITE }
    Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}.getOrNull()

/**
 * Scanner de QR du système (services Google) : aucune permission caméra pour l'app.
 * [onUnavailable] : pas de scanner sur cet appareil. Fermer le scanner n'appelle rien.
 */
internal fun scanQr(ctx: Context, appLock: AppLock, onCode: (String) -> Unit, onUnavailable: () -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    // Le scanner du système s'ouvre dans un autre écran : ne pas verrouiller pendant ce temps.
    appLock.expectExternalActivity(true)
    GmsBarcodeScanning.getClient(ctx, options).startScan()
        .addOnSuccessListener { code -> code.rawValue?.let(onCode) }
        .addOnFailureListener { e ->
            // Fermer le scanner remonte CANCELLED ou INTERNAL selon la version : pas une erreur.
            val code = (e as? MlKitException)?.errorCode
            if (code == MlKitException.UNAVAILABLE || code == MlKitException.CODE_SCANNER_UNAVAILABLE ||
                code == MlKitException.CODE_SCANNER_GOOGLE_PLAY_SERVICES_VERSION_TOO_OLD
            ) onUnavailable()
        }
        .addOnCompleteListener { appLock.expectExternalActivity(false) }
}
