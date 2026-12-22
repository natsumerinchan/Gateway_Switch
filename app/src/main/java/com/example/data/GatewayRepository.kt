package com.example.data

import com.example.core.GatewayProfile
import com.example.core.ShellResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class GatewayRepository(
    private val profileDao: GatewayProfileDao,
    private val logDao: ExecutionLogDao,
) {
    val profiles: Flow<List<GatewayProfile>> =
        profileDao.observeAllProfiles().map { list -> list.map { it.toDomain() } }

    val logs: Flow<List<ExecutionLogEntity>> = logDao.observeRecentLogs()

    suspend fun saveProfile(profile: GatewayProfile): Long {
        return profileDao.upsert(GatewayProfileEntity.fromDomain(profile))
    }

    suspend fun deleteProfile(id: Long) {
        profileDao.deleteById(id)
    }

    suspend fun duplicateProfile(profile: GatewayProfile, copyName: String = "${profile.name} (Copy)"): Long {
        val copy = profile.copy(
            id = 0L,
            name = copyName,
            isLastApplied = false,
            lastAppliedAt = null,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
        )
        return profileDao.upsert(GatewayProfileEntity.fromDomain(copy))
    }

    suspend fun markApplied(id: Long) {
        profileDao.markProfileApplied(id)
    }

    suspend fun clearAppliedFlags() {
        profileDao.clearLastAppliedFlags()
    }

    suspend fun recordExecutionLog(
        profileName: String,
        interfaceName: String,
        result: ShellResult,
    ) {
        logDao.insert(
            ExecutionLogEntity(
                profileName = profileName,
                interfaceName = interfaceName,
                commandScript = result.command,
                output = result.stdout,
                errorOutput = result.stderr,
                exitCode = result.exitCode,
                success = result.isSuccess,
                durationMs = result.durationMs,
            ),
        )
    }

    suspend fun clearLogs() {
        logDao.clearAll()
    }
}
