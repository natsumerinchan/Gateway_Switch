package com.example.core

import android.content.Context
import com.example.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class WebCheckMessages(
    val emptyUrl: String,
    val invalidUrl: String,
    val dnsFailed: (String) -> String,
    val noIpv4: String,
    val noIpv6: String,
    val timeout: String,
    val tlsFailed: (String) -> String,
    val connectFailed: (String) -> String,
    val emptyResponse: String,
    val badStatusLine: (String) -> String,
) {
    companion object {
        fun fromContext(context: Context): WebCheckMessages = WebCheckMessages(
            emptyUrl = context.getString(R.string.web_err_empty_url),
            invalidUrl = context.getString(R.string.web_err_invalid_url),
            dnsFailed = { context.getString(R.string.web_err_dns_failed, it) },
            noIpv4 = context.getString(R.string.web_err_no_ipv4),
            noIpv6 = context.getString(R.string.web_err_no_ipv6),
            timeout = context.getString(R.string.web_err_timeout),
            tlsFailed = { context.getString(R.string.web_err_tls_failed, it) },
            connectFailed = { context.getString(R.string.web_err_connect_failed, it) },
            emptyResponse = context.getString(R.string.web_err_empty_response),
            badStatusLine = { context.getString(R.string.web_err_bad_status, it) },
        )

        val DEFAULT = WebCheckMessages(
            emptyUrl = "Please enter a URL to check",
            invalidUrl = "Invalid URL (only http:// and https:// are supported)",
            dnsFailed = { "DNS lookup failed: $it" },
            noIpv4 = "No IPv4 (A) address resolved",
            noIpv6 = "No IPv6 (AAAA) address resolved",
            timeout = "Connection or read timed out (>5s)",
            tlsFailed = { "TLS handshake failed: $it" },
            connectFailed = { "Connection failed: $it" },
            emptyResponse = "Server returned an empty HTTP response",
            badStatusLine = { "Invalid HTTP status line: $it" },
        )
    }
}

internal data class ParsedWebUrl(
    val normalizedUrl: String,
    val scheme: String,
    val bareHost: String,
    val hostHeader: String,
    val port: Int,
    val requestTarget: String,
    val isHttps: Boolean,
    val isIpLiteral: Boolean,
)

internal data class ParsedHttpHeaders(
    val statusCode: Int,
    val statusMessage: String,
    val serverHeader: String?,
    val locationHeader: String?,
    val rawHeaders: String,
)

/**
 * Pure Kotlin HTTP/HTTPS HEAD checker using raw Socket/SSLSocket so it does not rely on
 * `curl` or `wget` and can force IPv4 or IPv6 per request without mutating JVM globals.
 */
class WebAccessChecker(
    private val messages: WebCheckMessages = WebCheckMessages.DEFAULT,
) {

    suspend fun check(
        rawUrl: String,
        mode: WebCheckIpMode,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    ): WebCheckResult = withContext(Dispatchers.IO) {
        val parsed = parseUrl(rawUrl, messages).getOrElse { err ->
            val families = familiesForMode(mode)
            val fallbackUrl = rawUrl.trim()
            return@withContext WebCheckResult(
                url = fallbackUrl,
                mode = mode,
                results = families.map { family ->
                    WebCheckFamilyResult(
                        family = family,
                        success = false,
                        errorMessage = err.message ?: messages.invalidUrl,
                    )
                },
            )
        }

        val families = familiesForMode(mode)
        val resolvedResult = resolveAddresses(parsed)
        if (resolvedResult.isFailure) {
            val errMsg = messages.dnsFailed(
                resolvedResult.exceptionOrNull()?.message ?: parsed.bareHost,
            )
            return@withContext WebCheckResult(
                url = parsed.normalizedUrl,
                mode = mode,
                results = families.map { family ->
                    WebCheckFamilyResult(
                        family = family,
                        success = false,
                        errorMessage = errMsg,
                    )
                },
            )
        }

        val allAddresses = resolvedResult.getOrThrow()
        val familyResults = coroutineScope {
            families.map { family ->
                async {
                    val candidates = allAddresses.filter { addr ->
                        when (family) {
                            WebCheckFamily.IPV4 -> addr is Inet4Address
                            WebCheckFamily.IPV6 -> addr is Inet6Address
                        }
                    }
                    checkFamily(parsed, family, candidates, timeoutMs)
                }
            }.map { it.await() }
        }

        WebCheckResult(
            url = parsed.normalizedUrl,
            mode = mode,
            results = familyResults,
        )
    }

    private fun resolveAddresses(parsed: ParsedWebUrl): Result<List<InetAddress>> = runCatching {
        if (parsed.isIpLiteral) {
            listOf(InetAddress.getByName(parsed.bareHost))
        } else {
            InetAddress.getAllByName(parsed.bareHost).toList()
        }
    }

    private suspend fun checkFamily(
        parsed: ParsedWebUrl,
        family: WebCheckFamily,
        candidates: List<InetAddress>,
        timeoutMs: Int,
    ): WebCheckFamilyResult {
        if (candidates.isEmpty()) {
            return WebCheckFamilyResult(
                family = family,
                success = false,
                errorMessage = if (family == WebCheckFamily.IPV4) messages.noIpv4 else messages.noIpv6,
            )
        }

        val startedAt = System.currentTimeMillis()
        val deadline = startedAt + timeoutMs
        var lastError: WebCheckFamilyResult? = null

        for (addr in candidates.take(MAX_CANDIDATE_IPS)) {
            if (!currentCoroutineContext().isActive) {
                throw CancellationException()
            }
            val remainingMs = (deadline - System.currentTimeMillis()).coerceAtLeast(0L)
            if (remainingMs < MIN_ATTEMPT_BUDGET_MS && lastError != null) break

            val ipText = addr.hostAddress?.substringBefore("%").orEmpty()
            val attempt = executeHeadRequest(
                parsed = parsed,
                family = family,
                address = addr,
                resolvedIp = ipText,
                budgetMs = remainingMs.coerceIn(200L, timeoutMs.toLong()).toInt(),
                overallStartMs = startedAt,
            )
            if (attempt.statusCode != null) {
                return attempt
            }
            lastError = attempt
            // Stop immediately on timeout so total wait stays close to the configured budget
            if (attempt.errorMessage == messages.timeout) break
        }

        return lastError ?: WebCheckFamilyResult(
            family = family,
            success = false,
            errorMessage = messages.connectFailed(parsed.bareHost),
            durationMs = System.currentTimeMillis() - startedAt,
        )
    }

    private fun executeHeadRequest(
        parsed: ParsedWebUrl,
        family: WebCheckFamily,
        address: InetAddress,
        resolvedIp: String,
        budgetMs: Int,
        overallStartMs: Long,
    ): WebCheckFamilyResult {
        val attemptDeadline = System.currentTimeMillis() + budgetMs
        var rawSocket: Socket? = null
        var activeSocket: Socket? = null
        return try {
            val tcpSocket = Socket()
            rawSocket = tcpSocket
            tcpSocket.connect(InetSocketAddress(address, parsed.port), budgetMs)

            val readTimeout = (attemptDeadline - System.currentTimeMillis()).toInt().coerceAtLeast(200)
            tcpSocket.soTimeout = readTimeout

            val socket: Socket = if (parsed.isHttps) {
                val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val sslSocket = sslFactory.createSocket(
                    tcpSocket,
                    parsed.bareHost,
                    parsed.port,
                    true,
                ) as SSLSocket
                activeSocket = sslSocket
                sslSocket.soTimeout = readTimeout
                configureTlsParameters(sslSocket, parsed)
                sslSocket.startHandshake()
                val verified = HttpsURLConnection.getDefaultHostnameVerifier()
                    .verify(parsed.bareHost, sslSocket.session)
                if (!verified) {
                    throw SSLHandshakeException("Hostname verification failed for ${parsed.bareHost}")
                }
                sslSocket
            } else {
                activeSocket = tcpSocket
                tcpSocket
            }

            val req = buildString {
                append("HEAD ").append(parsed.requestTarget).append(" HTTP/1.1\r\n")
                append("Host: ").append(parsed.hostHeader).append("\r\n")
                append("User-Agent: GatewaySwitch/1.0\r\n")
                append("Accept: */*\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }
            val output = socket.getOutputStream()
            output.write(req.toByteArray(Charsets.ISO_8859_1))
            output.flush()

            val headerBlock = readHeaderBlock(socket.getInputStream())
            val elapsed = System.currentTimeMillis() - overallStartMs
            val parsedHeaders = parseHttpHeaders(headerBlock, messages)
            if (parsedHeaders.isFailure) {
                return WebCheckFamilyResult(
                    family = family,
                    success = false,
                    resolvedIp = resolvedIp,
                    durationMs = elapsed,
                    errorMessage = parsedHeaders.exceptionOrNull()?.message ?: messages.emptyResponse,
                    rawHeaders = headerBlock,
                )
            }

            val headers = parsedHeaders.getOrThrow()
            WebCheckFamilyResult(
                family = family,
                success = headers.statusCode == 200,
                statusCode = headers.statusCode,
                statusMessage = headers.statusMessage,
                resolvedIp = resolvedIp,
                serverHeader = headers.serverHeader,
                locationHeader = headers.locationHeader,
                durationMs = elapsed,
                rawHeaders = headers.rawHeaders,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: SocketTimeoutException) {
            WebCheckFamilyResult(
                family = family,
                success = false,
                resolvedIp = resolvedIp,
                durationMs = System.currentTimeMillis() - overallStartMs,
                errorMessage = messages.timeout,
            )
        } catch (e: UnknownHostException) {
            WebCheckFamilyResult(
                family = family,
                success = false,
                resolvedIp = resolvedIp,
                durationMs = System.currentTimeMillis() - overallStartMs,
                errorMessage = messages.dnsFailed(e.message ?: parsed.bareHost),
            )
        } catch (e: SSLException) {
            WebCheckFamilyResult(
                family = family,
                success = false,
                resolvedIp = resolvedIp,
                durationMs = System.currentTimeMillis() - overallStartMs,
                errorMessage = messages.tlsFailed(e.message ?: e.javaClass.simpleName),
            )
        } catch (e: Exception) {
            WebCheckFamilyResult(
                family = family,
                success = false,
                resolvedIp = resolvedIp,
                durationMs = System.currentTimeMillis() - overallStartMs,
                errorMessage = messages.connectFailed(e.message ?: e.javaClass.simpleName),
            )
        } finally {
            runCatching { activeSocket?.close() }
            if (activeSocket !== rawSocket) {
                runCatching { rawSocket?.close() }
            }
        }
    }

    private fun configureTlsParameters(sslSocket: SSLSocket, parsed: ParsedWebUrl) {
        val params: SSLParameters = sslSocket.sslParameters ?: SSLParameters()
        if (!parsed.isIpLiteral) {
            runCatching { params.serverNames = listOf(SNIHostName(parsed.bareHost)) }
        }
        runCatching { params.endpointIdentificationAlgorithm = "HTTPS" }
        runCatching { sslSocket.sslParameters = params }
    }

    private fun readHeaderBlock(input: InputStream): String {
        val buf = ByteArrayOutputStream()
        var lineCount = 0
        var prev = -1
        var lineLen = 0
        while (buf.size() < MAX_HEADER_BYTES && lineCount < MAX_HEADER_LINES) {
            val b = input.read()
            if (b == -1) break
            buf.write(b)
            if (b == '\n'.code) {
                val effectiveLen = if (prev == '\r'.code) lineLen - 1 else lineLen
                if (effectiveLen <= 0) break
                lineCount++
                lineLen = 0
            } else {
                lineLen++
            }
            prev = b
        }
        return buf.toString(Charsets.ISO_8859_1.name()).trim()
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 5000
        const val DEFAULT_TEST_URL = "https://www.google.com"
        private const val MAX_HEADER_BYTES = 16 * 1024
        private const val MAX_HEADER_LINES = 100
        private const val MAX_CANDIDATE_IPS = 2
        private const val MIN_ATTEMPT_BUDGET_MS = 400L

        private val STATUS_LINE_REGEX = Regex("""^HTTP/\d+(?:\.\d+)?\s+(\d{3})(?:\s+(.*))?$""")

        internal fun familiesForMode(mode: WebCheckIpMode): List<WebCheckFamily> = when (mode) {
            WebCheckIpMode.BOTH -> listOf(WebCheckFamily.IPV4, WebCheckFamily.IPV6)
            WebCheckIpMode.IPV4 -> listOf(WebCheckFamily.IPV4)
            WebCheckIpMode.IPV6 -> listOf(WebCheckFamily.IPV6)
        }

        internal fun parseUrl(
            rawInput: String,
            messages: WebCheckMessages = WebCheckMessages.DEFAULT,
        ): Result<ParsedWebUrl> {
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) {
                return Result.failure(IllegalArgumentException(messages.emptyUrl))
            }
            if (trimmed.any { it.isWhitespace() || it.code < 0x20 }) {
                return Result.failure(IllegalArgumentException(messages.invalidUrl))
            }
            val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
            val uri = try {
                URI(withScheme)
            } catch (_: Exception) {
                return Result.failure(IllegalArgumentException(messages.invalidUrl))
            }
            val scheme = uri.scheme?.lowercase().orEmpty()
            if (scheme != "http" && scheme != "https") {
                return Result.failure(IllegalArgumentException(messages.invalidUrl))
            }
            val rawHost = uri.host?.takeIf { it.isNotBlank() }
                ?: return Result.failure(IllegalArgumentException(messages.invalidUrl))
            val bareHost = IpValidator.unwrapIpv6Brackets(rawHost)
            val isV6Literal = IpValidator.isValidIpv6(bareHost)
            val isV4Literal = IpValidator.isValidIpv4(bareHost)
            val isIpLiteral = isV4Literal || isV6Literal
            val isHttps = scheme == "https"
            val defaultPort = if (isHttps) 443 else 80
            val port = when {
                uri.port == -1 -> defaultPort
                uri.port in 1..65535 -> uri.port
                else -> return Result.failure(IllegalArgumentException(messages.invalidUrl))
            }

            val hostFormatted = if (isV6Literal) "[$bareHost]" else bareHost
            val hostHeader = if (port == defaultPort) hostFormatted else "$hostFormatted:$port"
            val path = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
            val query = uri.rawQuery?.takeIf { it.isNotEmpty() }
            val requestTarget = if (query != null) "$path?$query" else path
            val normalizedUrl = "$scheme://$hostHeader$requestTarget"

            return Result.success(
                ParsedWebUrl(
                    normalizedUrl = normalizedUrl,
                    scheme = scheme,
                    bareHost = bareHost,
                    hostHeader = hostHeader,
                    port = port,
                    requestTarget = requestTarget,
                    isHttps = isHttps,
                    isIpLiteral = isIpLiteral,
                ),
            )
        }

        internal fun parseHttpHeaders(
            rawBlock: String,
            messages: WebCheckMessages = WebCheckMessages.DEFAULT,
        ): Result<ParsedHttpHeaders> {
            val normalized = rawBlock.replace("\r\n", "\n").replace("\r", "\n").trim()
            if (normalized.isEmpty()) {
                return Result.failure(IllegalArgumentException(messages.emptyResponse))
            }
            val lines = normalized.lines()
            val statusLine = lines.first().trim()
            val match = STATUS_LINE_REGEX.find(statusLine)
                ?: return Result.failure(IllegalArgumentException(messages.badStatusLine(statusLine)))
            val code = match.groupValues[1].toIntOrNull()
                ?: return Result.failure(IllegalArgumentException(messages.badStatusLine(statusLine)))
            val reason = match.groupValues[2].trim()

            var serverHeader: String? = null
            var locationHeader: String? = null
            for (line in lines.drop(1)) {
                val sep = line.indexOf(':')
                if (sep <= 0) continue
                val key = line.substring(0, sep).trim().lowercase()
                val value = line.substring(sep + 1).trim()
                if (key == "server" && serverHeader == null) serverHeader = value
                if (key == "location" && locationHeader == null) locationHeader = value
            }

            return Result.success(
                ParsedHttpHeaders(
                    statusCode = code,
                    statusMessage = reason,
                    serverHeader = serverHeader,
                    locationHeader = locationHeader,
                    rawHeaders = normalized,
                ),
            )
        }
    }
}
