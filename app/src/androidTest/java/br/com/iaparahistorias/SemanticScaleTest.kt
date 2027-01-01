package br.com.iaparahistorias

import android.os.Bundle
import android.os.Debug
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

class SemanticScaleTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext

    // A carga usa vetores sintéticos reproduzíveis. A consulta usa inferência local real.
    private suspend fun seed(room: Stories, book: Long, start: Int, end: Int, model: EmbeddingModel) {
        val random = Random(start)
        room.withTransaction {
            val sql = room.openHelper.writableDatabase
            for (id in start + 1..end) {
                val text = "Registro do reino $id"
                val body = "\n$text"
                val vector = ByteBuffer.allocate(model.dimension * 4).order(ByteOrder.LITTLE_ENDIAN)
                repeat(model.dimension) { vector.putFloat(random.nextFloat() - 0.5f) }
                sql.execSQL("""INSERT INTO Entry(id,book,kind,title,text,status,category,image,number,parent,time,usage,original)
                    VALUES(?,?,'Memória','',?,'Oficial','','',0,0,0,'','')""", arrayOf<Any>(id, book, text))
                sql.execSQL("INSERT INTO Passage(rowid,owner,body) VALUES(?,?,?)", arrayOf<Any>(id, id, body))
                sql.execSQL("""INSERT INTO Embedding(id,book,hash,model,version,dimension,vector,state)
                    VALUES(?,?,?,?,?,?,?,'READY')""",
                    arrayOf<Any>(id, book, sha256(body.toByteArray()), model.name, model.version, model.dimension, vector.array()))
                sql.execSQL("INSERT INTO EmbeddingSource(passage,embedding,revision) VALUES(?,?,0)", arrayOf(id, id))
            }
        }
    }

    @Test fun scaleAndCancellation() = runBlocking {
        val room = Room.inMemoryDatabaseBuilder(app, Stories::class.java).build()
        try {
            val book = room.library().saveBook(Book(title = "Reino", summary = "", genre = "", style = "", cover = ""))
            val model = LocalEmbeddings(app.assets).model
            var inference = 0L
            var comparisons = 0L
            var batches = 0
            val search = SemanticMemorySearch(room, {
                val local = LocalEmbeddings(app.assets)
                object : EmbeddingProvider by local {
                    override suspend fun embed(texts: List<String>): List<FloatArray> {
                        val start = System.nanoTime()
                        return local.embed(texts).also { inference += System.nanoTime() - start }
                    }
                }
            }) { elapsed ->
                comparisons += elapsed
                batches++
            }
            val hybrid = HybridMemorySearch(room, search, timeoutMs = 30000)
            var previous = 0
            for (size in listOf(100, 1000, 5000, 10000)) {
                seed(room, book, previous, size, model)
                previous = size
                val query = "Quem guardou o tesouro do reino?"
                val reference = search.search(book, query, 10)
                assertEquals(10, reference.size)
                val pss = Debug.getPss()
                inference = 0L
                comparisons = 0L
                batches = 0
                val start = System.nanoTime()
                repeat(5) { assertEquals(reference, search.search(book, query, 10)) }
                val total = System.nanoTime() - start
                assertEquals(5 * ((size + 127) / 128), batches)
                val delta = Debug.getPss() - pss
                val status = "size=$size embeddingMs=${inference / 5e6} compareMs=${comparisons / 5e6} " +
                    "totalMs=${total / 5e6} deltaKiB=$delta"
                InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("scale", status) })
                val warm = hybrid.search(book, query)
                val before = Debug.getPss()
                val startedAt = System.nanoTime()
                val samples = List(3) { hybrid.search(book, query) }
                val totalMs = (System.nanoTime() - startedAt) / 3e6
                val change = Debug.getPss() - before
                assertTrue(samples.all { !it.fallback && it.matches == warm.matches && it.context.length <= 16000 })
                val hybridStatus = "size=$size textMs=${samples.sumOf { it.textNs } / 3e6} " +
                    "semMs=${samples.sumOf { it.semanticNs } / 3e6} fusionMs=${samples.sumOf { it.fusionNs } / 3e6} " +
                    "totalMs=$totalMs deltaKiB=$change context=${warm.context.length}"
                InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("hybridScale", hybridStatus) })
            }
            val started = CompletableDeferred<Unit>()
            val interrupted = SemanticMemorySearch(room, { LocalEmbeddings(app.assets) }) { started.complete(Unit) }
            val task = async { HybridMemorySearch(room, interrupted).search(book, "tesouro") }
            withTimeout(5000) { started.await() }
            val start = System.nanoTime()
            task.cancelAndJoin()
            assertTrue(task.isCancelled)
            val cancel = (System.nanoTime() - start) / 1e6
            InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putDouble("cancelMs", cancel) })
        } finally {
            room.close()
        }
    }
}
