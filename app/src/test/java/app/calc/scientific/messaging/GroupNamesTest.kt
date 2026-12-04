// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.e2e.Crypto
import app.calc.scientific.e2e.GroupMemberKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupNamesTest {

    private val gid = Crypto.random(16)
    private val members = List(30) { GroupMemberKey(it, Crypto.random(32)) }

    @Test fun meme_entree_meme_nom() {
        assertEquals(GroupNames.assign(gid, members), GroupNames.assign(gid, members.reversed()))
    }

    @Test fun noms_uniques_pour_30_membres() {
        val names = GroupNames.assign(gid, members)
        assertEquals(30, names.size)
        assertEquals(30, names.values.toSet().size)
    }

    @Test fun collision_prend_le_suivant() {
        assertEquals(listOf(5, 6, 7), GroupNames.assignIndices(listOf(5, 5, 6)))
        assertEquals(listOf(GroupNames.size - 1, 0), GroupNames.assignIndices(listOf(GroupNames.size - 1, GroupNames.size - 1)))
    }

    @Test fun accord_et_forme() {
        assertTrue(GroupNames.size >= 100 * 100)
        val form = Regex("""^\p{Lu}[\p{Ll}-]+ [\p{Ll}-]+$""")
        for (i in 0 until GroupNames.size) {
            val n = GroupNames.nameAt(i)
            assertTrue(n, form.matches(n))
        }
        assertTrue(GroupNames.isFeminine("Loutre"))
        assertTrue((0 until GroupNames.size).map(GroupNames::nameAt).contains("Loutre placide"))
        assertTrue((0 until GroupNames.size).map(GroupNames::nameAt).contains("Hibou ponctuel"))
        assertTrue((0 until GroupNames.size).map(GroupNames::nameAt).contains("Loutre ponctuelle"))
    }

    @Test fun nom_de_contact_stable_et_propre_a_la_cle() {
        val key = Crypto.random(32)
        assertEquals(GroupNames.contactName(key), GroupNames.contactName(key.copyOf()))
        val names = (0 until 30).map { GroupNames.contactName(Crypto.random(32)) }.toSet()
        assertTrue(names.size > 25)
        assertTrue(Regex("""^\p{Lu}[\p{Ll}-]+ [\p{Ll}-]+$""").matches(GroupNames.contactName(key)))
    }

    @Test fun nom_de_contact_sans_lien_avec_le_nom_de_groupe() {
        // Le nom d'un contact ne révèle pas le nom qu'il porte dans un groupe (dérivations distinctes).
        val key = Crypto.random(32)
        val inGroups = (0 until 10).map { GroupNames.assign(Crypto.random(16), listOf(GroupMemberKey(0, key)))[0] }
        assertTrue(inGroups.count { it == GroupNames.contactName(key) } <= 1)
    }

    @Test fun le_nom_depend_du_groupe() {
        val one = listOf(GroupMemberKey(0, Crypto.random(32)))
        val names = (0 until 20).map { GroupNames.assign(Crypto.random(16), one)[0] }.toSet()
        assertTrue(names.size > 1)
    }
}
