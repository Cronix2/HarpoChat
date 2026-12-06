// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.calc.scientific.data.ATT_DOWNLOAD_FAILED
import app.calc.scientific.data.ATT_READY
import app.calc.scientific.data.ATT_REMOTE
import app.calc.scientific.data.ATT_SENT
import app.calc.scientific.data.ATT_UPLOADING
import app.calc.scientific.data.ATT_UPLOAD_FAILED
import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.PART_SEALED
import app.calc.scientific.data.KIND_VIDEO
import app.calc.scientific.data.AttachmentStore
import app.calc.scientific.data.KIND_VOICE
import app.calc.scientific.data.ThreadEntity
import app.calc.scientific.e2e.AppMessage
import app.calc.scientific.net.LargeTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.corekit.attachmentChunkIndex
import java.security.MessageDigest
import java.util.Random

/** Envoi et réception de pièces jointes (photo, vocal) avec le vrai noyau, entre deux bases, par un transport factice. */
@RunWith(AndroidJUnit4::class)
class AttachmentPostOnDeviceTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dbA = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build()
    private val dbB = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Boîtes du mesh simulé : morceaux par boîte. [drop] perd au premier dépôt les index donnés. */
    private class FakeMesh(
        var drop: Set<Int> = emptySet(), var tamper: Boolean = false, var dropForever: Boolean = false, var fetchFails: Boolean = false,
        /** Nœuds v0.5.0 : la vérification passe par les en-têtes (E28). */
        var heads: Boolean = false
    ) : LargeTransport {
        val boxes = HashMap<String, MutableList<ByteArray>>()
        var puts = 0
        var fetches = 0
        val putSizes = ArrayList<Int>()
        val slow = ArrayList<Boolean>()
        override suspend fun presentChunks(box: ByteArray, epoch: Long): Set<Int>? {
            if (!heads) return null
            // Comme une réplique v0.5.0 : les 4 premiers octets de chaque morceau suffisent à son index.
            return boxes[box.toList().toString() + epoch].orEmpty().map { attachmentChunkIndex(it.copyOf(4)).toInt() }.toSet()
        }
        override suspend fun putLarge(box: ByteArray, epoch: Long, blobs: List<ByteArray>, slow: Boolean) {
            puts++
            putSizes += blobs.size
            this.slow += slow
            val list = boxes.getOrPut(box.toList().toString() + epoch) { ArrayList() }
            for (b in blobs) {
                val i = attachmentChunkIndex(b).toInt()
                if (i in drop && (puts == 1 || dropForever)) continue
                list += if (tamper) b.copyOf().also { it[it.size - 20] = (it[it.size - 20].toInt() xor 1).toByte() } else b
            }
        }
        override suspend fun fetchLarge(box: ByteArray, epoch: Long, collector: ChunkCollector, onProgress: (Int) -> Unit): Boolean {
            fetches++
            if (fetchFails) return false
            boxes[box.toList().toString() + epoch].orEmpty().forEachIndexed { n, b -> collector.add(b, ByteArray(16) { n.toByte() }); onProgress(collector.count) }
            return collector.complete
        }
    }

    private val sent = ArrayList<Pair<String, AppMessage>>()
    private fun post(db: AppDatabase, mesh: FakeMesh) = AttachmentPost(db, scope, mesh, { threadId, _, m -> sent += threadId to m })
    private fun photo(w: Int, h: Int) = AttachmentPost.Media.Photo(w, h)

    private fun jpeg(size: Int) = ByteArray(size).also { Random(size.toLong()).nextBytes(it) }

    @After fun close() { scope.cancel(); dbA.close(); dbB.close() }

    private suspend fun thread(db: AppDatabase) = db.threadDao().insertIfAbsent(ThreadEntity(id = "fil", title = "Bob", verified = true, ephemeralSeconds = 0))

    @Test fun photo_envoyee_puis_telechargee() = runBlocking {
        thread(dbA); thread(dbB)
        val mesh = FakeMesh()
        val data = jpeg(340_000)
        val a = post(dbA, mesh)
        val id = a.send("fil", data, photo(1600, 1200)).let { (id, job) -> job.join(); id }
        assertEquals(ATT_SENT, dbA.attachmentDao().get(id)!!.state)
        val (threadId, m) = sent.single()
        val photo = m as AppMessage.Photo
        assertEquals("fil", threadId)
        assertEquals(AppMessage.Photo.BUCKET_1M, photo.bucket)
        assertEquals(340_000, photo.length)
        // Chez l'expéditeur, la photo reste affichable.
        assertArrayEquals(data, dbA.attachmentDao().data(id))

        val b = post(dbB, mesh)
        dbB.runInTransactionSuspend { b.receive("fil", "peer", photo) }
        assertEquals(ATT_REMOTE, dbB.attachmentDao().get(id)!!.state)
        assertEquals("Photo", dbB.messageDao().messagesFlow("fil").first().single().body)
        b.download(id).join()
        assertEquals(ATT_READY, dbB.attachmentDao().get(id)!!.state)
        assertArrayEquals(data, dbB.attachmentDao().data(id))
    }

    @Test fun vocal_envoye_puis_telecharge() = runBlocking {
        thread(dbA); thread(dbB)
        val mesh = FakeMesh()
        val data = jpeg(90_000) // flux AAC simulé
        val wave = ByteArray(AppMessage.Voice.BARS) { it.toByte() }
        val (id, job) = post(dbA, mesh).send("fil", data, AttachmentPost.Media.Voice(30_000, wave))
        job.join()
        assertEquals(ATT_SENT, dbA.attachmentDao().get(id)!!.state)
        val voice = sent.single().second as AppMessage.Voice
        assertEquals(AppMessage.Photo.BUCKET_256K, voice.bucket)
        assertEquals(30_000, voice.durationMs)
        assertArrayEquals(wave, voice.waveform)
        assertEquals(AttachmentPost.BODY_VOICE, dbA.messageDao().messagesFlow("fil").first().single().body)

        val b = post(dbB, mesh)
        dbB.runInTransactionSuspend { assertTrue(b.receive("fil", "peer", voice)) }
        val row = dbB.attachmentDao().get(id)!!
        assertEquals(KIND_VOICE, row.kind)
        assertEquals(30_000, row.durationMs)
        assertArrayEquals(wave, row.waveform)
        assertEquals(AttachmentPost.BODY_VOICE, dbB.messageDao().messagesFlow("fil").first().single().body)
        b.download(id).join()
        assertEquals(ATT_READY, dbB.attachmentDao().get(id)!!.state)
        assertArrayEquals(data, dbB.attachmentDao().data(id))
    }

    @Test fun video_envoyee_et_recue_par_le_faux_mesh() = runBlocking {
        thread(dbA); thread(dbB)
        val mesh = FakeMesh()
        val data = jpeg(3 * 1024 * 1024)
        val (id, job) = post(dbA, mesh).send("fil", data, AttachmentPost.Media.Video(24_000, 848, 480))
        job.join()
        assertEquals(ATT_SENT, dbA.attachmentDao().get(id)!!.state)
        val video = sent.single().second as AppMessage.Video
        assertEquals(AppMessage.Video.BUCKET_4M, video.bucket)
        assertEquals(24_000, video.durationMs)
        assertEquals(848, video.width)
        assertTrue("un média de 4 Mio part au débit réduit", mesh.slow.all { it })
        assertEquals(AttachmentPost.BODY_VIDEO, dbA.messageDao().messagesFlow("fil").first().single().body)
        assertArrayEquals(data, AttachmentStore.get(dbA, id))
        // Morceaux scellés effacés une fois la vérification réussie.
        assertTrue(dbA.attachmentDao().parts(id, PART_SEALED).isEmpty())

        val b = post(dbB, mesh)
        dbB.runInTransactionSuspend { assertTrue(b.receive("fil", "peer", video)) }
        assertEquals(KIND_VIDEO, dbB.attachmentDao().get(id)!!.kind)
        b.download(id).join()
        assertEquals(ATT_READY, dbB.attachmentDao().get(id)!!.state)
        assertArrayEquals(data, AttachmentStore.get(dbB, id))
    }

    @Test fun une_photo_part_au_debit_normal() = runBlocking {
        thread(dbA)
        val mesh = FakeMesh()
        post(dbA, mesh).send("fil", jpeg(100_000), photo(800, 600)).second.join()
        assertTrue(mesh.slow.none { it })
    }

    @Test fun reprise_sans_resceller() = runBlocking {
        thread(dbA)
        val mesh = FakeMesh(fetchFails = true)
        val a = post(dbA, mesh)
        val (id, job) = a.send("fil", jpeg(300_000), photo(800, 600))
        job.join()
        assertEquals(ATT_UPLOAD_FAILED, dbA.attachmentDao().get(id)!!.state)
        val key = dbA.attachmentDao().get(id)!!.key.copyOf()
        val putsBefore = mesh.puts
        assertTrue(dbA.attachmentDao().parts(id, PART_SEALED).isNotEmpty())
        // Le réseau revient : la reprise vérifie d'abord, avec la même clé, sans redéposer ce qui est déjà là.
        mesh.fetchFails = false
        a.retry(id).join()
        assertEquals(ATT_SENT, dbA.attachmentDao().get(id)!!.state)
        assertArrayEquals(key, dbA.attachmentDao().get(id)!!.key)
        assertArrayEquals(key, (sent.single().second as AppMessage.Photo).key)
        assertEquals(putsBefore, mesh.puts)
    }

    @Test fun verification_par_les_en_tetes_sans_retelecharger() = runBlocking {
        thread(dbA)
        val mesh = FakeMesh(heads = true)
        val (id, job) = post(dbA, mesh).send("fil", jpeg(300_000), photo(800, 600))
        job.join()
        assertEquals(ATT_SENT, dbA.attachmentDao().get(id)!!.state)
        assertEquals(0, mesh.fetches)
        assertEquals(1, sent.size)
    }

    @Test fun en_tetes_seuls_les_morceaux_manquants_sont_redeposes() = runBlocking {
        thread(dbA)
        val mesh = FakeMesh(heads = true, drop = setOf(2, 5))
        val (id, job) = post(dbA, mesh).send("fil", jpeg(300_000), photo(800, 600))
        job.join()
        assertEquals(ATT_SENT, dbA.attachmentDao().get(id)!!.state)
        assertEquals(listOf(2), mesh.putSizes.drop(1))
        assertEquals(0, mesh.fetches)
    }

    @Test fun morceau_perdu_redepose() = runBlocking {
        thread(dbA)
        val mesh = FakeMesh(drop = setOf(3, 7))
        val (id, job) = post(dbA, mesh).send("fil", jpeg(100_000), photo(800, 600))
        job.join()
        assertEquals(ATT_SENT, dbA.attachmentDao().get(id)!!.state)
        assertEquals(2, mesh.puts)
        assertEquals(1, sent.size)
    }

    @Test fun morceau_toujours_absent_le_message_ne_part_pas() = runBlocking {
        thread(dbA)
        val mesh = FakeMesh(drop = setOf(0), dropForever = true)
        val (id, job) = post(dbA, mesh).send("fil", jpeg(100_000), photo(800, 600))
        job.join()
        assertEquals(ATT_UPLOAD_FAILED, dbA.attachmentDao().get(id)!!.state)
        assertTrue(sent.isEmpty())
    }

    @Test fun morceau_modifie_refuse() = runBlocking {
        thread(dbA); thread(dbB)
        val mesh = FakeMesh()
        val (id, job) = post(dbA, mesh).send("fil", jpeg(50_000), photo(400, 300))
        job.join()
        // Un nœud malveillant modifie les morceaux après coup.
        mesh.boxes.values.forEach { l -> l.replaceAll { b -> b.copyOf().also { it[it.size - 20] = (it[it.size - 20].toInt() xor 1).toByte() } } }
        val b = post(dbB, mesh)
        dbB.runInTransactionSuspend { b.receive("fil", "peer", sent.single().second) }
        b.download(id).join()
        assertEquals(ATT_DOWNLOAD_FAILED, dbB.attachmentDao().get(id)!!.state)
        assertNull(dbB.attachmentDao().data(id))
    }

    @Test fun envoi_interrompu_par_le_verrouillage_passe_en_echec() = runBlocking {
        thread(dbA)
        // Session précédente coupée en plein dépôt : la ligne est restée « en cours ».
        val id = "0011"
        dbA.messageDao().insert(app.calc.scientific.data.MessageEntity(id, "fil", "me", "Photo", 1, 0))
        dbA.attachmentDao().insert(app.calc.scientific.data.AttachmentEntity(id, "fil", ByteArray(32), 1, ByteArray(32), 0, 1000, 10, 10, ATT_UPLOADING, jpeg(1000), 1))
        post(dbA, FakeMesh()).recover()
        assertEquals(ATT_UPLOAD_FAILED, dbA.attachmentDao().get(id)!!.state)
    }

    @Test fun vecteurs_du_noyau() {
        val json = JSONObject(InstrumentationRegistry.getInstrumentation().context.assets.open("core-vectors/attachment-v1.json").bufferedReader().readText())
        val vectors = json.getJSONArray("vectors")
        for (i in 0 until vectors.length()) {
            val v = vectors.getJSONObject(i)
            val bucket = org.corekit.AttachmentBucket.valueOf(v.getString("bucket"))
            assertEquals(v.getInt("chunk_count"), org.corekit.attachmentChunkCount(v.getLong("plaintext_len").toULong(), bucket).toInt())
            val shas = v.getJSONArray("chunk_sha256")
            assertEquals(v.getInt("chunk_count"), shas.length())
            // Morceaux complets fournis (cas de 1 000 o) : index lu dans l'en-tête, empreinte, taille.
            for ((field, expectedIndex) in listOf("first_chunk" to 0, "last_chunk" to shas.length() - 1)) {
                if (!v.has(field)) continue
                val blob = hex(v.getString(field))
                assertEquals(json.getInt("chunk_blob_len"), blob.size)
                assertEquals(expectedIndex, attachmentChunkIndex(blob).toInt())
                assertEquals(shas.getString(expectedIndex), MessageDigest.getInstance("SHA-256").digest(blob).joinToString("") { "%02x".format(it) })
            }
        }
    }

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}

private suspend fun AppDatabase.runInTransactionSuspend(block: suspend () -> Unit) = withTransaction { block() }
