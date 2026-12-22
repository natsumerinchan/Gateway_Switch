package com.example.core

import android.content.Context
import com.example.R
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import kotlin.random.Random

data class DnsQueryMessages(
    val invalidDomain: (String) -> String,
    val invalidServer: (String) -> String,
    val resolveServerFailed: (String) -> String,
    val queryFailed: String,
    val noARecord: String,
    val noAaaaRecord: String,
    val invalidLabel: (String) -> String,
    val packetTooShort: String,
    val txMismatch: String,
    val questionOverflow: String,
    val pointerOverflow: String,
    val nameOverflow: String,
) {
    companion object {
        fun fromContext(context: Context): DnsQueryMessages = DnsQueryMessages(
            invalidDomain = { context.getString(R.string.dns_err_invalid_domain, it) },
            invalidServer = { context.getString(R.string.dns_err_invalid_server, it) },
            resolveServerFailed = { context.getString(R.string.dns_err_resolve_server, it) },
            queryFailed = context.getString(R.string.diag_dns_query_failed),
            noARecord = context.getString(R.string.dns_no_a_record),
            noAaaaRecord = context.getString(R.string.dns_no_aaaa_record),
            invalidLabel = { context.getString(R.string.dns_err_invalid_label, it) },
            packetTooShort = context.getString(R.string.dns_err_packet_too_short),
            txMismatch = context.getString(R.string.dns_err_tx_mismatch),
            questionOverflow = context.getString(R.string.dns_err_question_overflow),
            pointerOverflow = context.getString(R.string.dns_err_pointer_overflow),
            nameOverflow = context.getString(R.string.dns_err_name_overflow),
        )

        val DEFAULT = DnsQueryMessages(
            invalidDomain = { "Invalid domain format: $it" },
            invalidServer = { "Invalid DNS server address: $it" },
            resolveServerFailed = { "Unable to resolve DNS server: $it" },
            queryFailed = "DNS query failed",
            noARecord = "(no A record)",
            noAaaaRecord = "(no AAAA record)",
            invalidLabel = { "Invalid DNS label length: $it" },
            packetTooShort = "DNS response packet too short",
            txMismatch = "DNS transaction ID mismatch",
            questionOverflow = "DNS question section out of bounds",
            pointerOverflow = "DNS compression pointer out of bounds",
            nameOverflow = "DNS domain name decoding out of bounds",
        )
    }
}

/**
 * Lightweight, zero-dependency UDP DNS wire-protocol client (A & AAAA) used as a reliable
 * fallback when Android lacks the `nslookup` CLI binary.
 */
object DnsQueryClient {

    const val TYPE_A = 1
    const val TYPE_AAAA = 28
    private const val CLASS_IN = 1
    private const val DNS_PORT = 53
    private const val MAX_UDP_PACKET = 1500

    data class DnsRecord(
        val type: String,
        val value: String,
        val ttlSeconds: Long,
    )

    data class DnsResponse(
        val rcode: Int,
        val rcodeName: String,
        val records: List<DnsRecord>,
        val durationMs: Long,
    )

    fun query(
        domain: String,
        serverIp: String,
        timeoutMs: Int = 3000,
        messages: DnsQueryMessages = DnsQueryMessages.DEFAULT,
    ): Result<String> {
        val cleanDomain = domain.trim().trimEnd('.')
        val cleanServer = IpValidator.stripZoneId(serverIp.trim())
        if (!IpValidator.isValidHostname(cleanDomain)) {
            return Result.failure(IllegalArgumentException(messages.invalidDomain(domain)))
        }
        if (!IpValidator.isValidIpv4(cleanServer) && !IpValidator.isValidIpv6(cleanServer)) {
            return Result.failure(IllegalArgumentException(messages.invalidServer(serverIp)))
        }

        val serverAddr = try {
            InetAddress.getByName(cleanServer)
        } catch (e: Exception) {
            return Result.failure(IllegalArgumentException(messages.resolveServerFailed(cleanServer)))
        }

        val start = System.currentTimeMillis()
        val aResult = runSingleQuery(cleanDomain, TYPE_A, serverAddr, timeoutMs, messages)
        val aaaaResult = runSingleQuery(cleanDomain, TYPE_AAAA, serverAddr, timeoutMs, messages)
        val totalMs = System.currentTimeMillis() - start

        if (aResult.isFailure && aaaaResult.isFailure) {
            return Result.failure(aResult.exceptionOrNull() ?: Exception(messages.queryFailed))
        }

        val sb = StringBuilder()
        sb.appendLine("Server:   $cleanServer:$DNS_PORT (UDP)")
        sb.appendLine("Domain:   $cleanDomain")
        sb.appendLine("Elapsed:  ${totalMs} ms")
        sb.appendLine()

        var hasAnyRecord = false
        aResult.getOrNull()?.let { resp ->
            sb.appendLine("[A] status=${resp.rcodeName} (${resp.durationMs} ms)")
            if (resp.records.isNotEmpty()) {
                hasAnyRecord = true
                resp.records.forEach { rec ->
                    sb.appendLine("  ${rec.value}  (TTL ${rec.ttlSeconds}s)")
                }
            } else {
                sb.appendLine("  ${messages.noARecord}")
            }
        } ?: aResult.exceptionOrNull()?.let { err ->
            sb.appendLine("[A] error: ${err.message}")
        }

        sb.appendLine()
        aaaaResult.getOrNull()?.let { resp ->
            sb.appendLine("[AAAA] status=${resp.rcodeName} (${resp.durationMs} ms)")
            if (resp.records.isNotEmpty()) {
                hasAnyRecord = true
                resp.records.forEach { rec ->
                    sb.appendLine("  ${rec.value}  (TTL ${rec.ttlSeconds}s)")
                }
            } else {
                sb.appendLine("  ${messages.noAaaaRecord}")
            }
        } ?: aaaaResult.exceptionOrNull()?.let { err ->
            sb.appendLine("[AAAA] error: ${err.message}")
        }

        if (!hasAnyRecord && aResult.getOrNull()?.rcode != 0 && aaaaResult.getOrNull()?.rcode != 0) {
            return Result.failure(IllegalStateException(sb.toString().trimEnd()))
        }
        return Result.success(sb.toString().trimEnd())
    }

    private fun runSingleQuery(
        domain: String,
        qType: Int,
        serverAddr: InetAddress,
        timeoutMs: Int,
        messages: DnsQueryMessages,
    ): Result<DnsResponse> {
        return try {
            val txId = Random.nextInt(0, 0xFFFF)
            val request = buildQueryPacket(txId, domain, qType, messages)
            val start = System.currentTimeMillis()
            DatagramSocket().use { socket ->
                socket.soTimeout = timeoutMs
                socket.send(DatagramPacket(request, request.size, serverAddr, DNS_PORT))
                val recvBuf = ByteArray(MAX_UDP_PACKET)
                val recvPacket = DatagramPacket(recvBuf, recvBuf.size)
                socket.receive(recvPacket)
                val elapsed = System.currentTimeMillis() - start
                val parsed = parseResponsePacket(
                    data = recvBuf.copyOf(recvPacket.length),
                    expectedTxId = txId,
                    durationMs = elapsed,
                    messages = messages,
                )
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal fun buildQueryPacket(
        txId: Int,
        domain: String,
        qType: Int,
        messages: DnsQueryMessages = DnsQueryMessages.DEFAULT,
    ): ByteArray {
        val out = ByteArrayOutputStream(64)
        // Header (12 bytes)
        out.write((txId shr 8) and 0xFF)
        out.write(txId and 0xFF)
        // Flags: RD (recursion desired) = 0x0100
        out.write(0x01)
        out.write(0x00)
        // QDCOUNT = 1
        out.write(0x00)
        out.write(0x01)
        // ANCOUNT, NSCOUNT, ARCOUNT = 0
        repeat(6) { out.write(0x00) }
        // QNAME labels
        for (label in domain.trimEnd('.').split('.')) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            require(bytes.size in 1..63) { messages.invalidLabel(label) }
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0x00)
        // QTYPE
        out.write((qType shr 8) and 0xFF)
        out.write(qType and 0xFF)
        // QCLASS = IN (1)
        out.write(0x00)
        out.write(CLASS_IN)
        return out.toByteArray()
    }

    internal fun parseResponsePacket(
        data: ByteArray,
        expectedTxId: Int? = null,
        durationMs: Long = 0L,
        messages: DnsQueryMessages = DnsQueryMessages.DEFAULT,
    ): DnsResponse {
        require(data.size >= 12) { messages.packetTooShort }
        val buf = ByteBuffer.wrap(data)
        val txId = buf.short.toInt() and 0xFFFF
        if (expectedTxId != null) {
            require(txId == expectedTxId) { messages.txMismatch }
        }
        val flags = buf.short.toInt() and 0xFFFF
        val rcode = flags and 0x0F
        val qdCount = buf.short.toInt() and 0xFFFF
        val anCount = buf.short.toInt() and 0xFFFF
        buf.short // nscount
        buf.short // arcount

        var offset = 12
        // Skip questions
        repeat(qdCount) {
            offset = skipName(data, offset, messages)
            offset += 4 // QTYPE + QCLASS
            require(offset <= data.size) { messages.questionOverflow }
        }

        val records = mutableListOf<DnsRecord>()
        repeat(anCount) {
            if (offset >= data.size) return@repeat
            offset = skipName(data, offset, messages)
            if (offset + 10 > data.size) return@repeat
            val rType = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
            val ttl = ((data[offset + 4].toLong() and 0xFF) shl 24) or
                ((data[offset + 5].toLong() and 0xFF) shl 16) or
                ((data[offset + 6].toLong() and 0xFF) shl 8) or
                (data[offset + 7].toLong() and 0xFF)
            val rdLen = ((data[offset + 8].toInt() and 0xFF) shl 8) or (data[offset + 9].toInt() and 0xFF)
            offset += 10
            if (offset + rdLen > data.size) return@repeat

            when {
                rType == TYPE_A && rdLen == 4 -> {
                    val ip = InetAddress.getByAddress(data.copyOfRange(offset, offset + 4)).hostAddress
                    if (!ip.isNullOrBlank()) records.add(DnsRecord("A", ip, ttl))
                }
                rType == TYPE_AAAA && rdLen == 16 -> {
                    val ip = InetAddress.getByAddress(data.copyOfRange(offset, offset + 16)).hostAddress
                    if (!ip.isNullOrBlank()) records.add(DnsRecord("AAAA", ip, ttl))
                }
            }
            offset += rdLen
        }

        return DnsResponse(
            rcode = rcode,
            rcodeName = rcodeToName(rcode),
            records = records,
            durationMs = durationMs,
        )
    }

    private fun skipName(
        data: ByteArray,
        startOffset: Int,
        messages: DnsQueryMessages,
    ): Int {
        var offset = startOffset
        var steps = 0
        while (offset < data.size && steps < 128) {
            steps++
            val len = data[offset].toInt() and 0xFF
            if (len == 0) return offset + 1
            if ((len and 0xC0) == 0xC0) {
                require(offset + 1 < data.size) { messages.pointerOverflow }
                return offset + 2
            }
            offset += 1 + len
        }
        throw IllegalArgumentException(messages.nameOverflow)
    }

    private fun rcodeToName(rcode: Int): String = when (rcode) {
        0 -> "NOERROR"
        1 -> "FORMERR"
        2 -> "SERVFAIL"
        3 -> "NXDOMAIN"
        4 -> "NOTIMP"
        5 -> "REFUSED"
        else -> "RCODE_$rcode"
    }
}
