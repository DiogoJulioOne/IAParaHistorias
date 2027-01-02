package br.com.iaparahistorias.magic

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase

/** Only library schemas can use this database file. Opening it is explicit and lazy. */
abstract class MagicLibraryDatabase : RoomDatabase() {
    companion object {
        const val FILE_NAME = "biblioteca_magica.db"

        fun <T : MagicLibraryDatabase> builder(context: Context, schema: Class<T>): Builder<T> =
            Room.databaseBuilder(context.applicationContext, schema, FILE_NAME)
    }
}
