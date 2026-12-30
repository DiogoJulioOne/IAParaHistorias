package br.com.iaparahistorias

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException

internal data class UpdateState(
    val release: Release? = null,
    val message: String = "",
    val busy: Boolean = false,
    val ready: Boolean = false,
    val availableVersion: String? = release?.name,
    val progress: Int? = null,
    val offer: Boolean = false,
    val autoInstall: Boolean = false,
    val authError: Boolean = false
)

class UpdateManager internal constructor(app: Application, private val github: GitHubUpdates,
    private val store: ApiKeyStore, historyName: String = "update_history") : AndroidViewModel(app) {
    constructor(app: Application) : this(app, GitHubUpdates(), ApiKeyStore(app, "github_updates_v1"))
    private val history = app.getSharedPreferences(historyName, Context.MODE_PRIVATE)
    val lastCheck: String get() {
        val time = history.getLong("time", 0L)
        if (time == 0L) return "Nenhuma verificação registrada."
        val date = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(time))
        return "$date · ${history.getString("result", "")}"
    }
    private val folder = File(app.cacheDir, "updates")
    private val apk = File(folder, "update.apk")
    private val installed = app.packageManager.getPackageInfo(app.packageName, 0)
    val version: String = installed.versionName.orEmpty()
    val configured get() = store.hasKey()
    private val current = MutableStateFlow(UpdateState())
    internal val state = current.asStateFlow()
    private var operation: Job? = null

    init {
        if (configured) check(automatic = true)
    }

    private fun run(initial: UpdateState, checking: Boolean = false, task: suspend () -> UpdateState) {
        if (operation?.isActive == true) return
        current.value = initial.copy(busy = true)
        operation = viewModelScope.launch {
            val result = try {
                withContext(Dispatchers.IO) { task() }
            } catch (error: CancellationException) {
                if (initial.progress != null) {
                    current.value = UpdateState(initial.release, "Download cancelado.", offer = current.value.offer)
                }
                throw error
            } catch (error: Exception) {
                val reason = when (error) {
                    is UpdateError -> error.message.orEmpty()
                    is InterruptedIOException -> "Tempo esgotado. Tente novamente."
                    is IOException -> "Falha de conexão ou de gravação. Confira a internet e o espaço livre."
                    else -> "Não foi possível concluir a atualização. Tente novamente."
                }
                val auth = error is UpdateError && error.authentication
                UpdateState(initial.release, reason, offer = initial.offer && (auth || initial.progress != null), authError = auth)
            }
            if (checking) {
                history.edit().putLong("time", System.currentTimeMillis())
                    .putString("result", result.message).apply()
            }
            current.value = result
        }
    }

    fun check(newToken: String? = null, automatic: Boolean = false) =
        run(UpdateState(message = "Verificando atualizações…", offer = automatic), checking = true) {
            val token = newToken ?: store.read() ?: throw UpdateError("Configure o acesso ao GitHub.")
            val release = github.latest(token)
            if (newToken != null) store.save(newToken)
            if (release.code > PackageInfoCompat.getLongVersionCode(installed)) {
                UpdateState(release, "Atualização disponível.", offer = automatic)
            } else {
                UpdateState(message = "O aplicativo está atualizado.", availableVersion = release.name)
            }
        }

    fun dismissOffer() {
        current.value = current.value.copy(offer = false, autoInstall = false)
    }

    fun removeToken() = run(UpdateState(message = "Removendo acesso…")) {
        store.remove()
        apk.delete()
        UpdateState(message = "Acesso ao GitHub removido.")
    }

    fun cancelDownload() {
        if (current.value.progress != null) operation?.cancel()
    }

    fun download(automatic: Boolean = false) {
        val release = current.value.release ?: return
        run(UpdateState(release, "Baixando…", progress = 0, offer = automatic)) {
            if (!folder.isDirectory && !folder.mkdirs()) throw IOException()
            if (folder.usableSpace < release.size * 2) throw UpdateError("Espaço insuficiente para baixar e instalar o APK.")
            val partial = File(folder, "update.part")
            apk.delete()
            try {
                val token = store.read() ?: throw UpdateError("Configure o acesso ao GitHub.")
                github.download(token, release, partial) { percent ->
                    current.value = UpdateState(release, "Baixando…", busy = true, progress = percent, offer = automatic)
                }
                verifyArchive(getApplication(), partial, release, verifyDigest = false)
                if (!partial.renameTo(apk)) throw IOException()
                UpdateState(release, "Download verificado. Confirme a instalação.", ready = true, autoInstall = automatic)
            } finally {
                partial.delete()
            }
        }
    }

    fun install() {
        val release = current.value.release ?: return
        if (!current.value.ready) return
        run(UpdateState(release, "Preparando instalação…")) {
            val app = getApplication<Application>()
            verifyArchive(app, apk, release)
            val installer = app.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(app.packageName)
            params.setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) {
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
            val id = installer.createSession(params)
            try {
                installer.openSession(id).use { session ->
                    session.openWrite("base.apk", 0, apk.length()).use { output ->
                        apk.inputStream().use { it.copyTo(output) }
                        session.fsync(output)
                    }
                    val callback = Intent(app, InstallResult::class.java)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    session.commit(PendingIntent.getBroadcast(app, id, callback, flags).intentSender)
                }
            } catch (error: Exception) {
                installer.abandonSession(id)
                throw UpdateError("Não foi possível iniciar a instalação. Verifique as permissões e o espaço livre.")
            }
            UpdateState(release, "Confirme a instalação no Android. Se cancelar, você pode tentar novamente.", ready = true)
        }
    }
}

@Suppress("DEPRECATION")
internal fun verifyArchive(context: Context, file: File, release: Release, verifyDigest: Boolean = true) {
    if (!file.isFile || file.length() != release.size) throw UpdateError("APK ausente ou incompleto. Baixe novamente.")
    if (verifyDigest) {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = input.read(buffer)
                if (count == -1) break
                digest.update(buffer, 0, count)
            }
        }
        if (digest.digest().toHexString() != release.digest) throw UpdateError("APK corrompido. Baixe novamente.")
    }
    val pm = context.packageManager
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES
    val installed = pm.getPackageInfo(context.packageName, flags)
    val archive = pm.getPackageArchiveInfo(file.absolutePath, flags)
        ?: throw UpdateError("O Android não reconheceu o APK.")
    if (archive.packageName != context.packageName || archive.versionName != release.name ||
        PackageInfoCompat.getLongVersionCode(archive) != release.code.toLong() ||
        PackageInfoCompat.getLongVersionCode(archive) <= PackageInfoCompat.getLongVersionCode(installed)
    ) throw UpdateError("O aplicativo ou a versão do APK não confere.")
    fun signers(info: PackageInfo) = if (Build.VERSION.SDK_INT >= 28)
        info.signingInfo?.apkContentsSigners.orEmpty().toSet() else info.signatures.orEmpty().toSet()
    val expected = signers(installed)
    if (expected.isEmpty() || signers(archive) != expected) {
        throw UpdateError("A assinatura do APK difere da versão instalada.")
    }
}

class InstallResult : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmation = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirmation != null) {
                    try {
                        context.startActivity(confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        return
                    } catch (_: Exception) {
                        // O sistema pode impedir a abertura da tela quando o app está em segundo plano.
                    }
                }
                "Abra o aplicativo e tente instalar novamente."
            }
            PackageInstaller.STATUS_SUCCESS -> {
                File(context.cacheDir, "updates/update.apk").delete()
                "Atualização instalada."
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> "Instalação cancelada."
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Autorize a instalação nas configurações do Android."
            PackageInstaller.STATUS_FAILURE_STORAGE -> "Espaço insuficiente para instalar."
            else -> "O Android recusou a instalação. Verifique a versão e a assinatura."
        }
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }
}
