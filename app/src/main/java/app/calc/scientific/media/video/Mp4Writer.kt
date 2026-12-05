// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/**
 * Fichier MP4 écrit en mémoire : `MediaMuxer` exige un fichier, et la vidéo ne doit pas toucher le
 * disque. Une piste H.264 (sans images B) et, au besoin, une piste AAC ; chaque piste tient en un
 * seul bloc de données. Aucune métadonnée : pas de boîte `udta`, dates de création à zéro.
 * [rotation] (0, 90, 180, 270) n'est écrite que dans la matrice de la piste vidéo : c'est ainsi que
 * la caméra de l'app note l'orientation, appliquée ensuite aux pixels par le transcodeur.
 */
class Mp4Writer(private val width: Int, private val height: Int, private val rotation: Int = 0) {
    private var sps: ByteArray? = null
    private var pps: ByteArray? = null
    private val video = ByteArrayOutputStream()
    private val vSizes = ArrayList<Int>()
    private val vPts = ArrayList<Long>()
    private val vSync = ArrayList<Int>()

    private var asc: ByteArray? = null
    private var sampleRate = 0
    private val audio = ByteArrayOutputStream()
    private val aSizes = ArrayList<Int>()

    /** Jeux de paramètres de l'encodeur (`csd-0`, `csd-1`), avec ou sans code de départ. */
    fun videoConfig(sps: ByteArray, pps: ByteArray) {
        this.sps = stripStart(sps); this.pps = stripStart(pps)
    }

    /** Image codée [sample] (Annex B, codes de départ), au temps [ptsUs] croissant. */
    fun addVideo(sample: ByteArray, ptsUs: Long, sync: Boolean) {
        require(vPts.isEmpty() || ptsUs > vPts.last()) { "temps vidéo dans le désordre (images B ?)" }
        val avcc = toAvcc(sample)
        video.write(avcc)
        vSizes += avcc.size; vPts += ptsUs
        if (sync) vSync += vSizes.size
    }

    /** Configuration AAC ([asc] : AudioSpecificConfig) à [rate] Hz. */
    fun audioConfig(asc: ByteArray, rate: Int) { this.asc = asc; sampleRate = rate }

    /** Trame AAC brute (1 024 échantillons). Le temps est implicite. */
    @Suppress("UNUSED_PARAMETER")
    fun addAudio(sample: ByteArray, ptsUs: Long) { audio.write(sample); aSizes += sample.size }

    fun finish(): ByteArray {
        checkNotNull(sps); checkNotNull(pps)
        val ftyp = box("ftyp") { ascii("isom"); it.writeInt(512); ascii("isom"); ascii("iso2"); ascii("avc1"); ascii("mp41") }
        val hasAudio = asc != null && aSizes.isNotEmpty()
        val mdatHeader = 8
        val videoOffset = ftyp.size + mdatHeader
        val audioOffset = videoOffset + video.size()
        val mdatSize = mdatHeader + video.size() + (if (hasAudio) audio.size() else 0)

        val vDeltas = deltas90k()
        val vDurationMs = (vDeltas.sumOf { it.toLong() } * 1000 + 45_000) / 90_000
        val aDurationMs = if (hasAudio) (aSizes.size * 1024L * 1000 + sampleRate / 2) / sampleRate else 0L
        val movieMs = maxOf(vDurationMs, aDurationMs)

        val moov = box("moov") { o ->
            o.write(mvhd(movieMs, if (hasAudio) 3 else 2))
            o.write(videoTrak(vDurationMs, vDeltas, videoOffset))
            if (hasAudio) o.write(audioTrak(aDurationMs, audioOffset))
        }
        val out = ByteArrayOutputStream(ftyp.size + mdatSize + moov.size)
        out.write(ftyp)
        DataOutputStream(out).apply { writeInt(mdatSize); writeBytes("mdat") }
        video.writeTo(out)
        if (hasAudio) audio.writeTo(out)
        out.write(moov)
        return out.toByteArray()
    }

    // ------------------------------------------------------------ pistes

    private fun deltas90k(): IntArray {
        val n = vPts.size
        return IntArray(n) { i ->
            val d = if (i + 1 < n) vPts[i + 1] - vPts[i] else if (n > 1) vPts[n - 1] - vPts[n - 2] else 33_333L
            ((d * 90 + 500) / 1000).toInt()
        }
    }

    private fun mvhd(durationMs: Long, nextTrack: Int) = box("mvhd") {
        it.writeInt(0); it.writeInt(0); it.writeInt(0) // version et drapeaux, création, modification
        it.writeInt(1000); it.writeInt(durationMs.toInt())
        it.writeInt(0x00010000); it.writeShort(0x0100); it.write(ByteArray(10))
        matrix(it, 0); it.write(ByteArray(24)); it.writeInt(nextTrack)
    }

    private fun tkhd(id: Int, durationMs: Long, audio: Boolean) = box("tkhd") {
        it.writeInt(3); it.writeInt(0); it.writeInt(0); it.writeInt(id); it.writeInt(0); it.writeInt(durationMs.toInt())
        it.write(ByteArray(8)); it.writeShort(0); it.writeShort(if (audio) 1 else 0)
        it.writeShort(if (audio) 0x0100 else 0); it.writeShort(0)
        matrix(it, if (audio) 0 else rotation)
        it.writeInt(if (audio) 0 else width shl 16); it.writeInt(if (audio) 0 else height shl 16)
    }

    private fun mdhd(timescale: Int, duration: Long) = box("mdhd") {
        it.writeInt(0); it.writeInt(0); it.writeInt(0); it.writeInt(timescale); it.writeInt(duration.toInt())
        it.writeShort(0x55C4); it.writeShort(0) // langue « und »
    }

    private fun hdlr(type: String) = box("hdlr") { it.writeInt(0); it.writeInt(0); ascii(type); it.write(ByteArray(12)); it.writeByte(0) }

    private fun dinf() = box("dinf") { o -> o.write(box("dref") { it.writeInt(0); it.writeInt(1); it.write(box("url ") { u -> u.writeInt(1) }) }) }

    private fun videoTrak(durationMs: Long, deltas: IntArray, offset: Int) = box("trak") { t ->
        t.write(tkhd(1, durationMs, audio = false))
        t.write(box("mdia") { m ->
            m.write(mdhd(90_000, deltas.sumOf { it.toLong() }))
            m.write(hdlr("vide"))
            m.write(box("minf") { mi ->
                mi.write(box("vmhd") { it.writeInt(1); it.writeLong(0) })
                mi.write(dinf())
                mi.write(box("stbl") { s ->
                    s.write(box("stsd") { it.writeInt(0); it.writeInt(1); it.write(avc1()) })
                    s.write(stts(deltas))
                    s.write(box("stss") { it.writeInt(0); it.writeInt(vSync.size); vSync.forEach { n -> it.writeInt(n) } })
                    s.write(stsz(vSizes)); s.write(stsc(vSizes.size)); s.write(stco(offset))
                })
            })
        })
    }

    private fun audioTrak(durationMs: Long, offset: Int) = box("trak") { t ->
        t.write(tkhd(2, durationMs, audio = true))
        t.write(box("mdia") { m ->
            m.write(mdhd(sampleRate, aSizes.size * 1024L))
            m.write(hdlr("soun"))
            m.write(box("minf") { mi ->
                mi.write(box("smhd") { it.writeInt(0); it.writeInt(0) })
                mi.write(dinf())
                mi.write(box("stbl") { s ->
                    s.write(box("stsd") { it.writeInt(0); it.writeInt(1); it.write(mp4a()) })
                    s.write(stts(IntArray(aSizes.size) { 1024 }))
                    s.write(stsz(aSizes)); s.write(stsc(aSizes.size)); s.write(stco(offset))
                })
            })
        })
    }

    private fun avc1() = box("avc1") { o ->
        o.write(ByteArray(6)); o.writeShort(1); o.write(ByteArray(16))
        o.writeShort(width); o.writeShort(height); o.writeInt(0x00480000); o.writeInt(0x00480000)
        o.writeInt(0); o.writeShort(1); o.write(ByteArray(32)); o.writeShort(0x0018); o.writeShort(-1)
        val s = sps!!; val p = pps!!
        o.write(box("avcC") {
            it.writeByte(1); it.writeByte(s[1].toInt()); it.writeByte(s[2].toInt()); it.writeByte(s[3].toInt())
            it.writeByte(0xFF); it.writeByte(0xE1); it.writeShort(s.size); it.write(s)
            it.writeByte(1); it.writeShort(p.size); it.write(p)
        })
    }

    private fun mp4a() = box("mp4a") { o ->
        o.write(ByteArray(6)); o.writeShort(1); o.write(ByteArray(8))
        o.writeShort(1); o.writeShort(16); o.writeShort(0); o.writeShort(0); o.writeInt(sampleRate shl 16)
        val a = asc!!
        o.write(box("esds") {
            it.writeInt(0)
            val dsi = byteArrayOf(0x05, a.size.toByte()) + a
            val dcd = byteArrayOf(0x04, (13 + dsi.size).toByte(), 0x40, 0x15, 0, 0x06, 0) +
                int32(VideoFormat.AUDIO_BPS) + int32(VideoFormat.AUDIO_BPS) + dsi
            val es = byteArrayOf(0x03, (3 + dcd.size + 3).toByte(), 0, 2, 0) + dcd + byteArrayOf(0x06, 1, 2)
            it.write(es)
        })
    }

    private fun stts(deltas: IntArray) = box("stts") { o ->
        // Entrées regroupées par durée identique.
        val runs = ArrayList<Pair<Int, Int>>()
        for (d in deltas) if (runs.isNotEmpty() && runs.last().second == d) runs[runs.size - 1] = runs.last().first + 1 to d else runs += 1 to d
        o.writeInt(0); o.writeInt(runs.size); runs.forEach { (n, d) -> o.writeInt(n); o.writeInt(d) }
    }

    private fun stsz(sizes: List<Int>) = box("stsz") { o -> o.writeInt(0); o.writeInt(0); o.writeInt(sizes.size); sizes.forEach { o.writeInt(it) } }
    private fun stsc(n: Int) = box("stsc") { o -> o.writeInt(0); o.writeInt(1); o.writeInt(1); o.writeInt(n); o.writeInt(1) }
    private fun stco(offset: Int) = box("stco") { o -> o.writeInt(0); o.writeInt(1); o.writeInt(offset) }

    private fun matrix(o: DataOutputStream, degrees: Int) {
        val one = 0x00010000
        val (a, b, c, d) = when (degrees) {
            90 -> listOf(0, one, -one, 0)
            180 -> listOf(-one, 0, 0, -one)
            270 -> listOf(0, -one, one, 0)
            else -> listOf(one, 0, 0, one)
        }
        intArrayOf(a, b, 0, c, d, 0, 0, 0, 0x40000000).forEach { o.writeInt(it) }
    }

    // ------------------------------------------------------------ outils

    private var current: DataOutputStream? = null
    private fun ascii(s: String) { current!!.writeBytes(s) }

    private fun box(type: String, body: (DataOutputStream) -> Unit): ByteArray {
        val buf = ByteArrayOutputStream()
        val o = DataOutputStream(buf)
        val saved = current
        current = o
        body(o)
        current = saved
        val content = buf.toByteArray()
        val out = ByteArrayOutputStream(content.size + 8)
        DataOutputStream(out).apply { writeInt(content.size + 8); writeBytes(type); write(content) }
        return out.toByteArray()
    }

    private fun int32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    companion object {
        /** Retire le code de départ (00 00 01 ou 00 00 00 01) d'un NAL isolé. */
        fun stripStart(nal: ByteArray): ByteArray = when {
            nal.size >= 4 && nal[0] == 0.toByte() && nal[1] == 0.toByte() && nal[2] == 0.toByte() && nal[3] == 1.toByte() -> nal.copyOfRange(4, nal.size)
            nal.size >= 3 && nal[0] == 0.toByte() && nal[1] == 0.toByte() && nal[2] == 1.toByte() -> nal.copyOfRange(3, nal.size)
            else -> nal
        }

        /** Annex B (codes de départ) → AVCC (longueur sur 4 octets devant chaque NAL). */
        fun toAvcc(sample: ByteArray): ByteArray {
            val starts = ArrayList<Pair<Int, Int>>() // (position du code, longueur du code)
            var i = 0
            while (i + 2 < sample.size) {
                if (sample[i] == 0.toByte() && sample[i + 1] == 0.toByte()) {
                    if (sample[i + 2] == 1.toByte()) { starts += i to 3; i += 3; continue }
                    if (i + 3 < sample.size && sample[i + 2] == 0.toByte() && sample[i + 3] == 1.toByte()) { starts += i to 4; i += 4; continue }
                }
                i++
            }
            if (starts.isEmpty()) return int32Static(sample.size) + sample // déjà un NAL nu
            val out = ByteArrayOutputStream(sample.size + 4 * starts.size)
            for ((k, s) in starts.withIndex()) {
                val from = s.first + s.second
                val to = if (k + 1 < starts.size) starts[k + 1].first else sample.size
                out.write(int32Static(to - from)); out.write(sample, from, to - from)
            }
            return out.toByteArray()
        }

        private fun int32Static(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    }
}
