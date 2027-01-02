package br.com.iaparahistorias

import android.content.Context
import androidx.room.Room

internal object StoryDatabase {
    const val FILE_NAME = "literatura.db"

    fun open(context: Context): Stories =
        Room.databaseBuilder(context.applicationContext, Stories::class.java, FILE_NAME)
            .addMigrations(migration, continuityMigration, openingMigration, memoryMigration,
                embeddingMigration, summaryMigration)
            .build()
}
