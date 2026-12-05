// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer

class Mp4WriterTest {
    private val sps = byteArrayOf(0x67, 0x42, 0xC0.toByte(), 0x1E, 0x11, 0x22)
    private val pps = byteArrayOf(0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())
    private val start = byteArrayOf(0, 0, 0, 1)

    /** Boîte trouvée par son chemin (« moov/trak/mdia »), rendue sous forme (début du contenu, fin). */
    private class Box(val data: ByteArray, val type: String, val body: Int, val end: Int)

    private fun children(data: ByteArray, from: Int, to: Int): List<Box> {
        val out = ArrayList<Box>()
        var p = from
        while (p + 8 <= to) {
            val size = ByteBuffer.wrap(data, p, 4).int
            if (size < 8 || p + size > to) break
            val type = String(data, p + 4, 4, Charsets.US_ASCII)
            out += Box(data, type, p + 8, p + size)
            p += size
        }
        return out
    }

    private fun find(data: ByteArray, path: String, index: Int = 0): Box? {
        var level = children(data, 0, data.size)
        var found: Box? = null
        val parts = path.split("/")
        for ((i, part) in parts.withIndex()) {
            val matches = level.filter { it.type == part }
            found = (if (i == 0 || part != "trak") matches.firstOrNull() else matches.getOrNull(index)) ?: return null
            // Les boîtes « stsd » ont 8 octets d'en-tête avant leurs entrées, « avc1 » et « mp4a » davantage.
            if (i == parts.lastIndex) break
            val skip = when (found.type) { "stsd" -> 8; "avc1" -> 78; "mp4a" -> 28; else -> 0 }
            level = children(data, found.body + skip, found.end)
        }
        return found
    }

    private fun int(b: Box, at: Int) = ByteBuffer.wrap(b.data, b.body + at, 4).int

    private fun video(withAudio: Boolean = true): ByteArray {
        val w = Mp4Writer(848, 480)
        w.videoConfig(sps, pps)
        for (i in 0 until 30) w.addVideo(start + byteArrayOf(if (i % 10 == 0) 0x65 else 0x41, i.toByte(), 7), i * 33_333L, i % 10 == 0)
        if (withAudio) {
            w.audioConfig(byteArrayOf(0x14, 0x08), 16_000)
            for (i in 0 until 16) w.addAudio(ByteArray(40) { i.toByte() }, i * 64_000L)
        }
        return w.finish()
    }

    @Test fun boites_dans_l_ordre() {
        val top = children(video(), 0, video().size).map { it.type }
        assertEquals(listOf("ftyp", "mdat", "moov"), top)
    }

    @Test fun aucune_boite_udta_ni_meta() {
        val mp4 = video()
        assertNull(find(mp4, "moov/udta"))
        assertNull(find(mp4, "moov/meta"))
        // Dates de création et de modification à zéro.
        val mvhd = find(mp4, "moov/mvhd")!!
        assertEquals(0, int(mvhd, 4))
        assertEquals(0, int(mvhd, 8))
    }

    @Test fun tailles_et_durees_des_pistes() {
        val mp4 = video()
        val stsz = find(mp4, "moov/trak/mdia/minf/stbl/stsz")!!
        assertEquals(30, int(stsz, 8))
        assertEquals(4 + 3, int(stsz, 12)) // AVCC : longueur sur 4 octets + NAL de 3 octets
        val stss = find(mp4, "moov/trak/mdia/minf/stbl/stss")!!
        assertEquals(3, int(stss, 4))
        assertEquals(listOf(1, 11, 21), (0 until 3).map { int(stss, 8 + 4 * it) })
        val avcC = find(mp4, "moov/trak/mdia/minf/stbl/stsd/avc1/avcC")!!
        assertEquals(0x42, mp4[avcC.body + 1].toInt())
        val audio = find(mp4, "moov/trak/mdia/minf/stbl/stsz", index = 1)!!
        assertEquals(16, int(audio, 8))
        assertNotNull(find(mp4, "moov/trak/mdia/minf/stbl/stsd/mp4a/esds", index = 1))
        val mvhd = find(mp4, "moov/mvhd")!!
        assertEquals(1000, int(mvhd, 12))
        assertEquals(1024, int(mvhd, 16)) // le film dure autant que sa plus longue piste : le son, 16 × 1 024 / 16 000 s
        assertEquals(1000, int(find(mp4, "moov/trak/tkhd")!!, 20)) // 30 images à 30 img/s : 1 s
        assertEquals(1024, int(find(mp4, "moov/trak/tkhd", index = 1)!!, 20))
    }

    @Test fun echantillons_dans_mdat_au_bon_endroit() {
        val mp4 = video()
        val stco = find(mp4, "moov/trak/mdia/minf/stbl/stco")!!
        val off = int(stco, 8)
        assertArrayEquals(byteArrayOf(0, 0, 0, 3, 0x65, 0, 7), mp4.copyOfRange(off, off + 7))
    }

    @Test fun sans_piste_son() {
        val mp4 = video(withAudio = false)
        assertNotNull(find(mp4, "moov/trak"))
        assertNull(find(mp4, "moov/trak/mdia", index = 1))
        assertFalse(String(mp4, Charsets.ISO_8859_1).contains("mp4a"))
    }
}
