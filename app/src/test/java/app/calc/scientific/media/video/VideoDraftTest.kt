// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDraftTest {
    @Test fun vider_efface_l_enregistrement() {
        val draft = VideoDraft()
        val mp4 = ByteArray(1000) { 7 }
        draft.start("fil", VideoDraft.Source.Recorded(mp4))
        draft.clear()
        assertTrue(mp4.all { it == 0.toByte() })
        assertNull(draft.source)
        assertNull(draft.threadId)
    }

    @Test fun un_nouveau_brouillon_efface_le_precedent() {
        val draft = VideoDraft()
        val first = ByteArray(10) { 3 }
        draft.start("a", VideoDraft.Source.Recorded(first))
        draft.start("b", VideoDraft.Source.Recorded(ByteArray(10) { 4 }))
        assertTrue(first.all { it == 0.toByte() })
    }
}
