package br.com.iaparahistorias

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
internal data class GenerationTiming(
    val contextChars: Int,
    val preparationMs: Long,
    val firstFragmentMs: Long?,
    val totalMs: Long
)

class Studio internal constructor(app: Application, val db: Library, provider: AIProvider) : AndroidViewModel(app) {
    constructor(app: Application) : this(app, Room.databaseBuilder(app, Stories::class.java, "literatura.db")
        .addMigrations(migration, continuityMigration, openingMigration, memoryMigration, embeddingMigration, summaryMigration).build())

    private constructor(app: Application, room: Stories) :
        this(app, room.library(), GeminiProvider(ApiKeyStore(app)::read)) {
        viewModelScope.launch(Dispatchers.IO) {
            EmbeddingIndexer(room.embeddings(), LocalEmbeddings(app.assets)).observe(running)
        }
        viewModelScope.launch(Dispatchers.IO) {
            NarrativeSummaries(room).observe(activeBook, running)
        }
    }

    internal val activeBook = MutableStateFlow<Long?>(null)
    private val engine = NarrativeEngine(provider)
    private val extractor = MemoryExtractor(provider)
    private val extraction = Mutex()
    private fun modelFor(task: String): String {
        val preference = if (task == MEMORY) preferences.getString("memory", null)
            else preferences.getString("directModel", null) ?: preferences.getString("model", null)
        return selectedModel(preference)
    }
    val books = db.books().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val preferences = app.getSharedPreferences("configuracao", 0)
    val lastContext = mutableMapOf<Long, String>()
    internal val timings = mutableMapOf<Long, GenerationTiming>()
    val running = MutableStateFlow(false)
    private val writes = Mutex()
    private var generation: Job? = null
    private var generatingBook: Long? = null
    val responseWords get() = preferences.getInt("responseWords", 1500).coerceIn(1, 30000)


    private val recovered = viewModelScope.launch { db.recoverInterrupted() }

    fun create(book: Book, universe: String, player: Entry?, onCreated: (Book) -> Unit) {
        if (running.value) return
        running.value = true
        viewModelScope.launch {
            try {
                recovered.join()
                val saved = db.createStory(book, universe, player, modelFor(OPENING))
                onCreated(saved)
                ask(saved, "Inicie a história com os dados cadastrados.", OPENING, responseWords,
                    viewer = if (saved.mode == IMMERSIVE) PUBLIC else "", initial = true)
            } finally {
                if (activeId == null) running.value = false
            }
        }
    }

    fun save(item: Entry, snapshot: Boolean = false) = viewModelScope.launch {
        val saved = writes.withLock { db.save(item, snapshot) }
        if (saved.kind == CHAPTER && saved.status == OFFICIAL && saved.usage.isBlank()) {
            val book = db.book(saved.book) ?: return@launch
            scheduleMemory(book, CHAPTER, saved.id)
        }
    }

    @Volatile private var activeId: String? = null

    fun continueStory(book: Book, viewer: String = "") {
        ask(book, "Continue de onde paramos.", CHAT, responseWords, viewer = viewer)
    }

    suspend fun deleteBook(book: Book) {
        if (generatingBook == book.id) {
            val pending = generation
            cancel()
            pending?.join()
        }
        writes.withLock {
            db.removeBook(book)
            lastContext.remove(book.id)
            timings.remove(book.id)
        }
    }

    fun cancel() {
        activeId = null
        generation?.cancel()
    }

    private fun scheduleMemory(book: Book, task: String, answerId: Long) {
        if (task !in listOf(CHAT, OPENING, "Escrever", CHAPTER)) return
        viewModelScope.launch(Dispatchers.IO) {
            extraction.withLock {
                try {
                    val pending = if (task == CHAPTER) listOfNotNull(db.get(book.id, answerId))
                        else db.pendingTurns(book.id)
                    val answer = pending.firstOrNull() ?: return@withLock
                    if (answer.id != answerId || answer.usage.isNotBlank() ||
                        (task == CHAPTER && answer.status != OFFICIAL)) return@withLock
                    val sources = pending.takeWhile { it.audience == answer.audience }.reversed()
                    if (sources.size < 3 && answer.text.length < 600 && task !in listOf("Escrever", CHAPTER)) return@withLock
                    val base = db.state(book.id) ?: return@withLock
                    val cast = db.entities(book.id).filter { it.isCurrent() &&
                        (book.mode != IMMERSIVE || it.kind == PLAYER || it.audience in listOf(PUBLIC, answer.audience)) }
                    val batch = extractor.extract(book, sources, cast, modelFor(MEMORY))
                    ensureActive()
                    db.consolidate(base, sources, batch)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Uma extração inválida ou indisponível não altera a história nem a resposta.
                }
            }
        }
    }

    fun ask(book: Book, prompt: String, mode: String, words: Int, source: String = "",
            target: Long = 0, start: Int = 0, end: Int = 0, original: String = "", viewer: String = "", initial: Boolean = false) {
        if ((running.value && !initial) || prompt.isBlank()) return
        activeBook.value = book.id
        val id = java.util.UUID.randomUUID().toString()
        activeId = id
        generatingBook = book.id
        running.value = true
        val model = modelFor(mode)
        generation = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val started = android.os.SystemClock.elapsedRealtime()
            var prepared = 0L
            var first: Long? = null
            var contextSize = 0
            var response: Entry? = null
            var base: SceneState? = null
            val text = StringBuilder()
            var status = "Interrompida"
            var patch: Patch? = null
            try {
                recovered.join()
                val candidates = writes.withLock {
                    if (db.book(book.id) == null) return@launch
                    val snapshot = withContext(Dispatchers.Default) {
                        db.candidates(book.id, prompt, viewer, opening = mode == OPENING)
                    }
                    base = snapshot.state
                    if (target != 0L) requireNotNull(db.get(book.id, target))
                    val audience = viewer.ifBlank { PUBLIC }
                    if (mode == OPENING) {
                        if (!initial && !db.retryOpening(book.id, model)) return@launch
                        response = requireNotNull(db.opening(book.id))
                    } else {
                        db.save(Entry(book = book.id, kind = CHAT, title = "Você", text = prompt,
                            status = mode, audience = audience))
                        response = db.save(Entry(book = book.id, kind = CHAT, title = model,
                            status = "Gerando", audience = audience, origin = model, category = mode,
                            parent = target, number = start, image = end.toString(), original = original))
                    }
                    snapshot
                }
                val limit = preferences.getInt("limit", 16000)
                val turn = withContext(Dispatchers.Default) {
                    engine.generate(candidates, model, mode, prompt, words, source, viewer, limit,
                        preferences.getString("writing", "").orEmpty())
                }
                lastContext[book.id] = turn.context
                contextSize = turn.context.length
                prepared = android.os.SystemClock.elapsedRealtime() - started
                val stream = GenerationStream(id, candidates.state)
                var last = 0L
                turn.events.collect { event ->
                    ensureActive()
                    if (activeId != id) throw CancellationException()
                    val chunk = stream.receive(id, event)
                    if (chunk.isNotEmpty()) {
                        text.append(chunk)
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (first == null && chunk.isNotBlank()) first = now - started
                        if (last == 0L || now - last >= 250) {
                            db.save(response!!.copy(text = text.toString()))
                            last = now
                        }
                    }
                }
                patch = stream.completed()
                if (candidates.active?.kind == CHAPTER && turn.intent == IntentKind.CONTINUE) {
                    response = response!!.copy(category = "Continuar", parent = candidates.active.id,
                        original = candidates.active.text)
                }
                status = SUGGESTION
            } catch (cancelled: CancellationException) {
                status = "Cancelada"
                throw cancelled
            } catch (failure: ProviderError) {
                status = "Falha · ${failureMessage(failure.reason)}"
            } catch (failure: Exception) {
                status = "Falha · A resposta foi interrompida. Tente novamente."
            } finally {
                withContext(NonCancellable) {
                    try {
                        val item = response
                        if (item != null) writes.withLock {
                            val finalStatus = if (activeId != id) "Cancelada" else status
                            val accepted = db.finish(base!!, item.copy(text = text.toString(), status = finalStatus), patch) { activeId == id && finalStatus == SUGGESTION }
                            if (accepted) scheduleMemory(book, mode, item.id)
                        }
                    } finally {
                        timings[book.id] = GenerationTiming(contextSize, prepared, first,
                            android.os.SystemClock.elapsedRealtime() - started)
                        generatingBook = null
                        activeId = null
                        running.value = false
                    }
                }
            }
        }
    }
}
