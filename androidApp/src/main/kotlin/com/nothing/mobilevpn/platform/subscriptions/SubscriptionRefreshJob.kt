package com.nothing.mobilecore.platform.subscriptions

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.nothing.mobilecore.NothingVpnApp
import com.nothing.mobilecore.platform.ConnectionEventLog
import com.nothing.mobilecore.platform.storage.VaultStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal class SubscriptionRefreshSchedule(private val context: Context, private val store: VaultStore) {
    fun start(scope: CoroutineScope) {
        scope.launch {
            store.awaitReady()
            store.state.map { it.subscriptions.isNotEmpty() }.distinctUntilChanged().collect(::apply)
        }
    }

    private fun apply(enabled: Boolean) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        val exists = scheduler.getPendingJob(JOB_ID) != null
        if (!enabled) {
            if (exists) scheduler.cancel(JOB_ID)
        } else if (!exists) {
            val result = runCatching {
                val job = JobInfo.Builder(JOB_ID, ComponentName(context, SubscriptionRefreshJobService::class.java))
                    .setPeriodic(JobInfo.getMinPeriodMillis())
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build()
                scheduler.schedule(job)
            }.getOrDefault(JobScheduler.RESULT_FAILURE)
            if (result != JobScheduler.RESULT_SUCCESS) {
                ConnectionEventLog.add(context, "Subscription refresh schedule failed")
            }
        }
    }

    private companion object {
        const val JOB_ID = 0x564E5702
    }
}

class SubscriptionRefreshJobService : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as NothingVpnApp
        running?.cancel()
        val job = app.applicationScope.launch(Dispatchers.Main, start = CoroutineStart.LAZY) {
            try {
                app.graph.subscriptions.refreshDue()
            } finally {
                if (running == coroutineContext[Job]) {
                    running = null
                    jobFinished(params, false)
                }
            }
        }
        running = job
        job.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val stopped = running
        running = null
        stopped?.cancel()
        return false
    }
}
