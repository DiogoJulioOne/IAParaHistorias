package br.com.iaparahistorias

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** Entry point of LibraVelle: selects between the two independent universes. */
class UniverseActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.universe)
        findViewById<android.view.View>(R.id.cardTemplum).setOnClickListener {
            startActivity(Intent(this, MagicLibraryActivity::class.java))
        }
        findViewById<android.view.View>(R.id.cardRegnum).setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java))
        }
    }
}
