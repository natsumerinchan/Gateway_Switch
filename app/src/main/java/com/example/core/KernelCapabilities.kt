package com.example.core

/**
 * Capability items shown in Settings -> 内核配置/系统接口检查, mapped to their relevant Linux
 * kernel Kconfig options and runtime probe detail keys.
 */
enum class KernelCapabilityKey(
    val id: String,
    val configKeys: List<String>,
) {
    HAS_IP(
        id = "has_ip",
        configKeys = emptyList(),
    ),
    IPV4_POLICY(
        id = "ipv4_policy",
        configKeys = listOf(
            "CONFIG_IP_ADVANCED_ROUTER",
            "CONFIG_IP_MULTIPLE_TABLES",
            "CONFIG_NETFILTER",
        ),
    ),
    IPV6_STACK(
        id = "ipv6_stack",
        configKeys = listOf(
            "CONFIG_IPV6",
            "CONFIG_IPV6_ROUTER_PREF",
            "CONFIG_INET6_ESP",
        ),
    ),
    IPV6_POLICY(
        id = "ipv6_policy",
        configKeys = listOf(
            "CONFIG_IPV6",
            "CONFIG_IPV6_MULTIPLE_TABLES",
            "CONFIG_IPV6_SUBTREES",
        ),
    ),
    IPV4_NAT(
        id = "ipv4_nat",
        configKeys = listOf(
            "CONFIG_NETFILTER",
            "CONFIG_NF_CONNTRACK",
            "CONFIG_NF_NAT",
            "CONFIG_NF_NAT_IPV4",
            "CONFIG_IP_NF_IPTABLES",
            "CONFIG_IP_NF_NAT",
            "CONFIG_IP_NF_TARGET_MASQUERADE",
            "CONFIG_NETFILTER_XT_NAT",
        ),
    ),
    IPV6_NAT(
        id = "ipv6_nat",
        configKeys = listOf(
            "CONFIG_IPV6",
            "CONFIG_NF_NAT",
            "CONFIG_NF_NAT_IPV6",
            "CONFIG_IP6_NF_IPTABLES",
            "CONFIG_IP6_NF_NAT",
            "CONFIG_NETFILTER_XT_NAT",
        ),
    ),
    NDC_SETNETDNS(
        id = "ndc_setnetdns",
        configKeys = emptyList(),
    ),
    ;

    companion object {
        val ALL_CONFIG_KEYS: List<String> = entries
            .flatMap { it.configKeys }
            .distinct()
    }
}

enum class KernelConfigValueState {
    BUILT_IN,
    MODULE,
    NOT_SET,
    OTHER,
    UNKNOWN,
}

enum class KernelCapabilityDisplayState {
    SUPPORTED,
    UNSUPPORTED,
    DEPRECATED,
    UNKNOWN,
}

data class KernelConfigEntry(
    val name: String,
    val rawValue: String?,
) {
    val state: KernelConfigValueState
        get() = when (rawValue?.trim()) {
            "y" -> KernelConfigValueState.BUILT_IN
            "m" -> KernelConfigValueState.MODULE
            "n" -> KernelConfigValueState.NOT_SET
            null, "" -> KernelConfigValueState.UNKNOWN
            else -> KernelConfigValueState.OTHER
        }

    fun formatDisplayLine(): String = when (state) {
        KernelConfigValueState.BUILT_IN -> "$name=y"
        KernelConfigValueState.MODULE -> "$name=m"
        KernelConfigValueState.NOT_SET -> "# $name is not set"
        KernelConfigValueState.OTHER -> "$name=$rawValue"
        KernelConfigValueState.UNKNOWN -> "$name (未读取到)"
    }
}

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
    val configSource: String = "",
    val kernelConfigs: Map<String, String> = emptyMap(),
    val probeDetails: Map<String, String> = emptyMap(),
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

    val hasKernelConfigData: Boolean
        get() = kernelConfigs.isNotEmpty()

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

    val probedNdcSdk: Int?
        get() = NDC_SDK_REGEX.find(probeDetails[KernelCapabilityKey.NDC_SETNETDNS.id].orEmpty())
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()

    fun isNdcDeprecated(deviceSdkInt: Int? = null): Boolean {
        if (ndcSetNetDnsSupported != false) return false
        val effectiveSdk = probedNdcSdk ?: deviceSdkInt
        return effectiveSdk != null && effectiveSdk >= NDC_DEPRECATED_MIN_SDK
    }

    fun displayStateFor(
        key: KernelCapabilityKey,
        deviceSdkInt: Int? = null,
    ): KernelCapabilityDisplayState = when (supportStateFor(key)) {
        true -> KernelCapabilityDisplayState.SUPPORTED
        false -> if (key == KernelCapabilityKey.NDC_SETNETDNS && isNdcDeprecated(deviceSdkInt)) {
            KernelCapabilityDisplayState.DEPRECATED
        } else {
            KernelCapabilityDisplayState.UNSUPPORTED
        }
        null -> KernelCapabilityDisplayState.UNKNOWN
    }

    val supportedCount: Int get() = allFlags.count { it == true }
    val unsupportedCount: Int get() = unsupportedCount(deviceSdkInt = null)
    val deprecatedCount: Int get() = deprecatedCount(deviceSdkInt = null)

    fun unsupportedCount(deviceSdkInt: Int?): Int =
        KernelCapabilityKey.entries.count {
            displayStateFor(it, deviceSdkInt) == KernelCapabilityDisplayState.UNSUPPORTED
        }

    fun deprecatedCount(deviceSdkInt: Int?): Int =
        KernelCapabilityKey.entries.count {
            displayStateFor(it, deviceSdkInt) == KernelCapabilityDisplayState.DEPRECATED
        }

    val shouldSkipIpv4PolicyTables: Boolean get() = ipv4PolicyRouting == false
    val shouldSkipIpv6: Boolean get() = ipv6Supported == false
    val shouldSkipIpv6PolicyTables: Boolean get() = ipv6PolicyRouting == false
    val shouldSkipIpv4Nat: Boolean get() = ipv4NatSupported == false
    val shouldSkipIpv6Nat: Boolean get() = ipv6NatSupported == false || ipv6Supported == false
    val shouldSkipNdcSetNetDns: Boolean get() = ndcSetNetDnsSupported == false

    fun supportStateFor(key: KernelCapabilityKey): Boolean? = when (key) {
        KernelCapabilityKey.HAS_IP -> hasIpBinary
        KernelCapabilityKey.IPV4_POLICY -> ipv4PolicyRouting
        KernelCapabilityKey.IPV6_STACK -> ipv6Supported
        KernelCapabilityKey.IPV6_POLICY -> ipv6PolicyRouting
        KernelCapabilityKey.IPV4_NAT -> ipv4NatSupported
        KernelCapabilityKey.IPV6_NAT -> ipv6NatSupported
        KernelCapabilityKey.NDC_SETNETDNS -> ndcSetNetDnsSupported
    }

    companion object {
        const val NDC_DEPRECATED_MIN_SDK = 29
        private val NDC_SDK_REGEX = Regex("""\bSDK=(\d+)\b""")
    }

    fun configEntriesFor(key: KernelCapabilityKey): List<KernelConfigEntry> =
        key.configKeys.map { name ->
            KernelConfigEntry(name = name, rawValue = kernelConfigs[name])
        }

    fun probeDetailFor(key: KernelCapabilityKey): String =
        probeDetails[key.id].orEmpty()
}

/**
 * Runs a single batched, side-effect-free Root shell probe to detect device kernel
 * and userspace networking features, including relevant `/proc/config.gz` flags and
 * live runtime command outputs so users can inspect exact details per capability.
 */
object KernelCapabilityChecker {

    private const val CFG_PREFIX = "CFG:"
    private const val DETAIL_PREFIX = "DETAIL:"
    const val CONFIG_SOURCE_UNAVAILABLE = "unavailable"

    fun buildProbeScript(): String {
        val cfgAlternation = KernelCapabilityKey.ALL_CONFIG_KEYS
            .joinToString("|") { it.removePrefix("CONFIG_") }
        val cfgRegex = "^(# )?CONFIG_($cfgAlternation)(=| is not set$)"

        return listOf(
            "#!/system/bin/sh",
            "export PATH=\"/system/bin:/system/xbin:/vendor/bin:\$PATH\"",
            "if [ -x /system/bin/ip ]; then",
            "  ip() { /system/bin/ip \"\$@\"; }",
            "fi",
            "emit_detail() {",
            "  _K=\"\$1\"",
            "  _V=\"\$(printf '%s' \"\$2\" | tr '\\r\\n' '  ' | sed 's/  */ /g; s/^ //; s/ \$//' | cut -c1-220)\"",
            "  [ -n \"\$_V\" ] && echo \"${DETAIL_PREFIX}\${_K}=\$_V\"",
            "}",
            "KV=\"\$(uname -r 2>/dev/null | tr -d '\\r\\n')\"",
            "echo \"KERNEL_VERSION=\$KV\"",
            "CFG_REGEX='$cfgRegex'",
            "CFG_FILTERED=\"\"",
            "CFG_SRC=\"\"",
            "if [ -r /proc/config.gz ]; then",
            "  if command -v zcat >/dev/null 2>&1; then",
            "    CFG_FILTERED=\"\$(zcat /proc/config.gz 2>/dev/null | tr -d '\\r' | grep -E \"\$CFG_REGEX\" || true)\"",
            "  elif command -v gzip >/dev/null 2>&1; then",
            "    CFG_FILTERED=\"\$(gzip -dc /proc/config.gz 2>/dev/null | tr -d '\\r' | grep -E \"\$CFG_REGEX\" || true)\"",
            "  fi",
            "  if [ -n \"\$CFG_FILTERED\" ]; then",
            "    CFG_SRC=\"/proc/config.gz\"",
            "  fi",
            "fi",
            "if [ -z \"\$CFG_FILTERED\" ] && [ -n \"\$KV\" ] && [ -r \"/boot/config-\$KV\" ]; then",
            "  CFG_FILTERED=\"\$(tr -d '\\r' < \"/boot/config-\$KV\" 2>/dev/null | grep -E \"\$CFG_REGEX\" || true)\"",
            "  if [ -n \"\$CFG_FILTERED\" ]; then",
            "    CFG_SRC=\"/boot/config-\$KV\"",
            "  fi",
            "fi",
            "echo \"CONFIG_SOURCE=\${CFG_SRC:-$CONFIG_SOURCE_UNAVAILABLE}\"",
            "if [ -n \"\$CFG_FILTERED\" ]; then",
            "  printf '%s\\n' \"\$CFG_FILTERED\" | while IFS= read -r CL; do",
            "    case \"\$CL\" in",
            "      \"# CONFIG_\"*\" is not set\")",
            "        CK=\"\${CL#\\# }\"",
            "        CK=\"\${CK% is not set}\"",
            "        echo \"${CFG_PREFIX}\$CK=n\"",
            "        ;;",
            "      \"CONFIG_\"*\"=\"*)",
            "        CK=\"\${CL%%=*}\"",
            "        CV=\"\${CL#*=}\"",
            "        echo \"${CFG_PREFIX}\$CK=\$CV\"",
            "        ;;",
            "    esac",
            "  done",
            "fi",
            "if [ -x /system/bin/ip ] || command -v ip >/dev/null 2>&1; then",
            "  echo \"HAS_IP=1\"",
            "  IP_PATH=\"\$( [ -x /system/bin/ip ] && echo /system/bin/ip || command -v ip )\"",
            "  IP_VER=\"\$(ip -V 2>&1 | head -n1 || true)\"",
            "  emit_detail has_ip \"\$IP_PATH | \$IP_VER\"",
            "else",
            "  echo \"HAS_IP=0\"",
            "  emit_detail has_ip \"ip binary not found\"",
            "fi",
            "if RULE4_OUT=\"\$(ip rule show 2>&1)\"; then",
            "  echo \"IPV4_POLICY=1\"",
            "  RULE4_CNT=\"\$(printf '%s\\n' \"\$RULE4_OUT\" | grep -c . || echo 0)\"",
            "  emit_detail ipv4_policy \"ip rule show ok (\$RULE4_CNT rules)\"",
            "else",
            "  echo \"IPV4_POLICY=0\"",
            "  emit_detail ipv4_policy \"\${RULE4_OUT:-ip rule show failed}\"",
            "fi",
            "V6_OK=0",
            "if [ -e /proc/net/if_inet6 ]; then",
            "  V6_OK=1",
            "  V6_CNT=\"\$(wc -l < /proc/net/if_inet6 2>/dev/null | tr -d ' \\r\\n' || echo 0)\"",
            "  emit_detail ipv6_stack \"/proc/net/if_inet6 present (\$V6_CNT addr)\"",
            "elif V6_OUT=\"\$(ip -6 addr show 2>&1)\"; then",
            "  V6_OK=1",
            "  emit_detail ipv6_stack \"ip -6 addr show ok\"",
            "else",
            "  emit_detail ipv6_stack \"\${V6_OUT:-/proc/net/if_inet6 missing}\"",
            "fi",
            "echo \"IPV6_STACK=\$V6_OK\"",
            "if [ \"\$V6_OK\" -eq 1 ]; then",
            "  if RULE6_OUT=\"\$(ip -6 rule show 2>&1)\"; then",
            "    echo \"IPV6_POLICY=1\"",
            "    RULE6_CNT=\"\$(printf '%s\\n' \"\$RULE6_OUT\" | grep -c . || echo 0)\"",
            "    emit_detail ipv6_policy \"ip -6 rule show ok (\$RULE6_CNT rules)\"",
            "  else",
            "    echo \"IPV6_POLICY=0\"",
            "    emit_detail ipv6_policy \"\${RULE6_OUT:-ip -6 rule show failed}\"",
            "  fi",
            "else",
            "  echo \"IPV6_POLICY=0\"",
            "  emit_detail ipv6_policy \"skipped (IPv6 stack unavailable)\"",
            "fi",
            "if command -v iptables >/dev/null 2>&1; then",
            "  if IPT4_OUT=\"\$(iptables -t nat -L OUTPUT 2>&1)\"; then",
            "    echo \"IPV4_NAT=1\"",
            "    IPT4_VER=\"\$(iptables -V 2>&1 | head -n1 || true)\"",
            "    emit_detail ipv4_nat \"\$IPT4_VER | nat OUTPUT ok\"",
            "  else",
            "    echo \"IPV4_NAT=0\"",
            "    emit_detail ipv4_nat \"\${IPT4_OUT:-iptables -t nat failed}\"",
            "  fi",
            "else",
            "  echo \"IPV4_NAT=0\"",
            "  emit_detail ipv4_nat \"iptables binary not found\"",
            "fi",
            "if [ \"\$V6_OK\" -eq 1 ]; then",
            "  if command -v ip6tables >/dev/null 2>&1; then",
            "    if IPT6_OUT=\"\$(ip6tables -t nat -L OUTPUT 2>&1)\"; then",
            "      echo \"IPV6_NAT=1\"",
            "      IPT6_VER=\"\$(ip6tables -V 2>&1 | head -n1 || true)\"",
            "      emit_detail ipv6_nat \"\$IPT6_VER | nat OUTPUT ok\"",
            "    else",
            "      echo \"IPV6_NAT=0\"",
            "      emit_detail ipv6_nat \"\${IPT6_OUT:-ip6tables -t nat failed}\"",
            "    fi",
            "  else",
            "    echo \"IPV6_NAT=0\"",
            "    emit_detail ipv6_nat \"ip6tables binary not found\"",
            "  fi",
            "else",
            "  echo \"IPV6_NAT=0\"",
            "  emit_detail ipv6_nat \"skipped (IPv6 stack unavailable)\"",
            "fi",
            "SDK=\"\$(getprop ro.build.version.sdk 2>/dev/null | tr -d '\\r\\n ')\"",
            "if command -v ndc >/dev/null 2>&1; then",
            "  NDC_PATH=\"\$(command -v ndc)\"",
            "  NDC_OUT=\"\$(ndc resolver setnetdns 2>&1 || true)\"",
            "  case \"\$NDC_OUT\" in",
            "    *\"Command not recognized\"*|*\"Unknown command\"*|*\"not found\"*)",
            "      echo \"NDC_SETNETDNS=0\"",
            "      ;;",
            "    *\"Wrong number\"*|*\"Missing\"*|*\"Usage\"*|*\"usage\"*|*\"netId\"*|*\"setnetdns\"*)",
            "      echo \"NDC_SETNETDNS=1\"",
            "      ;;",
            "    *)",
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
            "  emit_detail ndc_setnetdns \"SDK=\${SDK:-unknown} | \$NDC_PATH | \${NDC_OUT:-no output}\"",
            "else",
            "  echo \"NDC_SETNETDNS=0\"",
            "  emit_detail ndc_setnetdns \"SDK=\${SDK:-unknown} | ndc binary not found\"",
            "fi",
        ).joinToString("\n")
    }

    fun parseProbeOutput(
        output: String,
        checkedAtMillis: Long = System.currentTimeMillis(),
    ): KernelCapabilities {
        val map = mutableMapOf<String, String>()
        val configs = linkedMapOf<String, String>()
        val details = linkedMapOf<String, String>()
        output.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            val sep = line.indexOf('=')
            if (sep <= 0) return@forEach
            val key = line.substring(0, sep).trim()
            val value = line.substring(sep + 1).trim()
            when {
                key.startsWith(CFG_PREFIX) -> {
                    val cfgName = key.removePrefix(CFG_PREFIX).trim()
                    if (cfgName.isNotEmpty() && value.isNotEmpty()) {
                        configs[cfgName] = value
                    }
                }
                key.startsWith(DETAIL_PREFIX) -> {
                    val detailKey = key.removePrefix(DETAIL_PREFIX).trim()
                    if (detailKey.isNotEmpty() && value.isNotEmpty()) {
                        details[detailKey] = value
                    }
                }
                else -> {
                    map[key] = value
                }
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
            configSource = map["CONFIG_SOURCE"].orEmpty(),
            kernelConfigs = configs,
            probeDetails = details,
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
