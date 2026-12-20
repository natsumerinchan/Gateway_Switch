package com.example.core

import android.app.job.JobParameters
import android.app.job.JobService
import com.example.data.AppDatabase
import com.example.data.AppPreferences
import com.example.data.GatewayRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class BootApplyJobService : JobService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runningJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        val prefs = AppPreferences(this)
        if (!prefs.autoApplyOnBoot) {
            return false
        }

        runningJob = serviceScope.launch {
            try {
                executeBootRestore()
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        runningJob?.cancel()
        return false
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    private suspend fun executeBootRestore() {
        val db = AppDatabase.getInstance(applicationContext)
        val profileEntity = db.gatewayProfileDao().getLastApplied() ?: return
        val profile = profileEntity.toDomain()
        val repository = GatewayRepository(db.gatewayProfileDao(), db.executionLogDao())

        val rootShell = RootShell()
        if (!rootShell.checkRootAccess()) {
            repository.recordExecutionLog(
                profileName = "开机自动 · ${profile.name}",
                interfaceName = profile.interfaceName,
                result = ShellResult(
                    exitCode = 126,
                    stdout = "",
                    stderr = "开机自动应用失败：未获取到 Root 权限（su 不可用或未授权）",
                    durationMs = 0L,
                    command = "su -c id",
                ),
            )
            return
        }

        val inspector = NetworkInspector(applicationContext, rootShell)
        // Wait up to 30 seconds for the target interface to appear / come up after boot
        var targetSnap: InterfaceSnapshot? = null
        for (attempt in 0 until 10) {
            val snaps = inspector.inspectAllInterfaces(useRootEnrichment = false)
            val match = snaps.firstOrNull { it.interfaceName == profile.interfaceName }
            if (match != null && (match.isUp || attempt == 9)) {
                targetSnap = match
                break
            }
            if (attempt < 9) {
                delay(3_000L)
            }
        }

        val scriptResult = GatewayCommandBuilder.buildApplyScript(
            profile = profile,
            knownNetId = targetSnap?.netId,
            existingIpv4Dns = targetSnap?.ipv4DnsServers.orEmpty(),
            existingIpv6Dns = targetSnap?.ipv6DnsServers.orEmpty(),
        )

        if (scriptResult.isFailure) {
            repository.recordExecutionLog(
                profileName = "开机自动 · ${profile.name}",
                interfaceName = profile.interfaceName,
                result = ShellResult(
                    exitCode = 1,
                    stdout = "",
                    stderr = scriptResult.exceptionOrNull()?.message ?: "脚本生成失败",
                    durationMs = 0L,
                    command = "",
                ),
            )
            return
        }

        val result = rootShell.execute(scriptResult.getOrThrow(), timeoutSeconds = 25)
        repository.recordExecutionLog(
            profileName = "开机自动 · ${profile.name}",
            interfaceName = profile.interfaceName,
            result = result,
        )
        if (result.isSuccess) {
            repository.markApplied(profile.id)
        }
    }
}
