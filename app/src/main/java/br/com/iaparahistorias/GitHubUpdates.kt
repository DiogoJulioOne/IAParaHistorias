package br.com.iaparahistorias

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal class UpdateError(
    message: String,
    val authentication: Boolean = false,
    val retryAt: Long = 0L
) : IOException(message)

internal data class Release(
    val name: String,
    val code: Int,
    val notes: String,
    val id: Long,
    val size: Long,
    val digest: String
)

internal class GitHubUpdates(private val client: OkHttpClient = OkHttpClient.Builder()
    .followRedirects(false)
    .callTimeout(3, TimeUnit.MINUTES)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()
) {
    private val repo = "https://api.github.com/repos/DiogoJulioOne/IAParaHistorias"
    @Volatile var quietUntil: Long = 0L
        private set

    private suspend fun <T> fetch(request: Request, read: (Response) -> T): T = coroutineScope {
        val call = client.newCall(request)
        // O cancelamento fecha a conexão e aguarda a saída da leitura antes de limpar o arquivo.
        val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        try {
            withContext(Dispatchers.IO) { call.execute().use(read) }
        } catch (error: IOException) {
            ensureActive()
            throw error
        } finally {
            cancellation.cancel()
        }
    }

    private fun request(path: String, token: String?, accept: String) = Request.Builder()
        .url("$repo/$path")
        .apply { if (!token.isNullOrBlank()) header("Authorization", "Bearer $token") }
        .header("Accept", accept)
        .header("X-GitHub-Api-Version", "2022-11-28")
        .build()

    private fun observe(response: Response) {
        val remaining = response.header("X-RateLimit-Remaining")?.toIntOrNull() ?: return
        val reset = response.header("X-RateLimit-Reset")?.toLongOrNull() ?: return
        if (remaining <= 0) quietUntil = maxOf(quietUntil, reset * 1000)
    }

    private fun retryAt(response: Response): Long {
        response.header("Retry-After")?.toLongOrNull()?.let { return System.currentTimeMillis() + it * 1000 }
        response.header("X-RateLimit-Reset")?.toLongOrNull()?.let { return it * 1000 }
        return System.currentTimeMillis() + 60_000L
    }

    private fun checkStatus(response: Response, authenticated: Boolean) {
        observe(response)
        if (response.code == 200) return
        val remaining = response.header("X-RateLimit-Remaining")
        val retryAfter = response.header("Retry-After")
        val limited = response.code == 429 || remaining == "0" ||
            (response.code == 403 && !retryAfter.isNullOrBlank())
        val auth = authenticated && !limited && response.code in listOf(401, 403)
        val message = when {
            limited -> "Limite do GitHub atingido. Tente mais tarde."
            auth -> "O acesso salvo ao GitHub não é mais válido. A consulta pública segue sem conta."
            response.code == 404 -> "Nenhuma versão publicada foi encontrada."
            response.code in 500..599 -> "GitHub indisponível. Tente novamente mais tarde."
            else -> "O GitHub não pôde concluir o pedido. Tente novamente."
        }
        throw UpdateError(message, auth, if (limited) retryAt(response) else 0L)
    }

    suspend fun latest(token: String?): Release =
        fetch(request("releases/latest", token, "application/vnd.github+json")) { response ->
            checkStatus(response, !token.isNullOrBlank())
            val json = JSONObject(response.body!!.string())
            val name = json.getString("tag_name").removePrefix("v")
            val assets = json.getJSONArray("assets")
            val files = (0 until assets.length()).map { assets.getJSONObject(it) }
            val apk = files.single { it.getString("name").matches(Regex("IAParaHistorias-[0-9]+[.]apk")) }
            val code = apk.getString("name").substringAfter('-').substringBefore('.').toInt()
            val size = apk.getLong("size")
            val digest = apk.getString("digest")
            require(name.matches(Regex("[0-9]+[.][0-9]+([.][0-9]+)?")) && code > 0)
            require(apk.getString("state") == "uploaded" && size in 1..200_000_000)
            require(digest.matches(Regex("sha256:[a-f0-9]{64}")))
            Release(name, code, json.optString("body").ifBlank { "Sem notas de atualização." }, apk.getLong("id"), size, digest.removePrefix("sha256:"))
        }

    suspend fun download(token: String?, release: Release, file: File, progress: (Int) -> Unit) {
        val authenticated = !token.isNullOrBlank()
        val request = request("releases/assets/${release.id}", token, "application/octet-stream")
        val redirect = fetch(request) { response ->
            if (response.code == 302) {
                observe(response)
                val url = response.header("Location")?.toHttpUrlOrNull()
                if (url == null || !url.isHttps || !url.host.endsWith(".githubusercontent.com") ||
                    url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()
                ) throw UpdateError("Redirecionamento inseguro do GitHub.")
                url
            } else {
                receive(response, release, file, progress, authenticated)
                null
            }
        }
        if (redirect != null) {
            // A URL temporária já autoriza o download. A API pública não exige conta.
            fetch(Request.Builder().url(redirect).build()) { receive(it, release, file, progress, false) }
        }
    }

    private fun receive(response: Response, release: Release, file: File, progress: (Int) -> Unit, authenticated: Boolean) {
        checkStatus(response, authenticated)
        val hash = MessageDigest.getInstance("SHA-256")
        var total = 0L
        var percent = -1
        val buffer = ByteArray(65536)
        file.outputStream().use { out ->
            val input = response.body!!.byteStream()
            while (true) {
                val count = try { input.read(buffer) } catch (_: IOException) {
                    throw UpdateError("Download interrompido. Verifique a conexão e tente novamente.")
                }
                if (count == -1) break
                total += count
                if (total > release.size) throw UpdateError("Tamanho inválido do APK.")
                out.write(buffer, 0, count)
                hash.update(buffer, 0, count)
                val current = (total * 100 / release.size).toInt()
                if (current != percent) {
                    percent = current
                    progress(percent)
                }
            }
        }
        if (total != release.size || hash.digest().toHexString() != release.digest) {
            throw UpdateError("O APK está incompleto ou o SHA-256 diverge. Baixe novamente.")
        }
    }
}
