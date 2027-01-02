package br.com.iaparahistorias

import android.content.Context
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class Backup(private val context: Context, private val db: Library) {
    private fun image(path: String): String {
        if (path.isBlank()) return ""
        return Base64.encodeToString(File(path).readBytes(), Base64.NO_WRAP)
    }

    private fun restoreImage(encoded: String): String {
        if (encoded.isBlank()) return ""
        val file = context.newPrivateFile()
        file.writeBytes(Base64.decode(encoded, Base64.DEFAULT))
        return file.path
    }

    suspend fun exportPayload(): JSONObject {
        val stories = JSONArray()
        for (book in db.books().first()) {
            val entries = JSONArray()
            for (item in db.all(book.id)) {
                entries.put(JSONObject().put("id", item.id).put("kind", item.kind)
                    .put("title", item.title).put("text", item.text).put("status", item.status)
                    .put("category", item.category).put("number", item.number).put("parent", item.parent)
                    .put("time", item.time).put("usage", item.usage).put("original", item.original)
                    .put("audience", item.audience).put("origin", item.origin).put("source", item.sourceId)
                    .put("revision", item.revision).put("sourceRevision", item.sourceRevision)
                    .put("supersedesId", item.supersedesId).put("metadata", item.metadata)
                    .put("image", if (item.kind == CHAT) item.image else image(item.image)))
            }
            stories.put(JSONObject().put("title", book.title).put("genre", book.genre)
                .put("opening", book.opening).put("summary", book.summary).put("style", book.style).put("mode", book.mode)
                .put("created", book.created).put("updated", book.updated)
                .put("cover", image(book.cover)).put("entries", entries)
                .put("scene", db.state(book.id)?.exportState()))
        }
        return JSONObject().put("version", 2).put("stories", stories)
    }

    suspend fun export(uri: Uri) {
        requireNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use {
            it.write(exportPayload().toString())
        }
    }

    suspend fun restore(uri: Uri) {
        val root = requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use {
            JSONObject(it.readText())
        }
        importPayload(root)
    }

    suspend fun importPayload(root: JSONObject) {
        require(root.getInt("version") == 2) { "Formato incompatível" }
        val stories = root.getJSONArray("stories")
        val restored = mutableListOf<Pair<Book, List<Entry>>>()
        val scenes = mutableListOf<String>()
        for (i in 0 until stories.length()) {
            val obj = stories.getJSONObject(i)
            val book = Book(title = obj.getString("title"), genre = obj.getString("genre"),
                style = obj.getString("style"), summary = obj.getString("summary"),
                mode = obj.getString("mode"), opening = obj.optString("opening"), created = obj.getLong("created"),
                updated = obj.getLong("updated"), cover = restoreImage(obj.getString("cover")))
            require(book.mode in modes && book.title.isNotBlank())
            val data = obj.getJSONArray("entries")
            val entries = (0 until data.length()).map { index ->
                val item = data.getJSONObject(index)
                val kind = item.getString("kind")
                require(kind in book.sections() || kind == VERSION)
                val text = item.getString("text")
                if (kind == CHARACTER || kind == PLAYER) JSONObject(text)
                Entry(id = item.getLong("id"), book = 0, kind = kind,
                    title = item.getString("title"), text = text, status = item.getString("status"),
                    category = item.getString("category"), number = item.getInt("number"),
                    parent = item.getLong("parent"), time = item.getLong("time"), usage = item.getString("usage"),
                    original = item.getString("original"), audience = item.getString("audience"),
                    origin = item.getString("origin"), sourceId = item.getLong("source"),
                    revision = item.optLong("revision"), sourceRevision = item.optLong("sourceRevision"),
                    supersedesId = item.optLong("supersedesId"), metadata = item.optString("metadata"),
                    image = if (kind == CHAT) item.getString("image") else restoreImage(item.getString("image")))
            }
            restored.add(book to entries)
            scenes.add(obj.optJSONObject("scene")?.toString().orEmpty())
        }
        db.importBooks(restored, scenes)
    }
}
