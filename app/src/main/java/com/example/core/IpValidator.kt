package com.example.core

import android.content.Context
import androidx.annotation.StringRes
import com.example.R
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

data class ValidationMessage(
    @StringRes val resId: Int,
    val args: List<Any> = emptyList(),
    val fallbackText: String,
) {
    fun resolve(context: Context): String =
        if (args.isEmpty()) context.getString(resId)
        else context.getString(resId, *args.toTypedArray())
}

class ProfileValidationException(
    val validationMessage: ValidationMessage,
) : IllegalArgumentException(validationMessage.fallbackText)

object IpValidator {

    private val INTERFACE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9._-]{0,14}$")
    private val IPV4_REGEX = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")
    private val IPV6_CHAR_REGEX = Regex("^[0-9a-fA-F:]+(\\.[0-9]{1,3}){0,3}$")

    fun isValidInterfaceName(name: String): Boolean {
        val trimmed = name.trim()
        return INTERFACE_REGEX.matches(trimmed)
    }

    /**
     * Parses a single interface name or a comma-separated list of interface names.
     * Intentionally does NOT split on ';' or whitespace so shell-injection payloads fail validation.
     */
    fun parseInterfaceList(raw: String): List<String> {
        return raw.split(',', '，')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    fun validateInterfaceSelection(raw: String): Pair<List<String>, List<String>> {
        val tokens = parseInterfaceList(raw)
        val invalid = tokens.filterNot { isValidInterfaceName(it) }
        return tokens to invalid
    }

    /**
     * Parses a comma- or newline-separated list of Wi-Fi SSIDs, trimming whitespace
     * and stripping matching outer double-quotes when pasted from system output.
     */
    fun parseSsidList(raw: String): List<String> {
        return raw.split(',', '，', '\n')
            .map { token ->
                val trimmed = token.trim()
                if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
                    trimmed.substring(1, trimmed.length - 1)
                } else {
                    trimmed
                }
            }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    fun isValidWifiSsid(ssid: String): Boolean {
        if (ssid.isEmpty() || ssid.length > 64) return false
        return ssid.all { ch -> ch.code >= 32 && ch.code != 127 }
    }

    fun matchesWifiSsid(profile: GatewayProfile, currentSsid: String?): Boolean {
        if (!profile.wifiSsidMatchEnabled) return true
        val targets = parseSsidList(profile.matchedWifiSsids)
        if (targets.isEmpty()) return false
        val actual = currentSsid?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        return targets.any { it == actual }
    }

    fun isValidIpv4(ip: String): Boolean {
        val trimmed = ip.trim()
        val match = IPV4_REGEX.matchEntire(trimmed) ?: return false
        return match.groupValues.drop(1).all { octet ->
            val value = octet.toIntOrNull() ?: return false
            value in 0..255 && (octet == "0" || !octet.startsWith("0"))
        }
    }

    fun isValidPrefixLength(prefix: Int): Boolean = prefix in 1..32

    fun isValidIpv6(ip: String): Boolean {
        val raw = ip.trim()
        if (raw.isEmpty()) return false
        // Strip optional zone suffix only if strictly alphanumeric interface name
        val parts = raw.split("%", limit = 2)
        val addrPart = parts[0]
        if (parts.size == 2 && !isValidInterfaceName(parts[1])) return false
        if (!addrPart.contains(":") || !IPV6_CHAR_REGEX.matches(addrPart)) return false
        // Avoid accidental IPv4-only strings or triple colons
        if (addrPart.contains(":::")) return false
        val doubleColonCount = Regex("::").findAll(addrPart).count()
        if (doubleColonCount > 1) return false

        return try {
            val parsed = parseNumericIp(addrPart)
            parsed is Inet6Address
        } catch (_: Exception) {
            false
        }
    }

    private val HOSTNAME_LABEL_REGEX = Regex("^[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?$")

    fun isValidHostname(host: String): Boolean {
        val clean = host.trim().trimEnd('.')
        if (clean.isEmpty() || clean.length > 253) return false
        if (clean.startsWith("-") || clean.contains("..")) return false
        val labels = clean.split('.')
        return labels.all { HOSTNAME_LABEL_REGEX.matches(it) } && !isValidIpv4(clean)
    }

    fun isValidHostnameOrIp(value: String): Boolean {
        val clean = value.trim()
        if (clean.isEmpty() || clean.startsWith("-")) return false
        return isValidIpv4(clean) || isValidIpv6(clean) || isValidHostname(clean)
    }

    fun parseDnsList(raw: String): List<String> {
        return raw.split(',', '，', ';', '；', '\n', ' ')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    fun validateIpv4DnsList(raw: String): Pair<List<String>, List<String>> {
        val tokens = parseDnsList(raw)
        val invalid = tokens.filterNot { isValidIpv4(it) }
        return tokens to invalid
    }

    fun validateIpv6DnsList(raw: String): Pair<List<String>, List<String>> {
        val tokens = parseDnsList(raw)
        val invalid = tokens.filterNot { isValidIpv6(it) }
        return tokens to invalid
    }

    fun stripZoneId(ipv6: String): String = unwrapIpv6Brackets(ipv6).substringBefore("%")

    /**
     * Strips surrounding URI brackets (e.g. `[fe80::1]` -> `fe80::1`) when users paste bracketed IPv6 literals.
     */
    fun unwrapIpv6Brackets(input: String): String {
        val trimmed = input.trim()
        return if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.contains(":")) {
            trimmed.substring(1, trimmed.length - 1).trim()
        } else {
            trimmed
        }
    }

    /**
     * Returns true when [ip] is an IPv6 link-local address (`fe80::/10`), which requires a scope/interface on Linux/Android.
     */
    fun isLinkLocalIpv6(ip: String): Boolean {
        val clean = unwrapIpv6Brackets(ip)
        if (!isValidIpv6(clean)) return false
        val addrPart = clean.substringBefore("%")
        return try {
            val parsed = parseNumericIp(addrPart)
            parsed is Inet6Address && parsed.isLinkLocalAddress
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Returns true when [ip] is an IPv6 Unique Local Address (`fc00::/7`, i.e., `fc00::`–`fdff::`).
     */
    fun isUlaIpv6(ip: String): Boolean {
        val clean = unwrapIpv6Brackets(ip)
        if (!isValidIpv6(clean)) return false
        val addrPart = clean.substringBefore("%")
        return try {
            val parsed = parseNumericIp(addrPart)
            if (parsed is Inet6Address) {
                (parsed.address[0].toInt() and 0xFE) == 0xFC
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun isLoopbackIpv6(ip: String): Boolean {
        val clean = unwrapIpv6Brackets(ip)
        if (!isValidIpv6(clean)) return false
        val addrPart = clean.substringBefore("%")
        return try {
            val parsed = parseNumericIp(addrPart)
            parsed is Inet6Address && parsed.isLoopbackAddress
        } catch (_: Exception) {
            false
        }
    }

    fun prefixToSubnetMask(prefix: Int): String {
        if (prefix !in 0..32) return "255.255.255.0"
        val mask = if (prefix == 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        return "${(mask shr 24) and 0xFF}.${(mask shr 16) and 0xFF}.${(mask shr 8) and 0xFF}.${mask and 0xFF}"
    }

    fun subnetMaskToPrefix(mask: String): Int? {
        if (!isValidIpv4(mask)) return null
        val octets = mask.trim().split(".").map { it.toInt() }
        val value = (octets[0].toLong() shl 24) or
            (octets[1].toLong() shl 16) or
            (octets[2].toLong() shl 8) or
            octets[3].toLong()
        var seenZero = false
        var count = 0
        for (bit in 31 downTo 0) {
            val isOne = ((value shr bit) and 1L) == 1L
            if (isOne) {
                if (seenZero) return null
                count++
            } else {
                seenZero = true
            }
        }
        return count.takeIf { it in 1..32 }
    }

    /**
     * Checks if hostA and hostB belong to the same IPv4 subnet given prefix length.
     */
    fun isSameIpv4Subnet(ipA: String, ipB: String, prefix: Int): Boolean {
        if (!isValidIpv4(ipA) || !isValidIpv4(ipB) || prefix !in 1..32) return false
        val mask = (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val a = ipv4ToLong(ipA) and mask
        val b = ipv4ToLong(ipB) and mask
        return a == b
    }

    /**
     * Returns the canonical network CIDR (e.g. "192.168.1.0/24") for a given IPv4 address and prefix.
     */
    fun ipv4NetworkCidr(ip: String, prefix: Int): String? {
        if (!isValidIpv4(ip) || prefix !in 1..32) return null
        val mask = (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val net = ipv4ToLong(ip) and mask
        val netIp = "${(net shr 24) and 0xFF}.${(net shr 16) and 0xFF}.${(net shr 8) and 0xFF}.${net and 0xFF}"
        return "$netIp/$prefix"
    }

    private fun ipv4ToLong(ip: String): Long {
        val p = ip.trim().split(".").map { it.toLong() }
        return (p[0] shl 24) or (p[1] shl 16) or (p[2] shl 8) or p[3]
    }

    /**
     * Parse IPv6 or IPv4 literal strictly without triggering DNS resolution.
     */
    private fun parseNumericIp(literal: String): InetAddress {
        val trimmed = literal.trim()
        // For pure IPv6 strings without dots, parse manually into 16 bytes to guarantee no DNS lookup
        if (trimmed.contains(":") && !trimmed.contains(".")) {
            val bytes = parseIpv6Bytes(trimmed)
                ?: throw IllegalArgumentException("Invalid IPv6 address")
            return InetAddress.getByAddress(bytes)
        }
        // Embedded IPv4-in-IPv6 (e.g., ::ffff:192.0.2.128)
        if (trimmed.contains(":") && trimmed.contains(".")) {
            val lastColon = trimmed.lastIndexOf(':')
            val ipv4Part = trimmed.substring(lastColon + 1)
            if (!isValidIpv4(ipv4Part)) throw IllegalArgumentException("Invalid embedded IPv4")
            val v4 = ipv4Part.split(".").map { it.toInt() }
            val hex1 = "%x%02x".format(v4[0], v4[1])
            val hex2 = "%x%02x".format(v4[2], v4[3])
            val rewritten = trimmed.substring(0, lastColon + 1) + "$hex1:$hex2"
            val bytes = parseIpv6Bytes(rewritten)
                ?: throw IllegalArgumentException("Invalid IPv6 address")
            return InetAddress.getByAddress(bytes)
        }
        if (!isValidIpv4(trimmed)) throw IllegalArgumentException("Invalid IPv4 address")
        val v4Bytes = trimmed.split(".").map { it.toInt().toByte() }.toByteArray()
        val addr = InetAddress.getByAddress(v4Bytes)
        check(addr is Inet4Address)
        return addr
    }

    private fun parseIpv6Bytes(addr: String): ByteArray? {
        val sides = addr.split("::")
        if (sides.size > 2) return null

        val left = if (sides[0].isEmpty()) emptyList() else sides[0].split(":")
        val right = if (sides.size == 2 && sides[1].isNotEmpty()) sides[1].split(":") else emptyList()

        val groups = if (sides.size == 2) {
            val missing = 8 - (left.size + right.size)
            if (missing < 1) return null
            left + List(missing) { "0" } + right
        } else {
            if (left.size != 8) return null
            left
        }

        val bytes = ByteArray(16)
        for (i in 0 until 8) {
            val group = groups[i]
            if (group.isEmpty() || group.length > 4) return null
            val value = group.toIntOrNull(16) ?: return null
            if (value !in 0..0xFFFF) return null
            bytes[i * 2] = ((value shr 8) and 0xFF).toByte()
            bytes[i * 2 + 1] = (value and 0xFF).toByte()
        }
        return bytes
    }

    fun validateProfile(profile: GatewayProfile): List<String> =
        validateProfileMessages(profile).map { it.fallbackText }

    fun validateProfileMessages(profile: GatewayProfile): List<ValidationMessage> {
        val errors = mutableListOf<ValidationMessage>()
        if (profile.name.isBlank()) {
            errors.add(ValidationMessage(R.string.val_name_required, fallbackText = "Please enter a profile name"))
        }
        val (ifaceTokens, invalidIfaces) = validateInterfaceSelection(profile.interfaceName)
        when {
            ifaceTokens.isEmpty() ->
                errors.add(ValidationMessage(R.string.val_iface_required, fallbackText = "Select at least one interface or auto mode"))
            ifaceTokens.size > 1 && ifaceTokens.any { it.equals(GatewayCommandBuilder.AUTO_INTERFACE, ignoreCase = true) } ->
                errors.add(ValidationMessage(R.string.val_auto_iface_exclusive, fallbackText = "Auto mode cannot be combined with specific interfaces"))
            invalidIfaces.isNotEmpty() -> {
                val joined = invalidIfaces.joinToString(", ")
                errors.add(ValidationMessage(R.string.val_iface_invalid, listOf(joined), "Invalid interface name: $joined"))
            }
        }

        if (!profile.keepCurrentIpv4) {
            if (profile.ipv4Address.isBlank()) {
                errors.add(ValidationMessage(R.string.val_ipv4_required, fallbackText = "Enter an IPv4 address when keep current IPv4 is disabled"))
            } else if (!isValidIpv4(profile.ipv4Address)) {
                errors.add(ValidationMessage(R.string.val_ipv4_invalid, listOf(profile.ipv4Address), "Invalid IPv4 address: ${profile.ipv4Address}"))
            }
            if (!isValidPrefixLength(profile.ipv4Prefix)) {
                errors.add(ValidationMessage(R.string.val_prefix_range, fallbackText = "Prefix length must be between 1 and 32"))
            }
        }

        if (profile.ipv4Gateway.isNotBlank() && !isValidIpv4(profile.ipv4Gateway)) {
            errors.add(ValidationMessage(R.string.val_ipv4_gw_invalid, listOf(profile.ipv4Gateway), "Invalid IPv4 gateway: ${profile.ipv4Gateway}"))
        }

        val (v4DnsList, v4Invalid) = validateIpv4DnsList(profile.ipv4Dns)
        if (v4Invalid.isNotEmpty()) {
            val joined = v4Invalid.joinToString(", ")
            errors.add(ValidationMessage(R.string.val_ipv4_dns_invalid, listOf(joined), "Invalid IPv4 DNS: $joined"))
        }

        if (profile.ipv6Enabled) {
            if (profile.ipv6Gateway.isNotBlank() && !isValidIpv6(profile.ipv6Gateway)) {
                errors.add(ValidationMessage(R.string.val_ipv6_gw_invalid, listOf(profile.ipv6Gateway), "Invalid IPv6 gateway: ${profile.ipv6Gateway}"))
            }
            val (_, v6Invalid) = validateIpv6DnsList(profile.ipv6Dns)
            if (v6Invalid.isNotEmpty()) {
                val joined = v6Invalid.joinToString(", ")
                errors.add(ValidationMessage(R.string.val_ipv6_dns_invalid, listOf(joined), "Invalid IPv6 DNS: $joined"))
            }
        }

        val hasAnyAction = (!profile.keepCurrentIpv4 && profile.ipv4Address.isNotBlank()) ||
            profile.ipv4Gateway.isNotBlank() ||
            v4DnsList.isNotEmpty() ||
            (profile.ipv6Enabled && (profile.ipv6Gateway.isNotBlank() || parseDnsList(profile.ipv6Dns).isNotEmpty()))

        if (!hasAnyAction) {
            errors.add(ValidationMessage(R.string.val_action_required, fallbackText = "Configure at least one IPv4 address, gateway, or DNS entry"))
        }

        if (profile.wifiSsidMatchEnabled) {
            val ssids = parseSsidList(profile.matchedWifiSsids)
            if (ssids.isEmpty()) {
                errors.add(ValidationMessage(R.string.val_wifi_ssid_required, fallbackText = "Enter at least one Wi-Fi SSID when matching is enabled"))
            } else {
                val invalidSsids = ssids.filterNot { isValidWifiSsid(it) }
                if (invalidSsids.isNotEmpty()) {
                    val joined = invalidSsids.joinToString(", ")
                    errors.add(ValidationMessage(R.string.val_wifi_ssid_invalid, listOf(joined), "Invalid or overly long Wi-Fi SSID: $joined"))
                }
            }
        }

        return errors
    }
}
