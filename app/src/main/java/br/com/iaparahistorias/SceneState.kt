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
    val updatedAt: Long = System.currentTimeMillis(),
    @androidx.room.ColumnInfo(defaultValue = "''") val absentCharacterIds: String = "",
    @androidx.room.ColumnInfo(defaultValue = "''") val lastEvent: String = "",
    @androidx.room.ColumnInfo(defaultValue = "''") val actions: String = "",
    @androidx.room.ColumnInfo(defaultValue = "''") val dialogue: String = "",
    @androidx.room.ColumnInfo(defaultValue = "''") val conditions: String = "",
    @androidx.room.ColumnInfo(defaultValue = "''") val injuries: String = "",
    @androidx.room.ColumnInfo(defaultValue = "''") val pending: String = "",
    @androidx.room.ColumnInfo(defaultValue = "''") val audience: String = "",
    @androidx.room.ColumnInfo(defaultValue = "0") val sourceId: Long = 0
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
    val memory: List<Hit>, val recent: List<Entry>,
    val superseded: List<String> = emptyList(),
    val summaries: List<NarrativeSummary> = emptyList(), val direct: Set<Long> = emptySet()
) {
    fun current(text: String): String = superseded.fold(text) { value, old ->
        value.replace(old, "[informação corrigida]", ignoreCase = true)
    }
    val excerpt get() = current(active?.text?.takeLast(4000).orEmpty())
}

val memoryMigration = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        for (key in listOf("revision", "sourceRevision", "supersedesId")) {
            db.execSQL("ALTER TABLE Entry ADD COLUMN $key INTEGER NOT NULL DEFAULT 0")
        }
        db.execSQL("ALTER TABLE Entry ADD COLUMN metadata TEXT NOT NULL DEFAULT ''")
        db.execSQL("CREATE INDEX index_Entry_book_sourceId ON Entry(book, sourceId)")
        for (key in listOf("absentCharacterIds", "lastEvent", "actions", "dialogue", "conditions",
            "injuries", "pending", "audience")) {
            db.execSQL("ALTER TABLE SceneState ADD COLUMN $key TEXT NOT NULL DEFAULT ''")
        }
        db.execSQL("ALTER TABLE SceneState ADD COLUMN sourceId INTEGER NOT NULL DEFAULT 0")
    }
}

fun SceneState.reset(): SceneState = SceneState(storyId, activeChapterId, sceneIndex, povMode = povMode,
    canonRev = canonRev, workingRev = workingRev, updatedAt = updatedAt)

fun SceneState.withDetails(values: org.json.JSONObject, source: Entry): SceneState {
    fun value(key: String, old: String) = if (values.has(key)) values.getString(key) else old
    return copy(location = value("location", location), immediateGoal = value("goal", immediateGoal),
        presentCharacterIds = value("present", presentCharacterIds),
        absentCharacterIds = value("absent", absentCharacterIds), lastEvent = value("event", lastEvent),
        actions = value("actions", actions), dialogue = value("dialogue", dialogue),
        conditions = value("conditions", conditions), injuries = value("injuries", injuries),
        openConflicts = value("conflicts", openConflicts), narrativeHooks = value("hooks", narrativeHooks),
        pending = value("pending", pending), sourceId = source.id, audience = source.audience)
}

fun SceneState.exportState(): org.json.JSONObject = org.json.JSONObject()
    .put("active", activeChapterId ?: 0L).put("index", sceneIndex).put("source", sourceId)
    .put("audience", audience).put("location", location).put("goal", immediateGoal)
    .put("present", presentCharacterIds).put("absent", absentCharacterIds)
    .put("event", lastEvent).put("actions", actions).put("dialogue", dialogue)
    .put("conditions", conditions).put("injuries", injuries).put("conflicts", openConflicts)
    .put("pending", pending).put("hooks", narrativeHooks).put("pov", povMode)
    .put("canon", canonRev).put("working", workingRev).put("updated", updatedAt)

fun restoreState(book: Long, raw: String, mapping: Map<Long, Long>): SceneState {
    val data = org.json.JSONObject(raw)
    fun ref(key: String) = mapping[data.optLong(key)] ?: 0L
    for (key in listOf("present", "absent")) {
        val value = data.optString(key)
        if (value.isNotBlank()) {
            val ids = org.json.JSONArray(value).ids().mapNotNull { mapping[it] }
            data.put(key, org.json.JSONArray(ids).toString())
        }
    }
    return SceneState(book, ref("active").takeIf { it != 0L }, data.getInt("index"),
        povMode = data.getString("pov"), canonRev = data.getLong("canon"),
        workingRev = data.getLong("working"), updatedAt = data.getLong("updated"))
        .withDetails(data, Entry(book = book, id = ref("source"), kind = SCENE, audience = data.getString("audience")))
}
