package br.com.iaparahistorias

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(foreignKeys = [ForeignKey(entity = Book::class, parentColumns = ["id"],
    childColumns = ["storyId"], onDelete = ForeignKey.CASCADE)])
data class SceneState(
    @PrimaryKey val storyId: Long,
    val activeChapterId: Long? = null,
    val sceneIndex: Int = 0,
    val location: String = "",
    val povMode: String = "",
    val presentCharacterIds: String = "[]",
    val immediateGoal: String = "",
    val openConflicts: String = "[]",
    val narrativeHooks: String = "[]",
    val canonRev: Long = 0,
    val workingRev: Long = 0,
    val updatedAt: Long = System.currentTimeMillis()
)

val continuityMigration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS SceneState (
            storyId INTEGER NOT NULL PRIMARY KEY, activeChapterId INTEGER, sceneIndex INTEGER NOT NULL,
            location TEXT NOT NULL, povMode TEXT NOT NULL, presentCharacterIds TEXT NOT NULL,
            immediateGoal TEXT NOT NULL, openConflicts TEXT NOT NULL, narrativeHooks TEXT NOT NULL,
            canonRev INTEGER NOT NULL, workingRev INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
            FOREIGN KEY(storyId) REFERENCES Book(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
        db.execSQL("""INSERT INTO SceneState SELECT id,
            (SELECT e.id FROM Entry e WHERE e.book=Book.id AND e.kind IN ('Capítulos','Cenas')
             AND e.status!='Descartada' AND e.text!=''
             ORDER BY CASE WHEN e.status='Rascunho' THEN 0 ELSE 1 END, e.id DESC LIMIT 1),
            0,'','','[]','','[]','[]',0,0,updated FROM Book""")
    }
}

data class Candidates(
    val book: Book, val state: SceneState, val active: Entry?,
    val memory: List<Hit>, val recent: List<Entry>
) {
    val excerpt get() = active?.text?.takeLast(4000).orEmpty()
}
