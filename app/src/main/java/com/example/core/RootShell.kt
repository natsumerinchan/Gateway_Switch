package com.example.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

class RootShell {

    suspend fun checkRootAccess(): Boolean {
        val result = execute("id", timeoutSeconds = 8)
        return result.isSuccess && result.stdout.contains("uid=0")
    }

    suspend fun execute(
        script: String,
        timeoutSeconds: Long = 20,
    ): ShellResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        var process: Process? = null
        try {
            process = ProcessBuilder("su", "-c", script).start()

            val outputPair = coroutineScope {
                val stdoutDeferred = async {
                    BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                        reader.readText().trim()
                    }
                }
                val stderrDeferred = async {
                    BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
                        reader.readText().trim()
                    }
                }
                val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
                if (!finished) {
                    process.destroyForcibly()
                    return@coroutineScope Pair(
                        stdoutDeferred.await(),
                        "命令执行超时（>${timeoutSeconds}s）",
                    ) to -124
                }
                Pair(stdoutDeferred.await(), stderrDeferred.await()) to process.exitValue()
            }

            val (streams, exitCode) = outputPair
            ShellResult(
                exitCode = exitCode,
                stdout = streams.first,
                stderr = streams.second,
                durationMs = System.currentTimeMillis() - start,
                command = script,
            )
        } catch (e: Exception) {
            process?.destroyForcibly()
            val message = e.message ?: e.javaClass.simpleName
            ShellResult(
                exitCode = 127,
                stdout = "",
                stderr = "无法调用 su：$message",
                durationMs = System.currentTimeMillis() - start,
                command = script,
            )
        }
    }

    /**
     * Runs a read-only command directly without su (used as a fallback for basic network inspection).
     */
    suspend fun executeUnprivileged(
        command: List<String>,
        timeoutSeconds: Long = 6,
    ): ShellResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        var process: Process? = null
        try {
            process = ProcessBuilder(command).start()
            val outputPair = coroutineScope {
                val stdoutDeferred = async {
                    BufferedReader(InputStreamReader(process.inputStream)).use { it.readText().trim() }
                }
                val stderrDeferred = async {
                    BufferedReader(InputStreamReader(process.errorStream)).use { it.readText().trim() }
                }
                val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
                if (!finished) {
                    process.destroyForcibly()
                    return@coroutineScope Pair(stdoutDeferred.await(), "超时") to -124
                }
                Pair(stdoutDeferred.await(), stderrDeferred.await()) to process.exitValue()
            }
            ShellResult(
                exitCode = outputPair.second,
                stdout = outputPair.first.first,
                stderr = outputPair.first.second,
                durationMs = System.currentTimeMillis() - start,
                command = command.joinToString(" "),
            )
        } catch (e: Exception) {
            process?.destroyForcibly()
            ShellResult(
                exitCode = 127,
                stdout = "",
                stderr = e.message ?: "exec failed",
                durationMs = System.currentTimeMillis() - start,
                command = command.joinToString(" "),
            )
        }
    }
}
