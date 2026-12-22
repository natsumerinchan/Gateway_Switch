package com.example.core

import android.content.Context
import com.example.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

data class ShellMessages(
    val cannotInvokeSuPrefix: String,
    val commandTimeout: (Long) -> String,
    val runtimeError: (String) -> String,
) {
    companion object {
        fun fromContext(context: Context): ShellMessages = ShellMessages(
            cannotInvokeSuPrefix = context.getString(R.string.shell_err_cannot_invoke_su),
            commandTimeout = { context.getString(R.string.shell_err_timeout, it) },
            runtimeError = { context.getString(R.string.shell_err_runtime, it) },
        )

        val DEFAULT = ShellMessages(
            cannotInvokeSuPrefix = "Unable to invoke su",
            commandTimeout = { "Command timed out (>${it}s)" },
            runtimeError = { "Command execution error: $it" },
        )
    }
}

class RootShell(
    private val messages: ShellMessages = ShellMessages.DEFAULT,
) {

    suspend fun checkRootAccess(): Boolean {
        val result = execute("id", timeoutSeconds = 8)
        return result.isSuccess && result.stdout.contains("uid=0")
    }

    suspend fun execute(
        script: String,
        timeoutSeconds: Long = 20,
    ): ShellResult = runProcess(
        command = listOf("su", "-c", script),
        displayCommand = script,
        timeoutSeconds = timeoutSeconds,
        startErrorPrefix = messages.cannotInvokeSuPrefix,
    )

    /**
     * Runs a read-only command directly without su (used as a fallback for basic network inspection).
     */
    suspend fun executeUnprivileged(
        command: List<String>,
        timeoutSeconds: Long = 6,
    ): ShellResult = runProcess(
        command = command,
        displayCommand = command.joinToString(" "),
        timeoutSeconds = timeoutSeconds,
        startErrorPrefix = null,
    )

    private suspend fun runProcess(
        command: List<String>,
        displayCommand: String,
        timeoutSeconds: Long,
        startErrorPrefix: String?,
    ): ShellResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val process = try {
            ProcessBuilder(command).start()
        } catch (e: Exception) {
            val message = e.message ?: e.javaClass.simpleName
            val stderr = if (startErrorPrefix != null) "$startErrorPrefix：$message" else message
            return@withContext ShellResult(
                exitCode = EXIT_CANNOT_EXECUTE,
                stdout = "",
                stderr = stderr,
                durationMs = System.currentTimeMillis() - start,
                command = displayCommand,
            )
        }

        val stdoutBuffer = StringBuffer()
        val stderrBuffer = StringBuffer()
        var timedOut = false

        try {
            val exitCode = coroutineScope {
                val stdoutJob = async(Dispatchers.IO) {
                    readStreamSafely(process.inputStream, stdoutBuffer)
                }
                val stderrJob = async(Dispatchers.IO) {
                    readStreamSafely(process.errorStream, stderrBuffer)
                }

                val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
                if (!finished) {
                    timedOut = true
                    process.destroyForcibly()
                    val drained = withTimeoutOrNull(200) {
                        stdoutJob.join()
                        stderrJob.join()
                        true
                    } ?: false
                    if (!drained) {
                        closeQuietly(process.inputStream)
                        closeQuietly(process.errorStream)
                        withTimeoutOrNull(100) {
                            stdoutJob.join()
                            stderrJob.join()
                        }
                    }
                    stdoutJob.cancel()
                    stderrJob.cancel()
                    return@coroutineScope EXIT_TIMEOUT
                }

                val drained = withTimeoutOrNull(1000) {
                    stdoutJob.join()
                    stderrJob.join()
                    true
                } ?: false
                if (!drained) {
                    closeQuietly(process.inputStream)
                    closeQuietly(process.errorStream)
                    stdoutJob.cancel()
                    stderrJob.cancel()
                }
                process.exitValue()
            }

            val stdout = stdoutBuffer.toString().trim()
            val stderr = if (exitCode == EXIT_TIMEOUT) {
                val partialErr = stderrBuffer.toString().trim()
                val timeoutMsg = messages.commandTimeout(timeoutSeconds)
                if (partialErr.isNotEmpty()) "$timeoutMsg\n$partialErr" else timeoutMsg
            } else {
                stderrBuffer.toString().trim()
            }

            ShellResult(
                exitCode = exitCode,
                stdout = stdout,
                stderr = stderr,
                durationMs = System.currentTimeMillis() - start,
                command = displayCommand,
            )
        } catch (e: CancellationException) {
            process.destroyForcibly()
            throw e
        } catch (e: Exception) {
            process.destroyForcibly()
            val stdout = stdoutBuffer.toString().trim()
            val message = e.message ?: e.javaClass.simpleName
            val (exitCode, stderr) = if (timedOut) {
                val partialErr = stderrBuffer.toString().trim()
                val timeoutMsg = messages.commandTimeout(timeoutSeconds)
                EXIT_TIMEOUT to if (partialErr.isNotEmpty()) "$timeoutMsg\n$partialErr" else timeoutMsg
            } else {
                EXIT_RUNTIME_ERROR to messages.runtimeError(message)
            }
            ShellResult(
                exitCode = exitCode,
                stdout = stdout,
                stderr = stderr,
                durationMs = System.currentTimeMillis() - start,
                command = displayCommand,
            )
        } finally {
            closeQuietly(process.outputStream)
            closeQuietly(process.inputStream)
            closeQuietly(process.errorStream)
        }
    }

    private fun readStreamSafely(stream: InputStream, target: StringBuffer) {
        try {
            val reader = BufferedReader(InputStreamReader(stream))
            val chunk = CharArray(4096)
            while (true) {
                val count = reader.read(chunk)
                if (count == -1) break
                target.append(chunk, 0, count)
            }
        } catch (_: IOException) {
            // Expected when the process is forcibly destroyed/closed on timeout.
        }
    }

    private fun closeQuietly(closeable: Closeable?) {
        try {
            closeable?.close()
        } catch (_: IOException) {
            // Ignore close errors during cleanup.
        }
    }

    companion object {
        const val EXIT_TIMEOUT = -124
        const val EXIT_CANNOT_EXECUTE = 127
        const val EXIT_RUNTIME_ERROR = -1
    }
}
