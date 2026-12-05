// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import java.security.MessageDigest

/**
 * Code de sécurité d'un contact, comparé en personne pour le vérifier après coup.
 *
 * - Calculé à partir des deux clés d'identité Olm, celles qui entrent dans la racine de la
 *   conversation : il est identique chez les deux personnes, et différent si un intermédiaire
 *   s'est glissé dans l'ajout (chacun aurait alors la clé de l'intermédiaire).
 * - 60 chiffres : 30 par clé, la plus petite clé d'abord pour que l'ordre soit le même des deux
 *   côtés. Chaque moitié ne dépend que d'une clé : pour tromper la comparaison, un intermédiaire
 *   devrait fabriquer une clé dont l'empreinte de 30 chiffres (environ 100 bits) tombe juste.
 * - L'empreinte est un SHA-512 itéré [ITERATIONS] fois, ce qui renchérit chaque essai.
 * - Le QR contient les 60 chiffres, sans espace ni rien qui désigne l'application.
 */
object SafetyCode {
    const val DIGITS = 60
    const val GROUP = 5
    private const val ITERATIONS = 5200
    private val LABEL = "calc-safety-v1".toByteArray()

    /** Les 60 chiffres, sans espace. */
    fun of(myIdentity: ByteArray, peerIdentity: ByteArray): String {
        require(myIdentity.size == Pairing.KEY_BYTES && peerIdentity.size == Pairing.KEY_BYTES)
        val (low, high) = if (compare(myIdentity, peerIdentity) <= 0) myIdentity to peerIdentity else peerIdentity to myIdentity
        return fingerprint(low) + fingerprint(high)
    }

    /** Groupes de 5 chiffres, pour l'affichage. */
    fun groups(code: String): List<String> = code.chunked(GROUP)

    /** Chiffres lus dans un QR (ou saisis), ou null si ce n'est pas un code de sécurité. */
    fun parse(text: String): String? {
        val digits = text.filterNot { it.isWhitespace() }
        return digits.takeIf { it.length == DIGITS && it.all { c -> c in '0'..'9' } }
    }

    enum class Scan { MATCH, MISMATCH, NOT_A_CODE }

    /** Verdict d'un QR scanné chez le contact, comparé à [mine]. */
    fun check(mine: String, scanned: String): Scan {
        val theirs = parse(scanned) ?: return Scan.NOT_A_CODE
        return if (MessageDigest.isEqual(theirs.toByteArray(), mine.toByteArray())) Scan.MATCH else Scan.MISMATCH
    }

    /** 30 chiffres : six blocs de 5 octets de l'empreinte, chacun réduit à 5 chiffres. */
    private fun fingerprint(key: ByteArray): String {
        val sha = MessageDigest.getInstance("SHA-512")
        var h = sha.digest(LABEL + key)
        repeat(ITERATIONS - 1) { sha.update(h); h = sha.digest(key) }
        val out = StringBuilder(DIGITS / 2)
        for (i in 0 until 6) {
            var n = 0L
            for (j in 0 until 5) n = (n shl 8) or (h[i * 5 + j].toLong() and 0xff)
            out.append("%05d".format(n % 100_000))
        }
        return out.toString()
    }

    private fun compare(x: ByteArray, y: ByteArray): Int {
        for (i in x.indices) {
            val d = (x[i].toInt() and 0xff) - (y[i].toInt() and 0xff)
            if (d != 0) return d
        }
        return 0
    }
}
