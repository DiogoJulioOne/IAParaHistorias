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

internal class UpdateError(message: String, val authentication: Boolean = false) : IOException(message)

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

    private fun request(path: String, token: String, accept: String) = Request.Builder()
        .url("$repo/$path")
        .header("Authorization", "Bearer $token")
        .header("Accept", accept)
        .header("X-GitHub-Api-Version", "2022-11-28")
        .build()

    private fun checkStatus(response: Response) {
        if (response.code == 200) return
        val limited = response.code == 429 || response.header("X-RateLimit-Remaining") == "0"
        val auth = !limited && response.code in listOf(401, 403, 404)
        val message = when {
            limited ->
                "Limite do GitHub atingido. Tente mais tarde."
            auth -> "O token pode ter expirado, sido revogado ou perdido acesso. Substitua-o em Configurações → Atualizações com permissão de leitura de Contents."
            response.code in 500..599 -> "GitHub indisponível. Tente novamente mais tarde."
            else -> "O GitHub não pôde concluir o pedido. Tente novamente."
        }
        throw UpdateError(message, auth)
    }

    suspend fun latest(token: String): Release =
        fetch(request("releases/latest", token, "application/vnd.github+json")) { response ->
            checkStatus(response)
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

    suspend fun download(token: String, release: Release, file: File, progress: (Int) -> Unit) {
        val request = request("releases/assets/${release.id}", token, "application/octet-stream")
        val redirect = fetch(request) { response ->
            if (response.code == 302) {
                val url = response.header("Location")?.toHttpUrlOrNull()
                if (url == null || !url.isHttps || !url.host.endsWith(".githubusercontent.com") ||
                    url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()
                ) throw UpdateError("Redirecionamento inseguro do GitHub.")
                url
            } else {
                receive(response, release, file, progress)
                null
            }
        }
        if (redirect != null) {
            // A URL temporária já autoriza o download. O token fica na API do GitHub.
            fetch(Request.Builder().url(redirect).build()) { receive(it, release, file, progress) }
        }
    }

    private fun receive(response: Response, release: Release, file: File, progress: (Int) -> Unit) {
        checkStatus(response)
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
