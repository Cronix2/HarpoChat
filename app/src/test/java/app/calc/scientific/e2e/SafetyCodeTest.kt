// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyCodeTest {
    private val a = ByteArray(32) { (it + 1).toByte() }
    private val b = ByteArray(32) { (200 - it).toByte() }
    private val m = ByteArray(32) { (it * 7).toByte() }

    @Test fun meme_code_des_deux_cotes() {
        assertEquals(SafetyCode.of(a, b), SafetyCode.of(b, a))
    }

    @Test fun soixante_chiffres() {
        val code = SafetyCode.of(a, b)
        assertEquals(60, code.length)
        assertTrue(code.all { it in '0'..'9' })
    }

    @Test fun douze_groupes_de_cinq() {
        val g = SafetyCode.groups(SafetyCode.of(a, b))
        assertEquals(12, g.size)
        assertTrue(g.all { it.length == 5 })
        assertEquals(SafetyCode.of(a, b), g.joinToString(""))
    }

    @Test fun un_intermediaire_change_le_code() {
        // A croit parler à B mais parle à M, et B à M : chacun voit un code différent.
        assertNotEquals(SafetyCode.of(a, m), SafetyCode.of(m, b))
        assertNotEquals(SafetyCode.of(a, b), SafetyCode.of(a, m))
    }

    @Test fun un_bit_change_le_code() {
        val b2 = b.copyOf().also { it[31] = (it[31].toInt() xor 1).toByte() }
        assertNotEquals(SafetyCode.of(a, b), SafetyCode.of(a, b2))
    }

    @Test fun chaque_cle_a_sa_moitie() {
        // Chaque moitié dépend d'une seule clé : un intermédiaire doit retrouver une empreinte entière.
        val ab = SafetyCode.of(a, b)
        val am = SafetyCode.of(a, m)
        val halfA = SafetyCode.of(a, a).take(30)
        assertTrue(ab.take(30) == halfA || ab.drop(30) == halfA)
        assertTrue(am.take(30) == halfA || am.drop(30) == halfA)
    }

    @Test fun lecture_du_qr() {
        val code = SafetyCode.of(a, b)
        assertEquals(code, SafetyCode.parse(code))
        assertEquals(code, SafetyCode.parse(" " + SafetyCode.groups(code).joinToString(" ") + "\n"))
    }

    @Test fun qr_etranger_refuse() {
        assertNull(SafetyCode.parse("AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyAhIiMkJSY"))
        assertNull(SafetyCode.parse("1234"))
        assertNull(SafetyCode.parse("1".repeat(59) + "x"))
        assertNull(SafetyCode.parse("1".repeat(61)))
    }

    @Test fun scan_identique() {
        val code = SafetyCode.of(a, b)
        assertEquals(SafetyCode.Scan.MATCH, SafetyCode.check(code, SafetyCode.of(b, a)))
    }

    @Test fun scan_different() {
        assertEquals(SafetyCode.Scan.MISMATCH, SafetyCode.check(SafetyCode.of(a, b), SafetyCode.of(a, m)))
    }

    @Test fun scan_d_autre_chose() {
        assertEquals(SafetyCode.Scan.NOT_A_CODE, SafetyCode.check(SafetyCode.of(a, b), "AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyAhIiMkJSY"))
    }

    @Test fun valeur_de_reference() {
        // Recalculée par une implémentation indépendante : un changement casserait la vérification entre versions.
        assertEquals("057637374592855305221992297207090979532806464264135902572575", SafetyCode.of(a, b))
    }

    @Test fun cle_de_mauvaise_taille_refusee() {
        val r = runCatching { SafetyCode.of(ByteArray(31), b) }
        assertTrue(r.isFailure)
    }
}
