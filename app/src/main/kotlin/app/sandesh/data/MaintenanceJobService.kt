package app.sandesh.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import app.sandesh.notify.BillReminders
import java.util.concurrent.Executors

/**
 * Coalesced, reboot-safe background maintenance using Android's built-in [JobScheduler]
 * (zero extra dependencies, zero network permissions).
 *
 * Keeps [app.sandesh.sms.SmsDeliverReceiver] razor-thin so incoming SMS bursts never risk
 * BroadcastReceiver ANRs while OTP auto-cleanup, 30-day Recently deleted purge, and bill
 * checks still run reliably off the main thread.
 */
class MaintenanceJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val checkBills = params.extras.getInt(EXTRA_CHECK_BILLS, 0) == 1
        executor.execute {
            try {
                OtpCleanupTask.run(applicationContext)
                RecentlyDeleted.purge(applicationContext)
                if (checkBills) BillReminders.check(applicationContext)
            } catch (t: Throwable) {
                android.util.Log.w("SandeshMaint", "maintenance job failed", t)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        private const val JOB_ID_MAINTENANCE = 7101
        private const val EXTRA_CHECK_BILLS = "check_bills"
        private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "SandeshMaint").apply { isDaemon = true } }

        /**
         * Coalesces multiple incoming SMS into a single short-delay background maintenance run.
         * Safe to call frequently from BroadcastReceivers.
         */
        fun enqueue(context: Context, checkBills: Boolean = false) {
            runCatching {
                val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
                val extras = PersistableBundle().apply { putInt(EXTRA_CHECK_BILLS, if (checkBills) 1 else 0) }
                val job = JobInfo.Builder(JOB_ID_MAINTENANCE, ComponentName(context, MaintenanceJobService::class.java))
                    .setMinimumLatency(if (checkBills) 2_000L else 15_000L)
                    .setExtras(extras)
                    .build()
                scheduler.schedule(job)
            }
        }
    }
}
