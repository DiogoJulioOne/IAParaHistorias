package br.com.iaparahistorias

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
class Studio internal constructor(app: Application, val db: Library, provider: AIProvider) : AndroidViewModel(app) {
    constructor(app: Application) : this(app, Room.databaseBuilder(app, Stories::class.java, "literatura.db").addMigrations(migration, continuityMigration, openingMigration).build().library(),
        GeminiProvider(ApiKeyStore(app)::read))

    private val engine = NarrativeEngine(provider)
    private fun modelFor(task: String): String {
        val preference = if (task == MEMORY) preferences.getString("memory", null)
            else preferences.getString("directModel", null) ?: preferences.getString("model", null)
        return selectedModel(preference)
    }
    val books = db.books().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val preferences = app.getSharedPreferences("configuracao", 0)
    val lastContext = mutableMapOf<Long, String>()
    val running = MutableStateFlow(false)
    private val writes = Mutex()
    private var generation: Job? = null


    private val recovered = viewModelScope.launch { db.recoverInterrupted() }

    fun create(book: Book, universe: String, player: Entry?, onCreated: (Book) -> Unit) {
        if (running.value) return
        running.value = true
        viewModelScope.launch {
            try {
                recovered.join()
                val saved = db.createStory(book, universe, player, modelFor(OPENING))
                onCreated(saved)
                ask(saved, "Inicie a história com os dados cadastrados.", OPENING, 350,
                    viewer = if (saved.mode == IMMERSIVE) PUBLIC else "", initial = true)
            } finally {
                if (activeId == null) running.value = false
            }
        }
    }

    fun save(item: Entry, snapshot: Boolean = false) = viewModelScope.launch {
        writes.withLock { db.save(item, snapshot) }
    }

    @Volatile private var activeId: String? = null

    fun cancel() {
        activeId = null
        generation?.cancel()
    }

    fun ask(book: Book, prompt: String, mode: String, words: Int, source: String = "",
            target: Long = 0, start: Int = 0, end: Int = 0, original: String = "", viewer: String = "", initial: Boolean = false) {
        if ((running.value && !initial) || prompt.isBlank()) return
        val id = java.util.UUID.randomUUID().toString()
        activeId = id
        running.value = true
        val model = modelFor(mode)
        generation = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            var response: Entry? = null
            var base: SceneState? = null
            val text = StringBuilder()
            var status = "Interrompida"
            var patch: Patch? = null
            try {
                recovered.join()
                val candidates = writes.withLock {
                    val snapshot = db.candidates(book.id, prompt, viewer)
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
                val stream = GenerationStream(id, candidates.state)
                var last = 0L
                turn.events.collect { event ->
                    ensureActive()
                    if (activeId != id) throw CancellationException()
                    val chunk = stream.receive(id, event)
                    if (chunk.isNotEmpty()) {
                        text.append(chunk)
                        if (System.currentTimeMillis() - last > 120) {
                            db.save(response!!.copy(text = text.toString()))
                            last = System.currentTimeMillis()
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
                            db.finish(base!!, item.copy(text = text.toString(), status = finalStatus), patch) { activeId == id && finalStatus == SUGGESTION }
                        }
                    } finally {
                        activeId = null
                        running.value = false
                    }
                }
            }
        }
    }
}
