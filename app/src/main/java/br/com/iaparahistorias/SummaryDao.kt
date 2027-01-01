package br.com.iaparahistorias

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(
    foreignKeys = [ForeignKey(entity = Book::class, parentColumns = ["id"],
        childColumns = ["book"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["book", "level", "slot"], unique = true)]
)
data class NarrativeSummary(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val book: Long, val level: String, val slot: Long, val content: String,
    val hash: String, val contentHash: String, val canonRev: Long, val state: String,
    val model: String, val createdAt: Long, val updatedAt: Long
)

@Entity(
    primaryKeys = ["summary", "position"],
    foreignKeys = [
        ForeignKey(entity = NarrativeSummary::class, parentColumns = ["id"],
            childColumns = ["summary"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Entry::class, parentColumns = ["id"],
            childColumns = ["entryId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = NarrativeSummary::class, parentColumns = ["id"],
            childColumns = ["childId"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index("entryId"), Index("childId")]
)
internal data class SummarySource(
    val summary: Long, val position: Int, val entryId: Long?, val childId: Long?,
    val revision: Long, val hash: String
)

internal data class SummaryInput(
    val id: Long, val revision: Long, val kind: String, val number: Int,
    val parent: Long, val sourceId: Long, val sourceRevision: Long, val metadata: String
)

private const val inputs = """
    SELECT e.id,e.revision,e.kind,e.number,e.parent,e.sourceId,e.sourceRevision,e.metadata
    FROM Entry e WHERE e.book=:book AND e.audience='Público'
    AND e.status IN ('Oficial','Aprovada','Já ocorreu','Corrigida')
    AND e.kind NOT IN ('Conversa','Versão','Conhecimento','Diário','Meu personagem','Pertences','Planejamento')
    AND e.category NOT IN ('Segredo','Segredos','Desconhece','Ideias para capítulos futuros')
    AND e.text!='' """ + validOrigin + """
    AND NOT EXISTS (SELECT 1 FROM Entry src WHERE src.id=e.sourceId AND src.book=e.book
        AND (src.kind='Conhecimento' OR src.category IN ('Segredo','Segredos')))
    ORDER BY e.number,e.id"""

@Dao
internal interface SummaryDao {
    @Query("""SELECT canonRev FROM SceneState WHERE storyId=:book""")
    fun revisions(book: Long): Flow<Long?>

    @Query(inputs)
    fun observe(book: Long): Flow<List<SummaryInput>>

    @Query(inputs)
    suspend fun inputs(book: Long): List<SummaryInput>

    @Query("SELECT * FROM Entry WHERE book=:book AND id IN (:ids)")
    suspend fun sources(book: Long, ids: List<Long>): List<Entry>

    @Query("SELECT * FROM NarrativeSummary WHERE book=:book ORDER BY id")
    suspend fun nodes(book: Long): List<NarrativeSummary>

    @Query("""SELECT s.* FROM SummarySource s JOIN NarrativeSummary n ON n.id=s.summary
        WHERE n.book=:book ORDER BY s.summary,s.position""")
    suspend fun links(book: Long): List<SummarySource>

    @Upsert
    suspend fun put(node: NarrativeSummary): Long

    @Query("DELETE FROM SummarySource WHERE summary=:id")
    suspend fun clear(id: Long)

    @Insert
    suspend fun bind(sources: List<SummarySource>)

    @Query("DELETE FROM NarrativeSummary WHERE book=:book AND id=:id")
    suspend fun remove(book: Long, id: Long)
}

val summaryMigration = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS NarrativeSummary (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, book INTEGER NOT NULL,
            level TEXT NOT NULL, slot INTEGER NOT NULL, content TEXT NOT NULL,
            hash TEXT NOT NULL, contentHash TEXT NOT NULL, canonRev INTEGER NOT NULL,
            state TEXT NOT NULL, model TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
            FOREIGN KEY(book) REFERENCES Book(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
        db.execSQL("CREATE UNIQUE INDEX index_NarrativeSummary_book_level_slot ON NarrativeSummary(book,level,slot)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS SummarySource (
            summary INTEGER NOT NULL, position INTEGER NOT NULL, entryId INTEGER, childId INTEGER,
            revision INTEGER NOT NULL, hash TEXT NOT NULL, PRIMARY KEY(summary,position),
            FOREIGN KEY(summary) REFERENCES NarrativeSummary(id) ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(entryId) REFERENCES Entry(id) ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(childId) REFERENCES NarrativeSummary(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
        db.execSQL("CREATE INDEX index_SummarySource_entryId ON SummarySource(entryId)")
        db.execSQL("CREATE INDEX index_SummarySource_childId ON SummarySource(childId)")
    }
}
