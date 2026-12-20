package com.example.core

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.example.data.AppPreferences

class BootApplyReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != ACTION_QUICKBOOT_POWERON) {
            return
        }

        val prefs = AppPreferences(context)
        if (!prefs.autoApplyOnBoot) return

        val delayMs = prefs.bootDelaySeconds * 1000L
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        val component = ComponentName(context, BootApplyJobService::class.java)

        val jobInfo = JobInfo.Builder(JOB_ID, component)
            .setMinimumLatency(delayMs)
            .setOverrideDeadline(delayMs + 30_000L)
            .setPersisted(false)
            .build()

        scheduler.cancel(JOB_ID)
        scheduler.schedule(jobInfo)
    }

    companion object {
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        const val JOB_ID = 42001
    }
}
