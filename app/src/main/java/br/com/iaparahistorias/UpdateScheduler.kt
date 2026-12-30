package br.com.iaparahistorias

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal object UpdateForeground {
    @Volatile var active: Boolean = false
}

internal object UpdateScheduler {
    private const val JOB_ID = 4202
    private const val INTERVAL_MS = 6L * 60L * 60L * 1000L

    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (scheduler.getPendingJob(JOB_ID) != null) return
        val component = ComponentName(context, UpdateCheckJob::class.java)
        val info = JobInfo.Builder(JOB_ID, component)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(INTERVAL_MS)
            .setPersisted(true)
            .build()
        scheduler.schedule(info)
    }

    fun cancel(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        scheduler.cancel(JOB_ID)
    }
}

class UpdateCheckJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (UpdateForeground.active) return false
        work = scope.launch {
            var reschedule = false
            try {
                val history = getSharedPreferences(UPDATE_HISTORY_PREFS, Context.MODE_PRIVATE)
                if (System.currentTimeMillis() < history.getLong("rateLimitUntil", 0L)) return@launch
                val store = ApiKeyStore(this@UpdateCheckJob, "github_updates_v1")
                val token = try { store.read()?.takeIf { it.isNotBlank() } } catch (_: Exception) { null }
                val github = GitHubUpdates()
                val release = try {
                    github.latest(token)
                } catch (error: UpdateError) {
                    if (token != null && error.authentication) github.latest(null) else throw error
                }
                if (github.quietUntil > System.currentTimeMillis()) {
                    history.edit().putLong("rateLimitUntil", github.quietUntil).apply()
                }
                val installed = packageManager.getPackageInfo(packageName, 0)
                val installedCode = PackageInfoCompat.getLongVersionCode(installed)
                val hasUpdate = release.code.toLong() > installedCode
                val editor = history.edit()
                    .putLong("time", System.currentTimeMillis())
                    .putString("result", if (hasUpdate) "Atualização disponível." else "O aplicativo está atualizado.")
                if (hasUpdate) {
                    val notifiedCode = history.getInt("notifiedCode", 0)
                    if (!UpdateForeground.active && notifiedCode != release.code) {
                        if (UpdateNotifications.show(this@UpdateCheckJob, release)) {
                            editor.putInt("notifiedCode", release.code)
                        }
                    }
                } else {
                    UpdateNotifications.cancel(this@UpdateCheckJob)
                    editor.remove("notifiedCode").remove("dismissedCode")
                }
                editor.apply()
            } catch (error: UpdateError) {
                if (error.retryAt > 0) {
                    getSharedPreferences(UPDATE_HISTORY_PREFS, Context.MODE_PRIVATE)
                        .edit().putLong("rateLimitUntil", error.retryAt).apply()
                }
                reschedule = false
            } catch (_: Exception) {
                reschedule = true
            } finally {
                jobFinished(params, reschedule)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
