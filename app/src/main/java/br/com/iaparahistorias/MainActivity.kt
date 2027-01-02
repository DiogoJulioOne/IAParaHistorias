package br.com.iaparahistorias

import android.app.*
import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.BitmapFactory
import android.os.Bundle
import android.text.InputType
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.*
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import java.text.DateFormat
import java.util.*

class MainActivity : ComponentActivity() {
    private val vm by viewModels<Studio>()
    private var book: Book? = null
    private var restore: Long? = null
    private var section = CHAT
    private var page: String? = null
    private var collection: Job? = null
    private var draft = mutableMapOf<Long, String>()
    private val list by lazy { findViewById<RecyclerView>(R.id.list) }
    private val prompt by lazy { findViewById<EditText>(R.id.prompt) }
    private val words by lazy { findViewById<EditText>(R.id.words) }
    private val mode by lazy { findViewById<Spinner>(R.id.mode) }
    private val action by lazy { findViewById<Button>(R.id.action) }
    private val tabs by lazy { findViewById<LinearLayout>(R.id.tabs) }
    private val cards = Cards()
    private var picture: ((String) -> Unit)? = null
    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val target = newPrivateFile()
            try {
                contentResolver.openInputStream(uri)!!.use { input ->
                    target.outputStream().use { input.copyTo(it) }
                }
                picture?.invoke(target.path)
            } catch (error: Exception) {
                notice("Não foi possível abrir a imagem.")
            }
        }
    }

    private var home = true
    private var filter = ""
    private var perspective = ""
    private var items: List<Any> = emptyList()
    private val query by lazy { findViewById<EditText>(R.id.filter) }
    private val dark get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private fun dp(size: Int) = (size * resources.displayMetrics.density).toInt()

    override fun attachBaseContext(base: Context) {
        val config = Configuration(base.resources.configuration)
        val night = base.appSettings().getBoolean("dark", false)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        super.attachBaseContext(base.createConfigurationContext(config))
    }

    override fun onCreate(state: Bundle?) {
        home = state?.getBoolean("home") ?: true
        filter = state?.getString("filter").orEmpty()
        perspective = state?.getString("viewer").orEmpty()
        super.onCreate(state)
        restore = state?.getLong("book")?.takeIf { it > 0 }
        setContentView(R.layout.main)
        lifecycleScope.launch {
            updates.state.collect { showUpdateIfNeeded(it) }
        }
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { view, insets ->
            val area = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.updatePadding(top = area.top, bottom = area.bottom)
            insets
        }
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = cards
        list.itemAnimator = null
        mode.options(listOf(CHAT, "Planejar", "Analisar", "Escrever", MEMORY))
        findViewById<ImageButton>(R.id.menu).setOnClickListener {
            when {
                page != null -> closePage()
                home -> openSettingsPage()
                book == null || section == MEMORY -> query.requestFocus()
                else -> options()
            }
        }
        findViewById<View>(R.id.back).setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        query.doAfterTextChanged { render() }
        setupHome()
        buildNav()
        findViewById<ImageButton>(R.id.navGear).setOnClickListener { openSettingsPage() }
        findViewById<ImageButton>(R.id.navProfile).setOnClickListener { profileDialog() }
        if (state == null) offerGeminiKey()
        words.setText(vm.responseWords.toString())
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    page != null -> closePage()
                    home -> finish()
                    book == null -> { home = true; navigate(null) }
                    section != CHAT -> navigate(book)
                    else -> navigate(null)
                }
            }
        })
        lifecycleScope.launch {
            vm.books.collect { books ->
                val id = book?.id ?: restore
                if (books.isNotEmpty()) restore = null
                val current = books.find { it.id == id }
                if (book?.id != current?.id) navigate(current, state?.getString("tab") ?: CHAT)
                book = current
                if (current == null) show(books)
                refreshContinue()
            }
        }
        lifecycleScope.launch { vm.running.collect { updateAction() } }
        navigate(null)
        if (state == null && intent?.getBooleanExtra(UpdateNotifications.EXTRA_OPEN_UPDATE, false) == true) {
            intent.removeExtra(UpdateNotifications.EXTRA_OPEN_UPDATE)
            updates.openOfferIfAvailable()
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(UpdateNotifications.EXTRA_OPEN_UPDATE, false)) {
            intent.removeExtra(UpdateNotifications.EXTRA_OPEN_UPDATE)
            updates.openOfferIfAvailable()
        }
    }

    override fun onStart() {
        super.onStart()
        UpdateForeground.active = true
        updates.checkIfDue()
    }

    override fun onStop() {
        UpdateForeground.active = false
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("home", home)
        outState.putString("viewer", perspective)
        outState.putString("filter", filter)
        outState.putLong("book", book?.id ?: 0)
        outState.putString("tab", section)
    }

    private var continueCard: View? = null
    private var continueLabel: TextView? = null
    private var continueTitle: TextView? = null
    private var continueInfo: TextView? = null
    private var continueCover: ImageView? = null
    private var continueProgress: ProgressBar? = null
    private var homeMode = AUTHOR
    private val homeModeCards = mutableListOf<Pair<String, LinearLayout>>()

    private fun setupHome() {
        val choices = findViewById<LinearLayout>(R.id.choices)
        choices.addView(ImageView(this).apply {
            setImageResource(R.drawable.libra_hero)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
        }, LinearLayout.LayoutParams(-1, -2))
        choices.addView(TextView(this).apply {
            text = "O que vamos criar hoje?"
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.libra_gold))
            setPadding(0, dp(14), 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        modes.forEachIndexed { index, name ->
            val icon = when (name) {
                AUTHOR -> R.drawable.ic_modo_autor
                NARRATOR -> R.drawable.ic_modo_narrador
                else -> R.drawable.ic_modo_imersivo
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.libra_mode_card)
                minimumHeight = dp(104)
                isClickable = true
                isFocusable = true
                setPadding(dp(8), dp(10), dp(8), dp(10))
                setOnClickListener { homeMode = name; renderHomeModes() }
            }
            card.addView(ImageView(this).apply {
                setImageResource(icon)
                imageTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.libra_gold))
            }, LinearLayout.LayoutParams(dp(28), dp(28)))
            card.addView(TextView(this).apply {
                text = name
                textSize = 14f
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                setTextColor(getColor(R.color.libra_text))
                setPadding(0, dp(6), 0, 0)
            })
            homeModeCards.add(name to card)
            row.addView(card, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (index > 0) marginStart = dp(8)
            })
        }
        choices.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(14)
            bottomMargin = dp(4)
        })
        val label = TextView(this).apply {
            text = "Continue sua aventura"
            textSize = 15f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setTextColor(getColor(R.color.libra_gold))
            setPadding(dp(2), 0, 0, dp(8))
        }
        choices.addView(label, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        continueLabel = label
        val cover = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundResource(R.drawable.libra_thumb)
            clipToOutline = true
        }
        val title = TextView(this).apply {
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textSize = 16f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(getColor(R.color.libra_text))
        }
        val info = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(getColor(R.color.libra_gold))
        }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(6))
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.libra_gold))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x33FFFFFF)
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(info)
            addView(progress)
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.libra_panel)
            setPadding(dp(12), dp(12), dp(16), dp(12))
            minimumHeight = dp(92)
            isClickable = true
            isFocusable = true
        }
        card.addView(cover, LinearLayout.LayoutParams(dp(64), dp(76)).apply { marginEnd = dp(12) })
        card.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        choices.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(8)
            bottomMargin = dp(18)
        })
        choices.addView(Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            text = "✦  Criar no Estúdio"
            isAllCaps = false
            textSize = 16f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setTextColor(android.graphics.Color.WHITE)
            minimumWidth = 0
            minimumHeight = dp(56)
            setBackgroundResource(R.drawable.libra_studio_button)
            setOnClickListener { editBook(null, homeMode) }
        }, LinearLayout.LayoutParams(-1, dp(56)).apply { bottomMargin = dp(8) })
        choices.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
        continueCard = card
        continueTitle = title
        continueInfo = info
        continueCover = cover
        continueProgress = progress
        renderHomeModes()
        refreshContinue()
    }

    private fun renderHomeModes() {
        for ((name, card) in homeModeCards) {
            val on = name == homeMode
            card.isSelected = on
            card.alpha = if (on) 1f else 0.88f
        }
    }

    private fun goHome() {
        home = true
        navigate(null)
    }

    private fun buildNav() {
        val nav = findViewById<LinearLayout>(R.id.regnumNav)
        fun navItem(key: String, label: String, icon: Int, run: () -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                tag = key
                setOnClickListener { run() }
            }
            item.addView(ImageView(this).apply {
                setImageResource(icon)
                alpha = 0.55f
            }, LinearLayout.LayoutParams(dp(26), dp(26)))
            item.addView(TextView(this).apply {
                text = label
                textSize = 11f
                setTextColor(getColor(R.color.regnum_muted))
            })
            nav.addView(item, LinearLayout.LayoutParams(0, -2, 1f))
        }
        navItem("home", "Início", R.drawable.nav_ic_home) { goHome() }
        navItem("library", "Biblioteca", R.drawable.nav_ic_library) { library("") }
        navItem("studio", "Estúdio", R.drawable.nav_ic_studio) { editBook(null, homeMode) }
        navItem("settings", "IA", R.drawable.nav_ic_ai) { settings() }
    }

    private fun updateNav(visible: Boolean, active: String?, homeScreen: Boolean = false) {
        val nav = findViewById<LinearLayout>(R.id.regnumNav)
        nav.isVisible = visible
        findViewById<View>(R.id.navDivider).isVisible = visible && !homeScreen
        findViewById<View>(R.id.homeArt).isVisible = homeScreen
        findViewById<View>(R.id.navScrim).isVisible = homeScreen
        nav.setBackgroundColor(if (homeScreen) 0xB3160E28.toInt() else getColor(R.color.regnum_nav))
        if (!visible) return
        val idle = if (homeScreen) R.color.libra_muted else R.color.regnum_muted
        for (i in 0 until nav.childCount) {
            val item = nav.getChildAt(i) as LinearLayout
            val on = item.tag == active
            (item.getChildAt(0) as ImageView).alpha = if (on) 1f else 0.55f
            (item.getChildAt(1) as TextView).setTextColor(
                getColor(if (on) R.color.regnum_gold else idle))
        }
    }

    private fun refreshContinue() {
        val card = continueCard ?: return
        val title = continueTitle ?: return
        val info = continueInfo ?: return
        val cover = continueCover ?: return
        val latest = vm.books.value.firstOrNull()
        cover.imageTintList = null
        val has = latest != null
        continueLabel?.isVisible = has
        card.isVisible = has
        if (!has) return
        card.setOnClickListener { navigate(latest) }
        title.text = latest!!.title
        info.text = latest.mode
        image(cover, latest.cover)
        if (latest.cover.isBlank()) {
            cover.isVisible = true
            cover.setImageResource(listOf(R.drawable.author, R.drawable.narrator, R.drawable.immersive)[modes.indexOf(latest.mode)])
        }
        lifecycleScope.launch {
            val chapters = vm.db.entries(latest.id, CHAPTER).first()
            val approved = chapters.count { it.status == "Aprovada" || it.status == OFFICIAL }
            val number = chapters.lastOrNull()?.number ?: 0
            if (vm.books.value.firstOrNull()?.id == latest.id) {
                info.text = if (number > 0) "${latest.mode} · Capítulo $number" else latest.mode
                continueProgress?.progress = if (chapters.isEmpty()) 0 else approved * 100 / chapters.size
            }
        }
    }

    private fun openSettingsPage() {
        page = "settings"
        home = true
        navigate(null)
        val choices = findViewById<LinearLayout>(R.id.choices)
        choices.removeAllViews()
        buildSettingsPage(choices)
        val title = findViewById<TextView>(R.id.title)
        title.text = "Ajustes"
        title.gravity = Gravity.CENTER
        title.isVisible = true
        title.setTextColor(getColor(R.color.libra_text))
        findViewById<View>(R.id.homeBar).isVisible = false
        findViewById<View>(R.id.back).isVisible = true
        updateNav(true, "settings", true)
    }

    private fun closePage() {
        if (page == null) return
        page = null
        findViewById<LinearLayout>(R.id.choices).removeAllViews()
        setupHome()
        navigate(null)
    }

    private fun profileDialog() {
        AlertDialog.Builder(this).setTitle("Perfil")
            .setMessage("Convidado\n\nSuas histórias ficam salvas neste aparelho.\nVersão ${updates.version}")
            .setPositiveButton("Fechar", null).show()
    }

    private fun buildSettingsPage(parent: LinearLayout) {
        val prefs = vm.preferences
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.libra_panel)
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        header.addView(TextView(this).apply {
            text = "Sua Coautora"
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textSize = 20f
            setTextColor(getColor(R.color.libra_text))
        })
        header.addView(TextView(this).apply {
            text = "Tom, ritmo e preferências"
            textSize = 13f
            setTextColor(getColor(R.color.libra_muted))
            setPadding(0, dp(4), 0, 0)
        })
        parent.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
        fun row(title: String, subtitle: String, action: () -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.libra_panel)
                val p = dp(16)
                setPadding(p, p, p, p)
                isClickable = true
                isFocusable = true
                setOnClickListener { action() }
            }
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            texts.addView(TextView(this).apply {
                text = title
                textSize = 16f
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                setTextColor(getColor(R.color.libra_text))
            })
            texts.addView(TextView(this).apply {
                text = subtitle
                textSize = 13f
                setTextColor(getColor(R.color.libra_muted))
                setPadding(0, dp(2), 0, 0)
            })
            item.addView(texts)
            item.addView(TextView(this).apply {
                text = "›"
                textSize = 24f
                setTextColor(getColor(R.color.libra_gold))
            })
            parent.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        fun numberDialog(title: String, value: Int, min: Int, max: Int, save: (Int) -> Unit) {
            val input = EditText(this).apply {
                setText(value.toString())
                inputType = InputType.TYPE_CLASS_NUMBER
                setBackgroundResource(R.drawable.regnum_field)
                val p = dp(14)
                setPadding(p, p, p, p)
            }
            AlertDialog.Builder(this).setTitle(title).setView(input)
                .setPositiveButton("Salvar") { _, _ ->
                    save(input.text.toString().toIntOrNull()?.coerceIn(min, max) ?: value)
                }
                .setNegativeButton("Cancelar", null).show()
        }
        row("Aparência", if (dark) "Noite encantada" else "Pergaminho antigo") {
            AlertDialog.Builder(this).setTitle("Aparência").setSingleChoiceItems(
                arrayOf("Pergaminho Antigo", "Sombrio Moderno"), if (dark) 1 else 0
            ) { dialog, index ->
                prefs.edit().putBoolean("dark", index == 1).apply()
                dialog.dismiss()
                recreate()
            }.show()
        }
        row("Leitura", "Tamanho do texto · ${prefs.getInt("font", 19)} sp") {
            numberDialog("Tamanho do texto", prefs.getInt("font", 19), 14, 30) {
                prefs.edit().putInt("font", it).apply()
                recreate()
            }
        }
        row("Respostas", "Cerca de ${vm.responseWords} palavras") {
            numberDialog("Tamanho da resposta em palavras", vm.responseWords, 1, 30000) {
                prefs.edit().putInt("responseWords", it).apply()
                words.setText(it.toString())
            }
        }
        row("Dados", "Histórias no aparelho") { backupOptions() }
        row("Atualizações", "Verificar atualizações") { updateOptions() }
        row("Chave da API do Gemini", "Conectar ou substituir") { geminiKey() }
        row("Avançado", "Modelos e contexto") { settings() }
        row("Sobre", "Versão ${updates.version}") {
            read("IAParaHistorias", "Versão ${updates.version} · Biblioteca local e coautoria com IA")
        }
    }

    private fun library(selected: String) {
        home = false
        filter = selected
        navigate(null)
    }

    private fun navigate(next: Book?, tab: String = CHAT) {
        book?.let { draft[it.id] = prompt.text.toString() }
        if (next != null) home = false
        if (book != null && next?.id != book?.id) perspective = ""
        book = next
        vm.activeBook.value = next?.id
        prompt.setText(draft[next?.id].orEmpty())
        section = tab
        collection?.cancel()
        tabs.removeAllViews()
        val title = findViewById<TextView>(R.id.title)
        title.text = when {
            home -> "LibraVelle"
            next == null -> "Minha biblioteca"
            tab == CHAT -> next.title
            tab == MEMORY -> "Meu universo"
            else -> tab
        }
        title.gravity = if (home) Gravity.START else Gravity.CENTER
        title.setTextColor(getColor(R.color.ink))
        title.setAutoSizeTextTypeUniformWithConfiguration(
            if (home) 14 else 16, if (home) 20 else 28, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        findViewById<View>(R.id.back).isVisible = !home
        findViewById<View>(R.id.homeBar).isVisible = home
        title.isVisible = !home
        findViewById<View>(R.id.headerLine).isVisible = !home
        WindowInsetsControllerCompat(window, findViewById(R.id.root)).isAppearanceLightStatusBars = !home
        window.setBackgroundDrawable(if (home) getDrawable(R.drawable.libra_night_bg)
            else getDrawable(R.drawable.paper_texture))
        val icon = findViewById<ImageButton>(R.id.menu)
        icon.setImageResource(when {
            home -> R.drawable.settings
            next == null || tab == MEMORY -> R.drawable.search
            next.mode == IMMERSIVE -> R.drawable.person
            else -> R.drawable.more
        })
        icon.contentDescription = if (home) "Configurações" else if (next == null || tab == MEMORY) "Buscar" else "Opções"
        icon.isVisible = !home
        findViewById<View>(R.id.home).isVisible = home
        updateNav(home || next == null || tab == MEMORY, when {
            home -> "home"
            next == null -> "library"
            else -> null
        }, home)
        list.isVisible = !home
        findViewById<View>(R.id.navigation).isVisible = !home && (next == null || tab != CHAT)
        findViewById<View>(R.id.chat).isVisible = next != null && tab == CHAT
        findViewById<View>(R.id.tasks).isVisible = next?.mode == AUTHOR
        findViewById<ImageView>(R.id.banner).isVisible = next?.mode == IMMERSIVE && tab == CHAT && next.cover.isNotBlank()
        if (next?.mode == IMMERSIVE && tab == CHAT) image(findViewById(R.id.banner), next.cover)
        prompt.hint = when (next?.mode) {
            IMMERSIVE -> "O que você faz?"
            NARRATOR -> "O que acontece agora?"
            else -> "Converse com a coautora…"
        }
        query.isVisible = !home && (next == null || tab == MEMORY)
        query.hint = if (next == null) "Buscar história" else "Fatos, nomes, eventos…"
        query.text.clear()
        query.clearFocus()
        updateAction()
        if (home) {
            show(emptyList())
            return
        }
        if (next == null) {
            (listOf("Todas") + modes).forEach { name ->
                val choice = tabs.button(name) { library(if (name == "Todas") "" else name) }
                chip(choice, name == filter || name == "Todas" && filter.isBlank())
            }
            show(vm.books.value)
            return
        }
        if (tab == MEMORY) {
            listOf("Todos", "Aprovada", SUGGESTION, "Corrigida", REVIEW).forEach { label ->
                tabs.button(label) { query.setText(if (label == "Todos") "" else label) }
            }
            tabs.button("Contexto") {
                val timing = vm.timings[next.id]?.let {
                    val first = it.firstFragmentMs?.let { ms -> "$ms ms" } ?: "sem texto"
                    "Contexto: ${it.contextChars} caracteres · Preparação: ${it.preparationMs} ms\n" +
                        "Primeiro trecho: $first · Tempo total: ${it.totalMs} ms\n\n"
                }.orEmpty()
                read("Contexto recuperado", timing + (vm.lastContext[next.id] ?: "Envie uma mensagem primeiro."))
            }
        } else {
            next.sections().forEach { name ->
                val button = tabs.button(name) { navigate(book, name) }
                chip(button, name == tab)
                if (name == tab) tabs.post { findViewById<HorizontalScrollView>(R.id.navigation).smoothScrollTo(button.left, 0) }
            }
        }
        collection = lifecycleScope.launch {
            vm.db.entries(next.id, tab).collect { entries ->
                show(if (next.mode == IMMERSIVE && tab in listOf(DIARY, LINKS, ITEMS))
                    entries.filter { it.visibleTo(PLAYER_ONLY) } else entries)
            }
        }
    }

    private fun chip(button: Button, active: Boolean) {
        button.setBackgroundResource(if (active) R.drawable.regnum_chip_active else R.drawable.regnum_chip)
        button.setTextColor(getColor(if (active) R.color.regnum_on_primary else R.color.regnum_text))
        button.textSize = 14f
        button.minimumWidth = 0
        button.minWidth = 0


        button.updateLayoutParams<LinearLayout.LayoutParams> { if (weight == 0f) width = dp(if (button.text.length >= 8) 96 else 78) }
    }

    private fun options() {
        val current = book ?: return
        val form = Form(when (current.mode) {
            AUTHOR -> "Opções da obra"
            NARRATOR -> "Opções da narrativa"

            else -> "Opções da aventura"
        })
        form.note(current.title)
        form.save.text = "Voltar"
        form.save.setOnClickListener { form.dialog.dismiss() }
        current.sections().forEach { label ->
            form.fields.button(if (label == CHAT && current.mode == AUTHOR) "Coautora" else label) {
                form.dialog.dismiss()
                navigate(current, label)
            }
        }
        if (current.mode == IMMERSIVE) {

            form.fields.button("Preferências da aventura") { form.dialog.dismiss(); editBook(current) }
            form.fields.button("Perspectiva da cena") {
                lifecycleScope.launch {
                    val names = vm.db.entries(current.id, CHARACTER).first().map { it.title }

                    val choices = listOf(PUBLIC) + names
                    AlertDialog.Builder(this@MainActivity).setTitle("NPC em cena")
                        .setItems(choices.toTypedArray()) { _, index ->
                            perspective = choices[index]
                            notice("Perspectiva: $perspective")
                            form.dialog.dismiss()
                        }.show()
                }
            }
            form.fields.button("O que você sabe") {
                form.dialog.dismiss()
                lifecycleScope.launch {
                    val known = vm.db.all(current.id).filter { it.kind == KNOWLEDGE && it.visibleTo(PLAYER_ONLY) }
                    read("O que você sabe", known.joinToString("\n\n") { "${it.title} · ${it.category}\n${it.text}" })
                }
            }
        }
        form.fields.button("Detalhes da história") { form.dialog.dismiss(); editBook(current) }
        form.fields.button("Configurações") { form.dialog.dismiss(); settings() }
    }

    private fun show(values: List<Any>) {
        items = values
        render()
    }

    private fun render() {
        val term = query.text.toString()
        val results = if (home) emptyList() else items.filter {
            when (it) {
                is Book -> (filter.isEmpty() || it.mode == filter) &&
                    "${it.title} ${it.genre} ${it.summary}".contains(term, true)
                is Entry -> "${it.title} ${it.text} ${it.status} ${it.category}".contains(term, true) ||
                    section == MEMORY && (it.layer().label.contains(term, true) || Recall.similar(term, "${it.title} ${it.text}"))
                else -> false
            }
        }
        val empty = findViewById<TextView>(R.id.empty)
        empty.isVisible = !home && results.isEmpty()
        empty.text = when {
            term.isNotEmpty() -> "Nenhum resultado"
            book == null -> "Crie sua primeira história"
            section == CHAT -> "Que história você quer contar?"
            else -> "Adicione um item em ${section.lowercase()}"
        }
        cards.submitList(results) {
            if (book != null && section == CHAT && results.isNotEmpty()) list.scrollToPosition(results.lastIndex)
        }
    }
    private fun updateAction() {
        val current = book
        val busy = vm.running.value
        val chatting = current != null && section == CHAT
        val continueButton = findViewById<Button>(R.id.continueStory)
        continueButton.isVisible = chatting
        continueButton.isEnabled = !busy
        val processing = findViewById<TextView>(R.id.processing)
        processing.isVisible = chatting && busy
        processing.text = "A IA está elaborando a resposta…"
        continueButton.setOnClickListener {
            if (current == null || vm.running.value || wordCount() == null) return@setOnClickListener
            val viewer = if (current.mode == IMMERSIVE) perspective.ifBlank { PUBLIC } else ""
            vm.continueStory(current, viewer)
        }
        action.isVisible = !home
        if (current == null) {
            action.setBackgroundResource(R.drawable.regnum_button)
            action.setTextColor(getColor(R.color.regnum_on_primary))
        } else {
            action.setBackgroundResource(R.drawable.primary)
            action.setTextColor(getColor(R.color.on_action))
        }
        action.text = when {
            current == null -> "+ Nova história"
            section == MEMORY -> "+ Novo registro"
            section == CHAPTER -> "+ Novo capítulo"
            section == SCENE -> "+ Nova cena"
            section != CHAT -> "+ Adicionar"
            busy -> "Cancelar geração"
            else -> "Enviar"
        }
        action.setOnClickListener {
            when {
                current == null -> editBook(null)
                section != CHAT -> createEntry(current, section)
                busy -> vm.cancel()
                prompt.text.isNotBlank() -> {
                    val count = wordCount() ?: return@setOnClickListener
                    val request = if (current.mode == AUTHOR) mode.selectedItem.toString() else CHAT
                    val viewer = if (current.mode == IMMERSIVE) perspective.ifBlank { PUBLIC } else ""
                    vm.ask(current, prompt.text.toString(), request, count, viewer = viewer)
                    prompt.text.clear()
                }
            }
        }
    }

    private fun wordCount(): Int? {
        val count = words.text.toString().toIntOrNull()
        if (count == null || count !in 1..30000) {
            notice("Escolha de 1 a 30.000 palavras.")
            return null
        }
        vm.preferences.edit().putInt("responseWords", count).apply()
        return count
    }

    private fun notice(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    private fun date(time: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))

    private fun image(view: ImageView, path: String) {
        view.isVisible = path.isNotEmpty()
        if (path.isEmpty()) return
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        options.inSampleSize = (maxOf(options.outHeight, options.outWidth) / 480).coerceAtLeast(1)
        options.inJustDecodeBounds = false
        view.setImageBitmap(BitmapFactory.decodeFile(path, options))
    }

    private inner class Cards : androidx.recyclerview.widget.ListAdapter<Any, Cards.Holder>(object : DiffUtil.ItemCallback<Any>() {
        override fun areItemsTheSame(a: Any, b: Any) = when {
            a is Book && b is Book -> a.id == b.id
            a is Entry && b is Entry -> a.id == b.id
            else -> false
        }
        override fun areContentsTheSame(a: Any, b: Any) = when {
            a is Entry && b is Entry -> a == b
            a is Book && b is Book -> a == b
            else -> false
        }
    }) {
        inner class Holder(val card: View) : RecyclerView.ViewHolder(card)
        override fun onCreateViewHolder(parent: ViewGroup, type: Int) =
            Holder(layoutInflater.inflate(R.layout.card, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val card = holder.card
            val name = card.findViewById<TextView>(R.id.name)
            val info = card.findViewById<TextView>(R.id.info)
            val body = card.findViewById<TextView>(R.id.body)
            val cover = card.findViewById<ImageView>(R.id.image)
            val configure = card.findViewById<Button>(R.id.configure)
            configure.isVisible = false
            configure.setOnClickListener(null)
            val item = getItem(position)
            when (item) {
                is Book -> {
                    name.text = item.title
                    info.text = "${item.mode} · ${item.genre}"
                    body.text = item.summary
                    image(cover, item.cover)
                    if (item.cover.isBlank()) {
                        cover.isVisible = true
                        cover.setImageResource(listOf(R.drawable.author, R.drawable.narrator, R.drawable.immersive)[modes.indexOf(item.mode)])
                    }
                    configure.isVisible = false
                    configure.setOnClickListener { navigate(item); options() }
                    card.setOnClickListener { navigate(item) }
                    card.setOnLongClickListener { editBook(item); true }
                }
                is Entry -> {
                    card.setOnLongClickListener(null)
                    val chatting = item.kind == CHAT
                    name.text = when {
                        chatting && item.title == "Você" -> "Você"
                        chatting -> if (book?.mode == AUTHOR) "Coautora" else "Narrador"
                        item.kind == CHAPTER -> "${item.number}. ${item.title}"
                        else -> item.title
                    }
                    info.text = if (chatting) "" else listOf(if (item.kind == CHAT) "" else item.layer().label, item.category, item.status, item.usage).filter { it.isNotBlank() }.joinToString(" · ")
                    info.isVisible = info.text.isNotBlank()
                    body.text = if (item.category == OPENING && item.status != SUGGESTION && item.status != "Gerando") "Toque para tentar novamente" else if (item.kind in listOf(CHARACTER, PLAYER)) JSONObject(item.text).optString("Personalidade") else item.text
                    image(cover, if (item.kind in listOf(CHARACTER, PLAYER)) item.image else "")
                    card.setOnClickListener { if (item.kind == CHAT) message(item) else editEntry(item) }
                }
            }
            val chapter = item is Entry && item.kind == CHAPTER
            card.setBackgroundResource(when {
                item is Entry && item.kind == CHAT ->
                    if (item.title == "Você") R.drawable.user else R.drawable.ai
                chapter -> R.drawable.regnum_paper_card
                else -> R.drawable.regnum_card
            })
            name.setTextColor(getColor(if (chapter) R.color.regnum_paper_ink else R.color.regnum_text))
            info.setTextColor(getColor(if (chapter) R.color.regnum_paper_muted else R.color.regnum_muted))
            body.setTextColor(getColor(if (chapter) R.color.regnum_paper_ink else R.color.regnum_text))
            if (item is Entry) body.textSize = vm.preferences.getInt("font", 19).toFloat()
            body.maxLines = if (book != null && section == CHAT) Int.MAX_VALUE else 4
            body.ellipsize = android.text.TextUtils.TruncateAt.END
        }
    }

    private fun Spinner.options(choices: List<String>, selected: String = "") {
        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, choices)
        setSelection(choices.indexOf(selected).coerceAtLeast(0))
    }

    private fun LinearLayout.button(label: String, run: () -> Unit): Button {
        val button = Button(this@MainActivity, null, android.R.attr.borderlessButtonStyle)
        button.text = label
        button.isAllCaps = false
        button.setTextColor(getColor(R.color.regnum_text))
        button.setBackgroundResource(R.drawable.regnum_card)
        button.minimumHeight = dp(48)
        button.setPadding(dp(14), 0, dp(14), 0)
        button.setOnClickListener { run() }
        addView(button, LinearLayout.LayoutParams(if (orientation == LinearLayout.VERTICAL) -1 else -2, dp(48)).apply { setMargins(0, dp(4), dp(6), dp(4)) })
        return button
    }

    private inner class Form(label: String) {
        val dialog = Dialog(this@MainActivity, R.style.App)
        var onClose: () -> Unit = {}
        val fields: LinearLayout
        val tools: LinearLayout
        val save: Button
        init {
            dialog.setContentView(R.layout.editor)
            dialog.findViewById<View>(R.id.back).setOnClickListener { dialog.dismiss() }
            dialog.findViewById<TextView>(R.id.title).text = label
            fields = dialog.findViewById(R.id.fields)
            tools = dialog.findViewById(R.id.tools)
            save = dialog.findViewById(R.id.action)
            save.setBackgroundResource(R.drawable.regnum_button)
            save.setTextColor(getColor(R.color.regnum_on_primary))
            val panel = fields.parent.parent as View
            val padding = panel.paddingTop
            ViewCompat.setOnApplyWindowInsetsListener(panel) { view, insets ->
                val area = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
                view.updatePadding(top = padding + area.top, bottom = padding + area.bottom)
                insets
            }
            dialog.show()
            dialog.window?.setLayout(-1, -1)
            ViewCompat.requestApplyInsets(panel)
            dialog.setOnDismissListener { picture = null; onClose() }
        }

        fun note(value: String) {
            fields.addView(TextView(this@MainActivity).apply {
                text = value
                textSize = 16f
                setTextColor(getColor(R.color.ink))
                setPadding(0, dp(10), 0, dp(8))
            })
        }

        fun field(label: String, value: String, rows: Int = 1): EditText {
            note(label)
            val input = EditText(this@MainActivity)
            input.setBackgroundResource(R.drawable.regnum_field)
            input.setPadding(dp(12), dp(12), dp(12), dp(12))
            input.minHeight = dp(48)
            input.hint = if (rows > 1) "Escreva aqui…" else ""
            input.setText(value)
            input.gravity = Gravity.TOP
            input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE
            input.minLines = rows
            input.setLineSpacing(5f, 1.15f)
            fields.addView(input)
            return input
        }

        fun choice(values: List<String>, selected: String): Spinner {
            val spinner = Spinner(this@MainActivity)
            spinner.setBackgroundResource(R.drawable.regnum_field)
            spinner.options(values, selected)
            spinner.minimumHeight = 110
            fields.addView(spinner)
            return spinner
        }


        fun photo(label: String, path: String): () -> String {
            var file = path

            val preview = ImageView(this@MainActivity)
            fields.addView(preview, -1, dp(160))
            image(preview, file)
            if (file.isBlank()) {
                preview.isVisible = true
                preview.setImageResource(R.drawable.immersive)
            }
            fields.button(label) {
                picture = { file = it; image(preview, file) }
                picker.launch("image/*")
            }
            return { file }
        }

        fun delete(story: Book? = null, run: () -> Unit) {
            tools.button("Excluir") {
                val confirmation = AlertDialog.Builder(this@MainActivity).setTitle("Excluir definitivamente?")

                if (story != null) confirmation.setMessage("A exclusão de “${story.title}” é permanente. Todos os capítulos, personagens, memórias, planos, conversas e revisões desta história serão apagados.")
                confirmation
                    .setNegativeButton("Cancelar", null).setPositiveButton("Excluir") { _, _ ->
                        onClose = {}
                        dialog.dismiss()
                        run()
                    }.show()
            }
        }
    }
    private fun editBook(old: Book?, presetMode: String? = null) {
        lifecycleScope.launch {
            val foundation = old?.let { vm.db.related(it.id, WORLD, "Fundamentos").firstOrNull() }
            bookForm(old, foundation, presetMode)
        }
    }

    private fun bookForm(old: Book?, foundation: Entry?, presetMode: String? = null) {
        val form = Form(if (old == null) "Nova história" else "Detalhes da história")
        val fields = form.fields
        val pages = mutableListOf(0)
        fun input(title: String, value: String, hint: String, explanation: String, rows: Int = 1): EditText {
            val field = form.field(title, value, rows)
            field.hint = hint
            form.note(explanation)
            return field
        }
        val name = input("Título da história", old?.title.orEmpty(), "Nome da obra",
            "Escolha o nome que identificará sua história na biblioteca.")
        var selected = old?.mode ?: presetMode ?: filter.ifBlank { AUTHOR }
        form.note("Modo narrativo")
        if (old == null && presetMode == null) {
            form.note("Escolha quem conduz a história e quem controla os personagens.")
            form.note("Autor\nA inteligência artificial atua como sua coautora, ajudando a desenvolver capítulos, personagens, diálogos e ideias. Só você decide quais sugestões se tornam oficiais.")
            form.note("Narrador\nA inteligência artificial conduz a narrativa, desenvolve acontecimentos e interpreta os personagens. Ela desenvolve os acontecimentos a partir do contexto e das suas orientações.")

            form.note("Imersivo\nVocê assume o papel de um personagem dentro da história. A IA conduz o mundo, os acontecimentos e os demais personagens. Somente você determina as ações, falas, pensamentos, sentimentos e decisões do seu personagem.")
            val row = LinearLayout(this)
            fields.addView(row)
            modes.forEach { label ->

                val button = row.button(label) {
                    selected = label
                    for (i in modes.indices) chip(row.getChildAt(i) as Button, modes[i] == selected)
                }
                chip(button, label == selected)
                button.updateLayoutParams<LinearLayout.LayoutParams> { weight = 1f; width = 0 }
            }
        } else form.note(selected)
        pages.add(fields.childCount)
        val genre = input("Gênero", old?.genre.orEmpty(), "Fantasia, romance ou mistério",
            "Defina a categoria da história. O gênero orienta a atmosfera, os conflitos e os elementos narrativos presentes na obra.")
        fields.button("Selecionar gênero") {
            val choices = arrayOf("Fantasia", "Romance", "Mistério", "Aventura", "Terror", "Ficção científica", "Drama", "Fanfic")
            AlertDialog.Builder(this).setItems(choices) { _, index -> genre.setText(choices[index]) }.show()
        }
        val opening = input("Ponto de partida", old?.opening.orEmpty(),
            "A história começa em uma academia de magia, durante a cerimônia de admissão dos novos estudantes.",
            "Descreva onde, quando e em quais circunstâncias sua história começará. A inteligência artificial utilizará essas informações para construir a primeira cena da narrativa.", 3)
        val summary = input("Sinopse", old?.summary.orEmpty(), "Ideia central e conflitos da obra",
            "Apresente a ideia central da história, seus principais conflitos e os acontecimentos que deseja desenvolver ao longo da narrativa.", 3)
        pages.add(fields.childCount)
        val style = input("Estilo narrativo", old?.style.orEmpty(),
            "Escrita madura, descrições detalhadas, diálogos naturais e desenvolvimento gradual dos relacionamentos.",
            "Defina como deseja que sua história seja escrita, incluindo o tom, o ritmo, o nível de detalhes, a perspectiva narrativa e as características dos diálogos.", 3)
        val universe = input("Fundamentos do universo", foundation?.text.orEmpty(), "Regras, cultura e história do mundo",
            "Estabeleça as regras e características do universo da história, incluindo sistemas de magia, tecnologia, culturas, sociedades, reinos, acontecimentos históricos e outras informações que a inteligência artificial deverá respeitar.", 4)
        pages.add(fields.childCount)
        val cover = form.photo("Escolher capa", old?.cover.orEmpty())
        form.note("Escolha uma imagem da galeria para identificar a obra na biblioteca.")
        pages.add(fields.childCount)
        val player = if (old == null) input("Nome do personagem jogável", "", "Nome do personagem",
            "Você decide as ações e falas deste personagem.") else null
        val origin = if (old == null) input("Origem e motivações", "", "Passado e objetivos",
            "Descreva o que orienta seu personagem.", 3) else null
        pages.add(fields.childCount)
        val review = TextView(this).apply { textSize = 18f; setTextColor(getColor(R.color.ink)) }
        fields.addView(review)
        var page = 0
        fun display() {
            val last = if (selected == IMMERSIVE) 5 else 4
            for (i in 0 until pages.last()) fields.getChildAt(i).isVisible =
                page < last && i in pages[page] until pages[page + 1]
            review.isVisible = page == last
            review.text = "${name.text}\nModo $selected · ${genre.text}\n\n${opening.text}\n\n${summary.text}\n\n${style.text}\n\n${universe.text}" +
                if (selected == IMMERSIVE) "\n\n${player?.text}\n${origin?.text}" else ""
            form.dialog.findViewById<TextView>(R.id.title).text =
                listOf("Nova história", "Gênero e início", "Estilo e universo", "Capa", "Seu personagem", "Revisar história")[if (page == last) 5 else page]
            form.save.text = if (page == last) "Criar história" else "Continuar"
            (fields.parent as ScrollView).scrollTo(0, 0)
        }
        if (old == null) {
            form.tools.button("Voltar") { if (page == 0) form.dialog.dismiss() else { page--; display() } }
            display()
        } else {
            review.isVisible = false
            form.note("Criada em ${date(old.created)}\nAlterada em ${date(old.updated)}")
            form.delete(old) {
                draft.remove(old.id)
                lifecycleScope.launch { vm.deleteBook(old) }
            }
            form.tools.button("Ajustes") { settings() }
        }
        form.save.setOnClickListener {
            if (name.text.isBlank()) { name.error = "Informe o título"; return@setOnClickListener }
            if (old == null && page == 4 && selected == IMMERSIVE && player?.text.isNullOrBlank()) {
                player?.error = "Informe o nome"; return@setOnClickListener
            }
            if (old == null && page < (if (selected == IMMERSIVE) 5 else 4)) {
                page++
                display()
                return@setOnClickListener
            }
            val value = Book(old?.id ?: 0, name.text.toString(), summary.text.toString(),
                genre.text.toString(), style.text.toString(), cover(), old?.created ?: System.currentTimeMillis(),
                System.currentTimeMillis(), selected, opening.text.toString())
            val rules = universe.text.toString()
            if (old == null && vm.running.value) { notice("Aguarde a geração atual."); return@setOnClickListener }
            form.save.isEnabled = false
            form.dialog.dismiss()
            if (old == null) {
                val sheet = if (selected == IMMERSIVE) Entry(book = 0, kind = PLAYER,
                    title = player!!.text.toString(), text = JSONObject().put("História pessoal", origin!!.text.toString()).toString(),
                    status = "Aprovada", audience = PLAYER_ONLY) else null
                vm.create(value, rules, sheet) { navigate(it) }
            } else lifecycleScope.launch {
                vm.db.saveBook(value)
                if (rules != foundation?.text.orEmpty()) {
                    val record = foundation ?: Entry(book = old.id, kind = WORLD, title = "Fundamentos", status = "Aprovada")
                    vm.db.save(record.copy(text = rules), true)
                }
                navigate(value, section)
            }
        }
    }

    private val export = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) transfer { Backup(this, vm.db).export(uri) }
    }
    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) AlertDialog.Builder(this).setTitle("Importar histórias?")
            .setMessage("As histórias serão adicionadas à biblioteca.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Importar") { _, _ -> transfer { Backup(this, vm.db).restore(uri) } }.show()
    }
    private fun transfer(operation: suspend () -> Unit) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { operation() }
                notice("Operação concluída.")
            } catch (error: Exception) {
                notice("Falha na cópia: ${error.message}")
            }
        }
    }
    private fun backupOptions() {
        val screen = Form("Dados e armazenamento")
        screen.fields.button("Exportar histórias") { export.launch("IAParaHistorias.json") }
        screen.fields.button("Importar histórias") { importFile.launch(arrayOf("application/json")) }
        screen.save.text = "Voltar"
        screen.save.setOnClickListener { screen.dialog.dismiss() }
    }

    private fun geminiKey() {
        val form = Form("Chave da API do Gemini")
        val store = ApiKeyStore(this)
        val provider: AIProvider = GeminiProvider(store::read)
        val prefs = vm.preferences
        form.note("A chave permite gerar textos com o Gemini. Ela é protegida pelo Android Keystore neste aparelho. Você pode acessar e editar suas histórias sem a chave e sem internet.")
        form.fields.button("Google AI Studio") {
            val link = android.net.Uri.parse("https://aistudio.google.com/apikey")
            try { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, link)) }
            catch (_: android.content.ActivityNotFoundException) { notice("Abra aistudio.google.com/apikey no navegador.") }
        }
        val key = form.field("Chave da API do Gemini", "").apply {
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setSingleLine()
            filters = arrayOf(android.text.InputFilter.LengthFilter(1024))
            hint = if (store.hasKey()) "Insira uma nova chave para substituir" else "Insira a chave"
        }
        val message = TextView(this).apply {
            textSize = 16f
            setTextColor(getColor(R.color.ink))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        form.fields.addView(message)
        var operation: Job? = null
        form.onClose = { operation?.cancel(); key.text.clear() }
        form.tools.button("Voltar") { form.dialog.dismiss() }
        form.save.text = "Validar e salvar"
        form.save.setOnClickListener {
            val value = key.text.toString().trim()
            if (value.isBlank()) {
                key.error = "Informe sua chave do Gemini."
                return@setOnClickListener
            }
            form.save.isEnabled = false

            key.isEnabled = false
            message.text = "Consultando modelos disponíveis…"

            operation = lifecycleScope.launch {
                try {
                    when (val result = withContext(Dispatchers.IO) { provider.validate(value) }) {
                        is ModelResult.Error -> message.text = failureMessage(result.reason)
                        is ModelResult.Available -> {
                            withContext(Dispatchers.IO) { store.save(value) }
                            prefs.edit().putStringSet("directAvailable", result.models.toSet()).apply()
                            val chosen = selectedModel(prefs.getString("directModel", null) ?: prefs.getString("model", null))
                            notice(if (chosen in result.models) "Chave salva." else
                                "Chave salva. Escolha um modelo disponível em Configurações.")
                            form.dialog.dismiss()
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    message.text = failureMessage(Failure.STORAGE)
                } finally {
                    key.isEnabled = true

                    form.save.isEnabled = true
                }
            }
        }
    }

    private fun offerGeminiKey() {
        if (ApiKeyStore(this).hasKey()) return
        AlertDialog.Builder(this).setTitle("Configurar Gemini")
            .setMessage("Use sua chave da API do Gemini para gerar histórias e conversar com a IA. Você pode configurar depois e acessar a biblioteca offline.")
            .setPositiveButton("Configurar chave") { _, _ -> geminiKey() }
            .setNegativeButton("Agora não", null)
            .show()
    }

    private val updates by viewModels<UpdateManager>()
    private val permission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (packageManager.canRequestPackageInstalls()) updates.install()
        else notice("Autorize a instalação pelo IAParaHistorias para continuar.")
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) UpdateNotifications.ensureChannel(this)
    }

    private fun ensureNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else {
            UpdateNotifications.ensureChannel(this)
        }
    }

    private var updateDialog: Dialog? = null

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            if (updates.state.value.release != null) updates.revalidateOffer()
            showUpdateIfNeeded(updates.state.value)
        }
    }

    private fun showUpdateIfNeeded(state: UpdateState) {
        if ((state.busy && state.progress == null) || !hasWindowFocus() || isFinishing || isDestroyed || updateDialog != null) return
        if (state.release != null && !updates.revalidateOffer()) return
        if (state.autoInstall) {
            updates.dismissOffer(recordDismissal = false)
            requestInstallation()
            return
        }
        if (!state.offer) return
        UpdateNotifications.cancel(this)
        if (state.authError) {
            updates.dismissOffer(recordDismissal = false)
            AlertDialog.Builder(this).setTitle("Atualizações")
                .setMessage(state.message)
                .setPositiveButton("Entendi", null)
                .show()
            return
        }
        val release = state.release ?: return
        val dialog = Dialog(this, R.style.App)
        updateDialog = dialog
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(18))
            setBackgroundResource(R.drawable.panel)
        }
        fun label(value: String, size: Float = 16f, colorRes: Int = R.color.ink) = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(getColor(colorRes))
            setPadding(0, dp(4), 0, dp(4))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_update)
            setColorFilter(getColor(R.color.accent))
            contentDescription = "Atualização"
        }
        header.addView(icon, LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(12) })
        header.addView(label("Nova atualização disponível", 21f).apply {
            setTypeface(Typeface.SERIF, Typeface.BOLD)
            setPadding(0, 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        panel.addView(header)
        panel.addView(View(this).apply { setBackgroundColor(getColor(R.color.line)) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { bottomMargin = dp(12) })
        val versions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundResource(R.drawable.field)
        }
        val installedBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label("Versão instalada", 12f, R.color.muted).apply { setPadding(0, 0, 0, 0) })
            addView(label(updates.version, 17f).apply {
                setTypeface(Typeface.SERIF, Typeface.BOLD)
                setPadding(0, dp(2), 0, 0)
            })
        }
        val nextBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(label("Nova versão", 12f, R.color.muted).apply {
                gravity = Gravity.END
                setPadding(0, 0, 0, 0)
            })
            addView(label(release.name, 17f, R.color.accent).apply {
                setTypeface(Typeface.SERIF, Typeface.BOLD)
                gravity = Gravity.END
                setPadding(0, dp(2), 0, 0)
            })
        }
        versions.addView(installedBox, LinearLayout.LayoutParams(0, -2, 1f))
        versions.addView(nextBox, LinearLayout.LayoutParams(0, -2, 1f))
        panel.addView(versions, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        panel.addView(label("Novidades e correções", 14f, R.color.muted).apply {
            setTypeface(Typeface.SERIF, Typeface.BOLD)
        })
        val notesScroll = ScrollView(this).apply {
            addView(label(release.notes, 16f).apply { setLineSpacing(4f, 1.2f) })
        }
        panel.addView(notesScroll, LinearLayout.LayoutParams(-1, dp(160)).apply { bottomMargin = dp(10) })
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isVisible = false
        }
        panel.addView(progress, LinearLayout.LayoutParams(-1, dp(18)).apply { bottomMargin = dp(4) })
        val status = label("", 15f, R.color.muted).apply { isVisible = false }
        panel.addView(status, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        val accept = panel.button("Atualizar agora") { updates.download(automatic = true) }.apply {
            setBackgroundResource(R.drawable.primary)
            setTextColor(getColor(R.color.on_action))
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        val later = panel.button("Mais tarde") {
            if (updates.state.value.progress != null) updates.cancelDownload()
            else dialog.dismiss()
        }
        dialog.setContentView(panel)
        dialog.setCanceledOnTouchOutside(false)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.6f)
        }
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * .92).toInt(), -2)
        val task = lifecycleScope.launch {
            updates.state.collect { result ->
                if (result.autoInstall || result.release != release || !result.offer) {
                    dialog.dismiss()
                    return@collect
                }
                val percent = result.progress
                progress.isVisible = percent != null
                progress.progress = percent ?: 0
                val text = if (percent != null) "Baixando… $percent%" else result.message
                status.text = text
                status.isVisible = text.isNotBlank() && (percent != null || result.message != "Atualização disponível.")
                status.setTextColor(getColor(if (result.authError || (percent == null && !result.busy && result.message.contains("falha", true))) R.color.accent else R.color.muted))
                accept.isVisible = !result.busy && !result.authError
                later.text = if (percent != null) "Cancelar download" else "Mais tarde"
            }
        }
        dialog.setOnDismissListener {
            task.cancel()
            updateDialog = null
            val current = updates.state.value
            if (current.autoInstall || current.release != release) {
                window.decorView.post { showUpdateIfNeeded(updates.state.value) }
            }
            if (!isChangingConfigurations && !current.autoInstall && current.release == release) {
                updates.dismissOffer(recordDismissal = true)
                updates.cancelDownload()
            }
        }
    }

    private fun requestInstallation() {
        if (!updates.state.value.ready || !updates.revalidateOffer()) return
        if (packageManager.canRequestPackageInstalls()) {
            updates.install()
            return
        }
        try {
            permission.launch(android.content.Intent(
                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                android.net.Uri.parse("package:$packageName")
            ))
        } catch (_: android.content.ActivityNotFoundException) {
            notice("Permita a instalação de apps desconhecidos nas configurações do Android.")
        }
    }

    private fun updateOptions() {
        updates.dismissOffer(recordDismissal = false)
        val form = Form("Atualizações")
        val installed = TextView(this).apply {
            textSize = 16f
            setTextColor(getColor(R.color.ink))
            setPadding(0, dp(10), 0, dp(8))
        }
        form.fields.addView(installed)
        form.note("As atualizações são públicas. Nenhuma conta do GitHub é necessária para consultar ou instalar.")
        val status = TextView(this).apply {
            setTextColor(getColor(R.color.ink))
            textSize = 17f
            setPadding(0, dp(12), 0, dp(12))
        }
        form.fields.addView(status)
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        form.fields.addView(progress, -1, dp(18))
        val check = form.fields.button("Verificar atualizações") {
            ensureNotificationPermission()
            updates.check()
        }
        val collection = lifecycleScope.launch {
            updates.state.collect { state ->
                installed.text = "Versão instalada ${updates.version}"
                status.text = buildString {
                    append("Última verificação\n${updates.lastCheck}\n\n")
                    append(state.message)
                    state.progress?.let { append(" $it%") }
                    state.availableVersion?.let { append("\n\nVersão disponível $it") }
                    state.release?.let {
                        append("\n\nNovidades\n${it.notes}")
                    }
                }
                progress.isVisible = state.progress != null
                progress.progress = state.progress ?: 0
                check.isEnabled = !state.busy
                form.save.isEnabled = !state.busy || state.progress != null
                form.save.text = when {
                    state.progress != null -> "Cancelar download"
                    state.ready -> "Instalar atualização"
                    state.release != null -> "Baixar atualização"
                    else -> "Voltar"
                }
            }
        }
        form.onClose = { collection.cancel() }
        form.save.setOnClickListener {
            val state = updates.state.value
            when {
                state.progress != null -> updates.cancelDownload()
                state.release == null -> form.dialog.dismiss()
                !state.ready -> updates.download()
                else -> requestInstallation()
            }
        }
    }

    private fun settings() {
        val form = Form("Configurações")
        form.note("Sua Coautora · Tom, ritmo e preferências")
        val prefs = vm.preferences
        form.fields.button("Aparência") {
            AlertDialog.Builder(this).setTitle("Aparência").setSingleChoiceItems(
                arrayOf("Pergaminho Antigo", "Sombrio Moderno"), if (dark) 1 else 0
            ) { dialog, index ->
                prefs.edit().putBoolean("dark", index == 1).apply()
                dialog.dismiss()
                form.dialog.dismiss()
                recreate()
            }.show()
        }
        form.fields.button("Atualizações") { updateOptions() }
        form.fields.button("Dados e armazenamento") { backupOptions() }
        form.fields.button("Chave da API do Gemini") { form.dialog.dismiss(); geminiKey() }
        form.fields.button("Sobre") { read("IAParaHistorias", "Versão ${updates.version} · Biblioteca local e coautoria com IA") }
        val preference = form.field("Preferências de escrita", prefs.getString("writing", "").orEmpty(), 2)
        val reading = form.field("Tamanho da fonte (14 a 30)", prefs.getInt("font", 19).toString())
        reading.inputType = InputType.TYPE_CLASS_NUMBER
        form.note("Altera apenas o tamanho visual do texto na leitura e na edição.")
        val length = form.field("Tamanho da resposta em palavras", vm.responseWords.toString())
        length.inputType = InputType.TYPE_CLASS_NUMBER
        form.note("Extensão aproximada das respostas e aberturas. Você pode pedir outra quantidade de palavras ou caracteres na mensagem. Os tokens são unidades internas do modelo.")
        val models = GeminiModels.freeText.filter { it in prefs.getStringSet("directAvailable", GeminiModels.freeText.toSet()).orEmpty() }
        val choices = models.ifEmpty { GeminiModels.freeText }
        fun select(label: String, key: String): Spinner {
            form.fields.addView(TextView(this).apply { text = label })
            val pref = if (key == "model") prefs.getString("directModel", null) else null
            val chosen = selectedModel(pref ?: prefs.getString(key, null))
            return if (chosen in choices) form.choice(choices, chosen) else form.choice(listOf("Escolha um modelo") + choices, "Escolha um modelo")
        }
        val model = select("Modelo de escrita e conversa", "model")

        form.note("Usado nas aberturas, conversas, continuações e tarefas de escrita dos três modos.")

        val memory = select("Modelo de memória", "memory")
        form.note("Usado na extração de memórias após turnos concluídos e na tarefa Memória da Coautora. A busca local funciona sem IA.")
        val limit = form.field("Contexto em caracteres", prefs.getInt("limit", 16000).toString())
        limit.inputType = InputType.TYPE_CLASS_NUMBER
        form.save.setOnClickListener {
            val count = length.text.toString().toIntOrNull()
            if (count == null || count !in 1..30000) {
                length.error = "Use de 1 a 30.000 palavras"
                return@setOnClickListener
            }
            val size = limit.text.toString().toIntOrNull()
            if (size == null || size !in 2000..200000) {
                limit.error = "Use de 2.000 a 200.000 caracteres"
                return@setOnClickListener
            }
            if (model.selectedItem !in choices || memory.selectedItem !in choices) {
                notice("Selecione os modelos disponíveis."); return@setOnClickListener
            }
            prefs.edit().putString("writing", preference.text.toString()).putInt("font", (reading.text.toString().toIntOrNull() ?: 19).coerceIn(14, 30))
                .putString("model", model.selectedItem.toString()).putString("directModel", model.selectedItem.toString())
                .putString("memory", memory.selectedItem.toString())
                .putInt("responseWords", count).remove("url").putInt("limit", size).apply()
            words.setText(count.toString())
            cards.notifyDataSetChanged()
            form.dialog.dismiss()
        }
    }

    private fun createEntry(current: Book, kind: String, text: String = "", status: String = "") {
        lifecycleScope.launch {
            val number = if (kind in listOf(CHAPTER, SCENE, TIMELINE)) (vm.db.entries(current.id, kind).first().lastOrNull()?.number ?: 0) + 1 else 0
            val entry = Entry(book = current.id, kind = kind, number = number, text = text,
                status = status.ifBlank { if (kind == CHAPTER || kind == SCENE) DRAFT else states.first() },
                audience = if (kind in listOf(PLAYER, DIARY, ITEMS)) PLAYER_ONLY else PUBLIC)
            if (kind == PLAYER) {
                val existing = vm.db.entries(current.id, PLAYER).first().firstOrNull()
                if (existing != null) { editEntry(existing); return@launch }
            }
            if (kind == CHAPTER) {
                val created = vm.db.save(entry.copy(title = "Capítulo $number"))
                editEntry(created)
            } else editEntry(entry)
        }
    }

    private fun editEntry(old: Entry) {
        if (old.kind == CHAPTER) {
            chapter(old)
            return
        }
        if (old.kind == SCENE && old.id != 0L) lifecycleScope.launch { vm.db.activate(old.book, old.id) }
        val form = Form(old.kind)
        val character = old.kind in listOf(CHARACTER, PLAYER)
        if (old.sourceId > 0) form.note("Origem: ${old.origin} · registro ${old.sourceId} · revisão ${old.sourceRevision}")
        if (old.id != 0L) form.note("${old.layer().label} · Revisão ${old.revision}")
        if (old.status == REVIEW) form.note("A fonte mudou. Revise este registro antes de aprová-lo novamente.")
        val name = form.field(if (character) "Nome" else "Título", old.title)
        if (old.kind in listOf(MEMORY, KNOWLEDGE)) form.note("Categoria")
        val category = when (old.kind) {
            MEMORY -> form.choice((categories + old.category).filter { it.isNotBlank() }.distinct(), old.category)
            KNOWLEDGE -> form.choice(knowledgeTypes, old.category)
            else -> null
        }
        form.note("Estado")
        val status = form.choice(if (old.status == REVIEW) listOf(REVIEW) + states else states, old.status)
        val audience = if (old.kind in listOf(MEMORY, LINKS, WORLD, RULES, TIMELINE, LOCATIONS, ORGANIZATION, PENDING, PLAN, ARCS)) {
            form.note("Quem conhece esta informação?")
            val picker = form.choice(listOf(PUBLIC, PRIVATE, PLAYER_ONLY), old.audience)
            lifecycleScope.launch {
                val names = vm.db.entries(old.book, CHARACTER).first().map { it.title }
                picker.options((listOf(PUBLIC, PRIVATE, PLAYER_ONLY) + names).distinct(),
                    if (old.id == 0L && old.kind == KNOWLEDGE) PLAYER_ONLY else old.audience)
            }
            picker
        } else null
        val order = if (old.kind in listOf(TIMELINE, SCENE)) form.field("Ordem cronológica", old.number.toString()) else null
        order?.inputType = InputType.TYPE_CLASS_NUMBER
        val details = old.details()
        val fields = mutableMapOf<String, EditText>()
        fun detail(key: String, label: String) {
            fields[key] = form.field(label, details.optString(key))
        }
        val references = mutableMapOf<String, Spinner>()
        val choices = mutableMapOf<String, Long>()
        fun reference(key: String, label: String) {
            form.note(label)
            references[key] = form.choice(listOf("Sem vínculo"), "")
        }
        if (old.kind in listOf(MEMORY, KNOWLEDGE, LINKS, TIMELINE, PENDING)) {
            reference("subject", if (old.kind == KNOWLEDGE) "Quem conhece a informação?" else "Entidade envolvida")
            if (old.kind == LINKS) reference("target", "Relação de quem acima com quem abaixo?")
            if (old.kind == TIMELINE) reference("depends", "Acontecimento anterior necessário")
            lifecycleScope.launch {
                val cast = vm.db.entities(old.book).filter { it.isCurrent() }
                val events = if (old.kind == TIMELINE) vm.db.entries(old.book, TIMELINE).first()
                    .filter { it.id != old.id && it.isCurrent() } else emptyList()
                for ((key, picker) in references) {
                    val entries = when {
                        key == "depends" -> events
                        old.kind == KNOWLEDGE -> cast.filter { it.kind in listOf(CHARACTER, PLAYER) }
                        else -> cast
                    }
                    val names = entries.map { entry ->
                        val option = "${entry.title} · #${entry.id}"
                        choices[option] = entry.id
                        option
                    }
                    val selected = entries.indexOfFirst { entry ->
                        if (details.has(key)) entry.id == details.optLong(key)
                        else old.kind == KNOWLEDGE && (entry.title == old.audience ||
                            entry.kind == PLAYER && old.audience == PLAYER_ONLY)
                    }
                    picker.options(listOf("Sem vínculo") + names, names.getOrNull(selected).orEmpty())
                }
            }
        }
        if (old.kind == KNOWLEDGE) {
            detail("learned", "Como soube")
            detail("when", "Quando soube, se conhecido")
        }
        if (old.kind == TIMELINE) {
            detail("date", "Data no universo, se conhecida")
            detail("readerOrder", "Ordem de apresentação ao leitor")
            detail("presentation", "Apresentação (flashback, revelação ou planejado)")
            detail("place", "Local")
            detail("consequences", "Consequências")
        }
        if (old.kind in listOf(CHARACTER, LINKS, MEMORY, PENDING)) {
            detail("date", "Data da mudança, se conhecida")
            detail("change", "Motivo da mudança ou resolução")
        }
        if (old.kind == PENDING) form.note("Use Já ocorreu para encerrar a pendência.")
        val photo = if (character) form.photo("Imagem", old.image) else null
        val data = if (character && old.text.isNotEmpty()) JSONObject(old.text) else JSONObject()

        val attributes = if (character) profile.associateWith { form.field(it, data.optString(it), 2) } else emptyMap()
        val body = if (!character) form.field("Conteúdo", old.text, 6) else null
        if (old.id != 0L) {
            form.delete { lifecycleScope.launch { vm.db.remove(old) } }
            form.tools.button("Histórico") {
                lifecycleScope.launch {
                    val versions = vm.db.versions(old.book, old.id)
                    if (versions.isEmpty()) { notice("Ainda não há versões anteriores."); return@launch }
                    AlertDialog.Builder(this@MainActivity).setTitle("Restaurar registro")
                        .setItems(versions.map { "${date(it.time)} · ${it.status} · ${it.text.take(70)}" }.toTypedArray()) { _, index ->
                            vm.save(versions[index].copy(id = old.id, parent = old.parent, kind = old.kind), true)
                            form.dialog.dismiss()
                        }.show()
                }
            }
        }
        form.save.setOnClickListener {
            if (name.text.isBlank()) {
                name.error = "Informe um título ou nome"
                return@setOnClickListener
            }
            val content = body?.text?.toString() ?: JSONObject(attributes.mapValues { it.value.text.toString() }).toString()
            for ((key, field) in fields) {
                val value = field.text.toString().trim()
                if (value.isEmpty()) details.remove(key) else details.put(key, value)
            }
            for ((key, picker) in references) {
                val id = choices[picker.selectedItem.toString()]
                if (id == null) details.remove(key) else details.put(key, id)
            }
            if (old.kind == KNOWLEDGE && !details.has("subject") && old.id == 0L) {
                notice("Escolha quem conhece a informação.")
                return@setOnClickListener
            }
            if (old.kind == LINKS && details.has("subject") && details.optLong("subject") == details.optLong("target")) {
                notice("Escolha duas entidades distintas.")
                return@setOnClickListener
            }
            val item = old.copy(title = name.text.toString().trim(), text = content, image = photo?.invoke().orEmpty(),
                metadata = if (details.length() == 0) "" else details.toString(),
                number = order?.text?.toString()?.toIntOrNull() ?: old.number,
                audience = when {

                    old.kind == CHARACTER -> name.text.toString().trim()
                    old.kind == KNOWLEDGE -> references["subject"]?.selectedItem?.toString()?.substringBeforeLast(" · #")
                        ?.takeUnless { it == "Sem vínculo" } ?: old.audience
                    category?.selectedItem == "Segredos" && audience?.selectedItem == PUBLIC -> PRIVATE
                    else -> audience?.selectedItem?.toString() ?: old.audience
                },
                category = category?.selectedItem?.toString().orEmpty(), status = status.selectedItem.toString())
            lifecycleScope.launch {
                val identity = if (item.isEntity()) Identities(vm.db.entities(old.book)).matching(item).firstOrNull() else null
                val conflict = identity ?: vm.db.comparable(old.book, old.kind, item.title).firstOrNull { item.conflicts(it) }
                fun commit() { vm.save(item, true); form.dialog.dismiss() }
                if (conflict == null) commit() else AlertDialog.Builder(this@MainActivity)
                    .setTitle("Possível contradição").setMessage("Registro anterior: ${conflict.text}\n\nNovo: ${item.text}")
                    .setNegativeButton("Revisar", null).setPositiveButton("Manter ambos") { _, _ -> commit() }
                    .setNeutralButton(if (identity != null) "Revisar identidade" else "Corrigir") { _, _ ->
                        if (identity != null) { editEntry(identity); return@setNeutralButton }
                        vm.save(item.copy(id = conflict.id, status = "Corrigida"), true)
                        form.dialog.dismiss()
                    }.show()
            }
        }
    }

    private fun read(title: String, content: String) {
        val form = Form(title)
        form.fields.addView(TextView(this).apply {
            text = content
            textSize = vm.preferences.getInt("font", 19).toFloat()
            typeface = android.graphics.Typeface.SERIF
            setLineSpacing(8f, 1.25f)
            setTextIsSelectable(true)
        })
        form.save.text = "Voltar"
        form.save.setOnClickListener { form.dialog.dismiss() }
    }

    private fun chapter(old: Entry) {
        lifecycleScope.launch { vm.db.activate(old.book, old.id) }
        val form = Form("Modo Autor")
        form.note(book?.title.orEmpty())
        val title = form.field("Título", old.title)
        val number = form.field("Ordem", old.number.toString())
        number.inputType = InputType.TYPE_CLASS_NUMBER
        val body = form.field("Escreva aqui…", old.text, 14)

        body.typeface = android.graphics.Typeface.SERIF
        body.textSize = vm.preferences.getInt("font", 19).toFloat()
        var latest = old
        var first = true
        var pending: Job? = null
        fun save(approve: Boolean = false) {
            pending?.cancel()
            val item = old.copy(title = title.text.toString(), text = body.text.toString(),
                number = number.text.toString().toIntOrNull()?.takeIf { it > 0 } ?: latest.number,
                status = if (approve) OFFICIAL else DRAFT)
            if (item == latest || !approve && item.copy(status = latest.status) == latest) return
            vm.save(item, first || approve)
            first = false
            latest = item
        }
        listOf(title, body, number).forEach { field ->
            field.doAfterTextChanged {
                pending?.cancel()
                pending = lifecycleScope.launch { delay(450); save() }
            }
        }

        form.onClose = { save() }
        form.save.text = "Salvar e fechar"
        form.save.setOnClickListener { save(); form.dialog.dismiss() }
        form.tools.button("Prévia") { read(title.text.toString(), body.text.toString()) }
        form.tools.button("Aprovar capítulo") {
            if (body.text.isBlank()) notice("O capítulo está vazio.")
            else {
                save(true)
                form.dialog.dismiss()
            }
        }
        form.tools.button("Histórico") {
            save()
            lifecycleScope.launch {
                val versions = vm.db.versions(old.book, old.id)
                if (versions.isEmpty()) {
                    notice("Ainda não há versões anteriores.")
                    return@launch
                }
                AlertDialog.Builder(this@MainActivity).setTitle("Restaurar como rascunho")
                    .setItems(versions.map { "${date(it.time)} · ${it.status}\n${it.text.take(80)}" }.toTypedArray()) { _, index ->
                        val version = versions[index]
                        title.setText(version.title)
                        number.setText(version.number.toString())
                        body.setText(version.text)
                        first = true
                        save()
                    }.show()
            }
        }
        for (operation in listOf("Reescrever", "Trecho", "Analisar")) {
            form.tools.button(operation) {
                val start = body.selectionStart
                val end = body.selectionEnd
                if (operation == "Trecho" && (start < 0 || end <= start)) {
                    notice("Selecione o trecho no editor.")
                    return@button
                }
                val input = EditText(this)
                input.hint = "Orientações para a coautora"
                AlertDialog.Builder(this).setTitle(operation).setView(input)
                    .setNegativeButton("Cancelar", null).setPositiveButton("Enviar") { _, _ ->
                        if (vm.running.value) {
                            notice("Uma geração está em andamento.")
                            return@setPositiveButton
                        }
                        val count = wordCount() ?: return@setPositiveButton
                        val source = if (operation == "Trecho") body.text.substring(start, end) else body.text.toString()
                        save()
                        form.dialog.dismiss()
                        vm.ask(book!!, input.text.toString().ifBlank { operation }, operation, count, source, old.id, start, end, body.text.toString())
                        navigate(book)
                    }.show()
            }
        }
        form.delete { pending?.cancel(); lifecycleScope.launch { vm.db.remove(old) } }
    }

    private fun message(item: Entry) {
        val current = book ?: return
        if (item.book != current.id || item.status == "Gerando") return
        if (item.category == OPENING && item.status != SUGGESTION) {
            AlertDialog.Builder(this).setTitle("Abertura da história").setMessage(item.status)
                .setNegativeButton("Fechar", null)
                .setPositiveButton("Tentar novamente") { _, _ ->
                    vm.ask(current, "Inicie a história com os dados cadastrados.", OPENING, vm.responseWords,
                        viewer = if (current.mode == IMMERSIVE) PUBLIC else "")
                }.show()
            return
        }
        if (item.text.isBlank()) {
            AlertDialog.Builder(this).setMessage(item.status).setNeutralButton("Tentar novamente") { _, _ ->
                val previous = items.filterIsInstance<Entry>().lastOrNull { it.id < item.id && it.title == "Você" }

                if (previous != null && item.parent == 0L) vm.ask(current, previous.text, previous.status, wordCount() ?: return@setNeutralButton, viewer = if (current.mode == IMMERSIVE) item.audience else "")
                else notice("Abra o capítulo e envie a solicitação novamente.")
            }.setPositiveButton("Excluir") { _, _ ->
                lifecycleScope.launch { vm.db.remove(item) }
            }.setNegativeButton("Fechar", null).show()
            return
        }
        val options = mutableListOf("Ler", "Guardar na memória", "Planejamento")
        if (current.mode == AUTHOR) options.add("Criar capítulo") else {
            options.add("Salvar como cena")
            if (current.mode == IMMERSIVE) options.add("Diário")
        }
        if (item.category in listOf("Reescrever", "Trecho", "Continuar") && item.status == SUGGESTION) {
            options.add("Comparar versões")
            options.add("Aplicar ao capítulo")
        }
        options.add("Excluir mensagem")
        AlertDialog.Builder(this).setItems(options.toTypedArray()) { _, index ->
            val state = if (item.title == "Você") states.first() else SUGGESTION
            when (options[index]) {
                "Ler" -> read(item.title, item.text)
                "Guardar na memória", "Diário" -> editEntry(Entry(book = current.id, kind = if (options[index] == DIARY) DIARY else MEMORY,
                    text = item.text, status = state, origin = item.title, sourceId = item.id,
                    audience = if (options[index] == DIARY) PLAYER_ONLY else item.audience))
                "Planejamento" -> createEntry(current, PLAN, item.text, state)
                "Criar capítulo" -> createEntry(current, CHAPTER, item.text)
                "Salvar como cena" -> createEntry(current, SCENE, item.text, DRAFT)
                "Comparar versões" -> lifecycleScope.launch {
                    val original = vm.db.get(item.book, item.parent) ?: return@launch
                    read("Revisão da coautora", "Original\n${original.text}\n\nProposta\n${item.text}")
                }
                "Aplicar ao capítulo" -> lifecycleScope.launch {
                    val revised = vm.db.applySuggestion(item)
                    if (revised == null) {
                        notice("O capítulo mudou. Gere uma nova sugestão.")
                        return@launch
                    }
                    navigate(current, CHAPTER)
                    chapter(revised)
                }
                else -> AlertDialog.Builder(this).setTitle("Excluir mensagem?").setNegativeButton("Cancelar", null)
                    .setPositiveButton("Excluir") { _, _ -> lifecycleScope.launch { vm.db.remove(item) } }.show()
            }
        }.show()
    }
}
