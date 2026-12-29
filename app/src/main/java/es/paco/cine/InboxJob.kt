package es.paco.cine

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import es.paco.cine.data.Repository

/**
 * Recoge lo dejado en Google Drive y sigue con las descargas a medias sin que haya que abrir KITTV:
 * al encenderse el Fire Stick y, después, cada cuarto de hora (en reposo el sistema puede espaciarlo).
 */
class InboxJob : JobService() {
    companion object {
        private const val PERIODIC = 41
        private const val NOW = 42

        private fun info(ctx: Context, id: Int) = JobInfo.Builder(id, ComponentName(ctx, InboxJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)

        fun schedule(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java)
            runCatching { if (js.getPendingJob(PERIODIC) == null) js.schedule(info(ctx, PERIODIC).setPeriodic(15 * 60_000L).setPersisted(true).build()) }
        }

        fun now(ctx: Context) {
            runCatching { ctx.getSystemService(JobScheduler::class.java).schedule(info(ctx, NOW).setMinimumLatency(5_000).setOverrideDeadline(60_000).build()) }
        }
    }

    @Volatile private var stopped = false

    override fun onStartJob(p: JobParameters): Boolean {
        val repo = Repository.get(this)
        Thread {
            val t = System.currentTimeMillis()
            runCatching {
                // Solo con crear el gestor siguen las descargas pendientes (TorrentService lo mantiene despierto).
                repo.torrents.resumeAuto()
                if (es.paco.cine.data.Drive.enabled(repo.config.value)) {
                    // Recién encendido puede tardar en haber red.
                    while (!stopped && System.currentTimeMillis() - t < 4 * 60_000 && (repo.driveInbox.lastOk < t || repo.torrents.resolving)) {
                        if (repo.driveInbox.lastOk < t) repo.driveInbox.poll()
                        Thread.sleep(3_000)
                    }
                }
                // Que dé tiempo a que arranque la descarga antes de soltar el Fire Stick.
                if (!stopped) Thread.sleep(8_000)
            }
            if (!stopped) jobFinished(p, false)
        }.apply { isDaemon = true }.start()
        return true
    }

    override fun onStopJob(p: JobParameters): Boolean { stopped = true; return false }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        InboxJob.schedule(ctx)
        InboxJob.now(ctx)
    }
}
