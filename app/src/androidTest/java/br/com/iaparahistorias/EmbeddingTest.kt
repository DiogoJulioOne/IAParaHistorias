package br.com.iaparahistorias

import android.os.Debug
import android.os.SystemClock
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.UUID
import java.nio.ByteBuffer
import java.nio.ByteOrder

class EmbeddingTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val path = UUID.randomUUID().toString()
    private lateinit var room: Stories
    private val db get() = room.library()
    private val vectors get() = room.embeddings()
    private val provider = LocalEmbeddings(app.assets)
    private val model = provider.model

    @Before fun open() {
        room = Room.databaseBuilder(app, Stories::class.java, path).build()
    }

    @After fun close() {
        provider.close()
        room.close()
        app.deleteDatabase(path)
    }

    private suspend fun story() = db.saveBook(Book(title = "Porto", summary = "", genre = "", style = "", cover = ""))
    private suspend fun pending(book: Long) = vectors.pending(book, model.name, model.version, model.dimension, 50)
    private fun count(book: Long): Int =
        room.openHelper.readableDatabase.query("SELECT count(*) FROM Embedding WHERE book=?", arrayOf(book))
            .use { it.moveToFirst(); it.getInt(0) }

    @Test fun localPortugueseInference() = runBlocking {
        val startRam = Debug.getPss()
        val start = SystemClock.elapsedRealtimeNanos()
        provider.initialize()
        val ready = SystemClock.elapsedRealtimeNanos()
        val samples = listOf("A rainha guardou a chave do castelo.", "A espada caiu no rio.",
            "Uma tempestade atingiu a aldeia.", "O segredo da família foi revelado.")
        val first = provider.embed(samples)
        val warm = SystemClock.elapsedRealtimeNanos()
        val batch = provider.embed(List(32) { samples[it % samples.size].repeat(12) })
        val end = SystemClock.elapsedRealtimeNanos()
        val finalRam = Debug.getPss()
        assertEquals(4, first.size)
        assertEquals(32, batch.size)
        for (v in first + batch) {
            assertEquals(64, v.size)
            assertTrue(v.all { it.isFinite() })
            assertEquals(1.0, v.sumOf { it.toDouble() * it }, 0.0001)
        }
        assertFalse(first[0].contentEquals(first[1]))
        assertArrayEquals(first[0], provider.embed(listOf(samples[0])).first(), 0f)
        provider.close()
        assertTrue(runCatching { provider.embed(samples) }.isFailure)
        provider.initialize()
        assertArrayEquals(first[0], provider.embed(listOf(samples[0])).first(), 0f)
        val result = android.os.Bundle()
        result.putString("embeddingMetrics", "initMs=${(ready-start)/1e6} firstBatchMs=${(warm-ready)/1e6} " +
            "perPassageMs=${(end-warm)/32e6} pssDeltaKiB=${finalRam-startRam}")
        InstrumentationRegistry.getInstrumentation().sendStatus(0, result)
    }

    @Test fun duplicatesAndRevisions() = runBlocking {
        val a = story()
        val b = story()
        val entry = Entry(book = a, kind = MEMORY, title = "Chave", text = "Chave de ouro", status = OFFICIAL)
        val original = db.save(entry)
        db.save(entry.copy(status = DRAFT))
        db.save(entry.copy(book = b))
        db.save(entry.copy(status = DISCARDED))
        db.save(entry.copy(status = REVIEW))
        val passages = pending(a)
        assertEquals(2, passages.size)
        val indexer = EmbeddingIndexer(vectors, provider)
        indexer.index(a)
        assertEquals(1, count(a))
        assertTrue(db.all(a).any { it.status == DRAFT })
        assertEquals(0, count(b))
        val result = vectors.ready(a, passages[0].passage, model.name, model.version, model.dimension)!!
        assertEquals(256, result.vector.size)
        val floats = ByteBuffer.wrap(result.vector).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        assertEquals(64, floats.remaining())
        assertNull(vectors.ready(b, passages[0].passage, model.name, model.version, model.dimension))
        assertNull(vectors.ready(a, passages[0].passage, model.name, "other", model.dimension))
        assertNull(vectors.ready(a, passages[0].passage, model.name, model.version, 32))
        room.close()
        open()
        assertTrue(pending(a).isEmpty())
        assertEquals(1, count(a))
        assertTrue(db.candidates(a, "ouro").memory.any { it.body.contains("ouro") })
        val revised = db.save(original.copy(text = "Chave de prata", status = "Corrigida"))
        assertEquals(1, pending(a).size)
        assertNull(vectors.ready(a, passages[0].passage, model.name, model.version, model.dimension))
        indexerForCurrentRoom().index(a)
        assertEquals(2, count(a))
        db.save(revised.copy(status = DISCARDED))
        assertEquals(1, count(a))
        assertTrue(pending(a).isEmpty())
        indexerForCurrentRoom().index(b)
        assertEquals(1, count(b))
        db.removeBook(db.book(a)!!)
        assertEquals(0, count(a))
        assertEquals(1, count(b))
        assertEquals(OFFICIAL, db.all(b).single().status)
    }

    private fun indexerForCurrentRoom() = EmbeddingIndexer(vectors, provider)

    @Test fun chapterReusesUnaffectedPassages() = runBlocking {
        val id = story()
        val chapter = db.save(Entry(book = id, kind = CHAPTER, title = "Ouro", status = OFFICIAL,
            text = "a torre ".repeat(270) + "Porto"))
        val indexer = indexerForCurrentRoom()
        val initial = pending(id).size
        assertTrue(initial >= 3)
        indexer.index(id)
        db.save(chapter.copy(text = chapter.text.replace("Porto", "Cidade")), true)
        assertEquals(1, pending(id).size)
        indexer.index(id)
        assertTrue(pending(id).isEmpty())
        assertEquals(1, db.versions(id, chapter.id).size)
    }

    @Test fun interruptedBatchResumesAndStaleResultsAreRejected() = runBlocking {
        val id = story()
        repeat(10) { db.save(Entry(book = id, kind = MEMORY, title = "Porto $it", text = "Chave $it", status = OFFICIAL)) }
        val old = pending(id).first()
        val pause = CompletableDeferred<Unit>()
        val simulated = object : EmbeddingProvider {
            override val model = this@EmbeddingTest.model
            var calls = 0
            override suspend fun initialize() {}
            override suspend fun embed(texts: List<String>): List<FloatArray> {
                if (++calls == 2) {
                    pause.complete(Unit)
                    awaitCancellation()
                }
                return texts.map { FloatArray(model.dimension) { 0.125f } }
            }
            override fun close() {}
        }
        val task = launch { EmbeddingIndexer(vectors, simulated).index(id) }
        withTimeout(5000) { pause.await() }
        task.cancelAndJoin()
        assertEquals(8, count(id))
        assertEquals(2, pending(id).size)
        val cached = vectors.ready(id, old.passage, model.name, model.version, model.dimension)!!
        val changed = db.all(id).first()
        db.save(changed.copy(text = "Novo porto"))
        vectors.commit(id, listOf(IndexedItem(old, cached)))
        assertEquals(7, count(id))
        indexerForCurrentRoom().index(id)
        assertEquals(10, count(id))
        assertTrue(pending(id).isEmpty())
    }

    @Test fun unavailableModelKeepsFtsAndPendingWork() = runBlocking {
        val id = story()
        db.save(Entry(book = id, kind = MEMORY, text = "O medalhão de âmbar", status = OFFICIAL))
        val broken = LocalEmbeddings { byteArrayOf(1, 2) }
        assertTrue(runCatching { EmbeddingIndexer(vectors, broken).index(id) }.isFailure)
        assertEquals(1, pending(id).size)
        assertTrue(db.candidates(id, "âmbar").memory.any { it.body.contains("medalhão") })
        val busy = MutableStateFlow(true)
        val task = launch { indexerForCurrentRoom().observe(busy) }
        delay(150)
        assertEquals(0, count(id))
        busy.value = false
        withTimeout(5000) { vectors.pendingBook(model.name, model.version, model.dimension).first { it == null } }
        task.cancelAndJoin()
        assertEquals(1, count(id))
    }
}
