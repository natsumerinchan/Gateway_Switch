package com.example.core

/**
 * Snapshot of probed kernel and userspace networking capabilities on the device.
 *
 * Nullable booleans distinguish three states:
 * - `null`: not checked yet (never skip features optimistically)
 * - `true`: supported
 * - `false`: unsupported (automatically ignored when applying profiles)
 */
data class KernelCapabilities(
    val kernelVersion: String = "",
    val hasIpBinary: Boolean? = null,
    val ipv4PolicyRouting: Boolean? = null,
    val ipv6Supported: Boolean? = null,
    val ipv6PolicyRouting: Boolean? = null,
    val ipv4NatSupported: Boolean? = null,
    val ipv6NatSupported: Boolean? = null,
    val ndcSetNetDnsSupported: Boolean? = null,
    val checkedAtMillis: Long? = null,
) {
    val hasAnyChecked: Boolean
        get() = checkedAtMillis != null ||
            hasIpBinary != null ||
            ipv4PolicyRouting != null ||
            ipv6Supported != null ||
            ipv6PolicyRouting != null ||
            ipv4NatSupported != null ||
            ipv6NatSupported != null ||
            ndcSetNetDnsSupported != null

    val allFlags: List<Boolean?>
        get() = listOf(
            hasIpBinary,
            ipv4PolicyRouting,
            ipv6Supported,
            ipv6PolicyRouting,
            ipv4NatSupported,
            ipv6NatSupported,
            ndcSetNetDnsSupported,
        )

    val supportedCount: Int get() = allFlags.count { it == true }
    val unsupportedCount: Int get() = allFlags.count { it == false }

    val shouldSkipIpv4PolicyTables: Boolean get() = ipv4PolicyRouting == false
    val shouldSkipIpv6: Boolean get() = ipv6Supported == false
    val shouldSkipIpv6PolicyTables: Boolean get() = ipv6PolicyRouting == false
    val shouldSkipIpv4Nat: Boolean get() = ipv4NatSupported == false
    val shouldSkipIpv6Nat: Boolean get() = ipv6NatSupported == false || ipv6Supported == false
    val shouldSkipNdcSetNetDns: Boolean get() = ndcSetNetDnsSupported == false
}

/**
 * Runs a single batched, side-effect-free Root shell probe to detect device kernel
 * and userspace networking features so unsupported capabilities can be ignored cleanly.
 */
object KernelCapabilityChecker {

    fun buildProbeScript(): String = listOf(
        "#!/system/bin/sh",
        "export PATH=\"/system/bin:/system/xbin:/vendor/bin:\$PATH\"",
        "if [ -x /system/bin/ip ]; then",
        "  ip() { /system/bin/ip \"\$@\"; }",
        "fi",
        "KV=\"\$(uname -r 2>/dev/null | tr -d '\\r\\n')\"",
        "echo \"KERNEL_VERSION=\$KV\"",
        "if [ -x /system/bin/ip ] || command -v ip >/dev/null 2>&1; then",
        "  echo \"HAS_IP=1\"",
        "else",
        "  echo \"HAS_IP=0\"",
        "fi",
        "if ip rule show >/dev/null 2>&1; then",
        "  echo \"IPV4_POLICY=1\"",
        "else",
        "  echo \"IPV4_POLICY=0\"",
        "fi",
        "V6_OK=0",
        "if [ -e /proc/net/if_inet6 ] || ip -6 addr show >/dev/null 2>&1; then",
        "  V6_OK=1",
        "fi",
        "echo \"IPV6_STACK=\$V6_OK\"",
        "if [ \"\$V6_OK\" -eq 1 ] && ip -6 rule show >/dev/null 2>&1; then",
        "  echo \"IPV6_POLICY=1\"",
        "else",
        "  echo \"IPV6_POLICY=0\"",
        "fi",
        "if command -v iptables >/dev/null 2>&1 && iptables -t nat -L OUTPUT >/dev/null 2>&1; then",
        "  echo \"IPV4_NAT=1\"",
        "else",
        "  echo \"IPV4_NAT=0\"",
        "fi",
        "if [ \"\$V6_OK\" -eq 1 ] && command -v ip6tables >/dev/null 2>&1 && ip6tables -t nat -L OUTPUT >/dev/null 2>&1; then",
        "  echo \"IPV6_NAT=1\"",
        "else",
        "  echo \"IPV6_NAT=0\"",
        "fi",
        "if command -v ndc >/dev/null 2>&1; then",
        "  NDC_OUT=\"\$(ndc resolver setnetdns 2>&1 || true)\"",
        "  case \"\$NDC_OUT\" in",
        "    *\"Command not recognized\"*|*\"Unknown command\"*|*\"not found\"*)",
        "      echo \"NDC_SETNETDNS=0\"",
        "      ;;",
        "    *\"Wrong number\"*|*\"Missing\"*|*\"Usage\"*|*\"usage\"*|*\"netId\"*|*\"setnetdns\"*)",
        "      echo \"NDC_SETNETDNS=1\"",
        "      ;;",
        "    *)",
        "      SDK=\"\$(getprop ro.build.version.sdk 2>/dev/null | tr -d '\\r\\n ')\"",
        "      case \"\$SDK\" in",
        "        ''|*[!0-9]*) echo \"NDC_SETNETDNS=0\" ;;",
        "        *)",
        "          if [ \"\$SDK\" -ge 29 ]; then",
        "            echo \"NDC_SETNETDNS=0\"",
        "          else",
        "            echo \"NDC_SETNETDNS=1\"",
        "          fi",
        "          ;;",
        "      esac",
        "      ;;",
        "  esac",
        "else",
        "  echo \"NDC_SETNETDNS=0\"",
        "fi",
    ).joinToString("\n")

    fun parseProbeOutput(
        output: String,
        checkedAtMillis: Long = System.currentTimeMillis(),
    ): KernelCapabilities {
        val map = mutableMapOf<String, String>()
        output.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            val sep = line.indexOf('=')
            if (sep > 0) {
                val key = line.substring(0, sep).trim()
                val value = line.substring(sep + 1).trim()
                map[key] = value
            }
        }
        fun parseBool(key: String): Boolean? = when (map[key]) {
            "1", "true" -> true
            "0", "false" -> false
            else -> null
        }
        return KernelCapabilities(
            kernelVersion = map["KERNEL_VERSION"].orEmpty(),
            hasIpBinary = parseBool("HAS_IP"),
            ipv4PolicyRouting = parseBool("IPV4_POLICY"),
            ipv6Supported = parseBool("IPV6_STACK"),
            ipv6PolicyRouting = parseBool("IPV6_POLICY"),
            ipv4NatSupported = parseBool("IPV4_NAT"),
            ipv6NatSupported = parseBool("IPV6_NAT"),
            ndcSetNetDnsSupported = parseBool("NDC_SETNETDNS"),
            checkedAtMillis = checkedAtMillis,
        )
    }

    suspend fun check(rootShell: RootShell): Result<KernelCapabilities> {
        val result = rootShell.execute(buildProbeScript(), timeoutSeconds = 12)
        if (!result.isSuccess) {
            val detail = result.stderr.ifBlank { result.stdout }.ifBlank { "exit=${result.exitCode}" }
            return Result.failure(IllegalStateException(detail))
        }
        val parsed = parseProbeOutput(result.stdout)
        return if (parsed.hasAnyChecked && parsed.allFlags.any { it != null }) {
            Result.success(parsed)
        } else {
            Result.failure(IllegalStateException(result.stdout.ifBlank { "empty output" }))
        }
    }
}
