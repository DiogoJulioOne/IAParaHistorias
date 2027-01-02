package br.com.iaparahistorias

import android.app.Activity
import android.os.Bundle

/** Placeholder entry for the Biblioteca Mágica universe until its phases are implemented. */
class MagicLibraryActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.magic)
        findViewById<android.view.View>(R.id.back).setOnClickListener { finish() }
    }
}
