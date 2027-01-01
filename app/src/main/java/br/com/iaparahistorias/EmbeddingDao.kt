package br.com.iaparahistorias

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(
    foreignKeys = [ForeignKey(entity = Book::class, parentColumns = ["id"],
        childColumns = ["book"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["book", "hash", "model", "version", "dimension"], unique = true)]
)
internal data class Embedding(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val book: Long, val hash: String, val model: String, val version: String,
    val dimension: Int, val vector: ByteArray, val state: String
)

@Entity(
    foreignKeys = [
        ForeignKey(entity = Passage::class, parentColumns = ["rowid"], childColumns = ["passage"],
            onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Embedding::class, parentColumns = ["id"], childColumns = ["embedding"],
            onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index("embedding")]
)
data class EmbeddingSource(@PrimaryKey val passage: Long, val embedding: Long, val revision: Long)

data class IndexedPassage(val body: String, val embedding: Long)
internal data class IndexItem(val passage: Long, val book: Long, val revision: Long, val body: String)
internal data class IndexedItem(val input: IndexItem, val vector: Embedding)

internal data class SearchRow(
    val passage: Long, val revision: Long, val embedding: Long, val hash: String,
    val vector: ByteArray?, @Embedded val hit: Hit
)

private const val validEntry = """
    e.kind NOT IN ('Conversa','Versão') AND e.status NOT IN ('Descartada','Revisar origem')
    AND e.category!='Desconhece' AND trim(e.text)!=''
"""
private const val eligible = " FROM Passage p JOIN Entry e ON e.id=p.owner WHERE " + validEntry

private const val readySources = """
    FROM Embedding v JOIN EmbeddingSource s ON s.embedding=v.id
    JOIN Passage p ON p.rowid=s.passage JOIN Entry e ON e.id=p.owner
    WHERE v.book=:book AND e.book=:book AND s.revision=e.revision AND v.state='READY'
    AND v.model=:model AND v.version=:version AND v.dimension=:dimension
    AND """ + validEntry

internal const val validOrigin = """
    AND (e.sourceId=0 OR EXISTS (SELECT 1 FROM Entry src
        WHERE src.id=e.sourceId AND src.book=e.book AND src.revision=e.sourceRevision
        AND src.status NOT IN ('Descartada','Revisar origem') AND src.category!='Desconhece'
        AND (src.audience='Público' OR src.audience=e.audience)))
"""

private const val searchable = readySources + validOrigin

private const val searchColumns = """
    SELECT p.rowid AS passage, e.revision, v.id AS embedding, v.hash, v.vector,
        e.kind,e.title,e.status,e.category,e.number,p.owner,e.audience,e.origin,e.metadata,
"""

private const val missing = """
    AND NOT EXISTS (SELECT 1 FROM EmbeddingSource s JOIN Embedding v ON v.id=s.embedding
        WHERE s.passage=p.rowid AND s.revision=e.revision AND v.book=e.book
        AND v.model=:model AND v.version=:version AND v.dimension=:dimension)
"""

@Dao
internal abstract class EmbeddingDao {
    @Query("SELECT e.book " + eligible + missing + " ORDER BY p.rowid LIMIT 1")
    abstract fun pendingBook(model: String, version: String, dimension: Int): Flow<Long?>

    @Query("SELECT p.rowid AS passage,e.book,e.revision,p.body " + eligible + missing +
        " AND e.book=:book ORDER BY p.rowid LIMIT :limit")
    abstract suspend fun pending(book: Long, model: String, version: String, dimension: Int,
                                 limit: Int): List<IndexItem>

    @Query("SELECT p.rowid AS passage,e.book,e.revision,p.body " + eligible + " AND p.rowid=:passage")
    protected abstract suspend fun current(passage: Long): IndexItem?

    @Query("""SELECT * FROM Embedding WHERE book=:book AND hash=:hash AND model=:model
        AND version=:version AND dimension=:dimension""")
    abstract suspend fun find(book: Long, hash: String, model: String, version: String, dimension: Int): Embedding?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insert(value: Embedding): Long

    @Upsert
    protected abstract suspend fun bind(source: EmbeddingSource)

    @Query("""DELETE FROM Embedding WHERE book=:book AND NOT EXISTS
        (SELECT 1 FROM EmbeddingSource WHERE embedding=Embedding.id)""")
    protected abstract suspend fun removeOrphans(book: Long)

    @Query("SELECT v.* " + readySources + " AND p.rowid=:passage")
    abstract suspend fun ready(book: Long, passage: Long, model: String, version: String, dimension: Int): Embedding?

    @Query(searchColumns + "'' AS body " + searchable +
        " AND p.rowid>:after ORDER BY p.rowid LIMIT 128")
    abstract suspend fun searchBatch(book: Long, model: String, version: String, dimension: Int,
                                     after: Long): List<SearchRow>

    @Query(searchColumns + "p.body " + searchable + " AND p.rowid IN (:passages)")
    abstract suspend fun searchSources(book: Long, model: String, version: String, dimension: Int,
                                       passages: List<Long>): List<SearchRow>

    @Transaction
    open suspend fun commit(book: Long, batch: List<IndexedItem>) {
        for ((input, value) in batch) {
            require(input.book == book && value.book == book && value.hash == sha256(input.body.toByteArray()))
            require(value.dimension > 0 && (value.state == "READY" && value.vector.size == value.dimension * 4 ||
                value.state == "EMPTY" && value.vector.isEmpty()))
            // O texto pode ter sido reescrito ou excluído durante a inferência.
            if (current(input.passage) != input) continue
            val inserted = insert(value)
            val id = if (inserted != -1L) inserted else
                requireNotNull(find(book, value.hash, value.model, value.version, value.dimension)).id
            bind(EmbeddingSource(input.passage, id, input.revision))
        }
        removeOrphans(book)
    }
}

val embeddingMigration = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS Embedding (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, book INTEGER NOT NULL, hash TEXT NOT NULL,
            model TEXT NOT NULL, version TEXT NOT NULL, dimension INTEGER NOT NULL, vector BLOB NOT NULL,
            state TEXT NOT NULL, FOREIGN KEY(book) REFERENCES Book(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
        db.execSQL("CREATE UNIQUE INDEX index_Embedding_book_hash_model_version_dimension ON Embedding(book,hash,model,version,dimension)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS EmbeddingSource (
            passage INTEGER NOT NULL PRIMARY KEY, embedding INTEGER NOT NULL, revision INTEGER NOT NULL,
            FOREIGN KEY(passage) REFERENCES Passage(rowid) ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(embedding) REFERENCES Embedding(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
        db.execSQL("CREATE INDEX index_EmbeddingSource_embedding ON EmbeddingSource(embedding)")
    }
}
