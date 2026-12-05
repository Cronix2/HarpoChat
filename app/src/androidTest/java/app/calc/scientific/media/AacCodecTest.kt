// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.calc.scientific.media.voice.AacCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(AndroidJUnit4::class)
class AacCodecTest {
    private val fs = 16_000

    /** Son de test : harmoniques de 150 Hz modulées comme des syllabes (4 par seconde). */
    private fun speechLike(seconds: Double): ShortArray {
        val n = (fs * seconds).toInt()
        return ShortArray(n) { t ->
            val env = 0.5 + 0.5 * sin(2 * PI * 4 * t / fs)
            var s = 0.0
            for (h in 1..12) s += sin(2 * PI * 150 * h * t / fs) / h
            (env * s * 6000).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    private fun energies(s: ShortArray, frame: Int = 320): DoubleArray =
        DoubleArray(s.size / frame) { f -> sqrt((0 until frame).sumOf { val v = s[f * frame + it].toDouble(); v * v } / frame) }

    private fun correlation(a: DoubleArray, b: DoubleArray): Double {
        val n = minOf(a.size, b.size)
        val ma = a.take(n).average(); val mb = b.take(n).average()
        var num = 0.0; var da = 0.0; var db = 0.0
        for (i in 0 until n) { num += (a[i] - ma) * (b[i] - mb); da += (a[i] - ma) * (a[i] - ma); db += (b[i] - mb) * (b[i] - mb) }
        return num / sqrt(da * db)
    }

    @Test fun aller_retour_garde_la_duree_et_le_volume() {
        val pcm = speechLike(2.0)
        val adts = AacCodec.encode(pcm)
        // Sans la durée, à une trame près (64 ms) ; avec la durée annoncée, exactement.
        assertEquals(pcm.size.toDouble(), AacCodec.decode(adts)!!.size.toDouble(), 1024.0)
        val back = AacCodec.decode(adts, pcm.size)
        assertNotNull(back)
        assertEquals(pcm.size, back!!.size)
        // Le retard de l'encodeur est retiré : les enveloppes d'énergie sont alignées.
        val c = correlation(energies(pcm), energies(back))
        assertTrue("corrélation $c", c > 0.8)
    }

    @Test fun une_minute_tient_dans_256_kio() {
        val adts = AacCodec.encode(speechLike(60.0))
        assertTrue("${adts.size} octets", adts.size <= 256 * 1024)
    }

    @Test fun un_flux_tronque_ou_aleatoire_ne_plante_pas() {
        val adts = AacCodec.encode(speechLike(1.0))
        // Tronqué : la partie entière se décode (ou rien), sans exception.
        AacCodec.decode(adts.copyOf(adts.size / 2))
        val junk = ByteArray(4000).also { Random(5).nextBytes(it) }
        assertNull(AacCodec.decode(junk))
        assertNull(AacCodec.decode(ByteArray(0)))
    }

    @Test fun le_decodage_est_plafonne_a_la_duree_maximale() {
        // Flux plus long que permis (silence : trames minuscules, comme un flux forgé) : le
        // décodage s'arrête à 2 minutes au lieu de tout déployer en mémoire.
        val adts = AacCodec.encode(ShortArray(fs * 130))
        val back = AacCodec.decode(adts)!!
        assertTrue("${back.size} échantillons", back.size <= fs * 120)
    }
}
