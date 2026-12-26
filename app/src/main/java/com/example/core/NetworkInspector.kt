package com.example.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.example.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.URL
import java.util.Collections
import javax.net.ssl.HttpsURLConnection

class NetworkInspector(
    private val context: Context,
    private val rootShell: RootShell,
) {

    suspend fun inspectAllInterfaces(useRootEnrichment: Boolean): List<InterfaceSnapshot> =
        withContext(Dispatchers.IO) {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val activeNetwork = cm.activeNetwork
            val activeLp: LinkProperties? = activeNetwork?.let { cm.getLinkProperties(it) }
            val activeIfaceName = activeLp?.interfaceName

            val lpMap = mutableMapOf<String, Pair<LinkProperties, Int?>>()
            @Suppress("DEPRECATION")
            val allNetworks = cm.allNetworks
            for (net in allNetworks) {
                val lp = cm.getLinkProperties(net) ?: continue
                val caps = cm.getNetworkCapabilities(net)
                val name = lp.interfaceName ?: continue
                // Include Wi-Fi, Ethernet, USB, and any other non-cellular / non-VPN LAN interface
                val isLanTransport = (caps == null && isRelevantLanInterface(name)) ||
                    (caps != null && (
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                                caps.hasTransport(NetworkCapabilities.TRANSPORT_USB)) ||
                            (!caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                                isRelevantLanInterface(name))
                        )) ||
                    (name == activeIfaceName && isRelevantLanInterface(name))
                if (isLanTransport) {
                    val netId = net.toString().toIntOrNull()?.takeIf { it > 0 }
                        ?: ((net.networkHandle ushr 32).toInt().takeIf { it > 0 })
                    lpMap[name] = lp to netId
                }
            }

            val results = mutableMapOf<String, InterfaceSnapshot>()

            // 1. Collect from ConnectivityManager LinkProperties (most accurate for DNS + gateways)
            for ((name, pair) in lpMap) {
                val (lp, netId) = pair
                val v4Link = lp.linkAddresses.firstOrNull { it.address is Inet4Address }
                val v4Addr = v4Link?.address?.hostAddress.orEmpty()
                val v4Prefix = v4Link?.prefixLength ?: 24
                val v6Details = lp.linkAddresses
                    .filter { it.address is Inet6Address }
                    .mapNotNull { la ->
                        val addr = la.address.hostAddress?.substringBefore("%") ?: return@mapNotNull null
                        classifyIpv6Address(addr, la.prefixLength)
                    }
                    .distinctBy { it.address.lowercase() }
                    .sortedWith(IPV6_INFO_COMPARATOR)
                val v6Addrs = v6Details.map { it.address }

                val v4Gw = lp.routes
                    .firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
                    ?.gateway?.hostAddress.orEmpty()

                val v6Gw = lp.routes
                    .firstOrNull { it.isDefaultRoute && it.gateway is Inet6Address }
                    ?.gateway?.hostAddress?.substringBefore("%").orEmpty()

                val v4Dns = lp.dnsServers.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }
                val v6Dns = lp.dnsServers.filterIsInstance<Inet6Address>().mapNotNull {
                    it.hostAddress?.substringBefore("%")
                }

                results[name] = InterfaceSnapshot(
                    interfaceName = name,
                    netId = netId,
                    isUp = true,
                    isDefaultActive = name == activeIfaceName,
                    ipv4Address = v4Addr,
                    ipv4Prefix = v4Prefix,
                    ipv4Gateway = v4Gw,
                    ipv4DnsServers = v4Dns,
                    ipv6Addresses = v6Addrs,
                    ipv6AddressDetails = v6Details,
                    ipv6Gateway = v6Gw,
                    ipv6DnsServers = v6Dns,
                    systemIpv4Address = v4Addr,
                    systemIpv4Prefix = v4Prefix,
                    systemIpv4Gateway = v4Gw,
                    systemIpv4DnsServers = v4Dns,
                    systemIpv6Gateway = v6Gw,
                    systemIpv6DnsServers = v6Dns,
                    macAddressMode = if (isLikelyWiredInterface(name)) {
                        MacAddressMode.NOT_APPLICABLE
                    } else {
                        MacAddressMode.UNKNOWN
                    },
                )
            }

            // 2. Discover additional physical/LAN interfaces using denylist (supports arbitrary names)
            try {
                val enumIfaces = NetworkInterface.getNetworkInterfaces()
                if (enumIfaces != null) {
                    for (nif in Collections.list(enumIfaces)) {
                        val name = nif.name ?: continue
                        if (!isRelevantLanInterface(name)) continue
                        if (results.containsKey(name)) continue

                        val addrs = nif.interfaceAddresses.orEmpty()
                        val v4 = addrs.firstOrNull { it.address is Inet4Address }
                        val v6Details = addrs
                            .filter { it.address is Inet6Address }
                            .mapNotNull { ia ->
                                val addr = ia.address.hostAddress?.substringBefore("%") ?: return@mapNotNull null
                                val prefix = ia.networkPrefixLength.toInt().takeIf { it in 0..128 } ?: 64
                                classifyIpv6Address(addr, prefix)
                            }
                            .distinctBy { it.address.lowercase() }
                            .sortedWith(IPV6_INFO_COMPARATOR)
                        val v6s = v6Details.map { it.address }
                        val v4Addr = v4?.address?.hostAddress.orEmpty()
                        val v4Prefix = v4?.networkPrefixLength?.toInt() ?: 24

                        val mac = try {
                            nif.hardwareAddress?.joinToString(":") { "%02X".format(it) }.orEmpty()
                        } catch (_: Exception) {
                            ""
                        }

                        results[name] = InterfaceSnapshot(
                            interfaceName = name,
                            isUp = nif.isUp,
                            isDefaultActive = name == activeIfaceName,
                            ipv4Address = v4Addr,
                            ipv4Prefix = v4Prefix,
                            ipv6Addresses = v6s,
                            ipv6AddressDetails = v6Details,
                            systemIpv4Address = v4Addr,
                            systemIpv4Prefix = v4Prefix,
                            macAddress = mac,
                            macAddressMode = classifyMacAddressMode(
                                interfaceName = name,
                                currentMac = mac,
                            ),
                        )
                    }
                }
            } catch (_: Exception) {
                // Ignore interface enumeration failures on restricted builds
            }

            // 3. Optionally enrich runtime state directly from kernel in a SINGLE su call
            //    (avoids spawning ~10+ sequential su processes on startup/refresh).
            if (useRootEnrichment) {
                val validIfaces = results.keys.filter { IpValidator.isValidInterfaceName(it) }
                val batchRes = rootShell.execute(
                    buildBatchedKernelInspectScript(validIfaces),
                    timeoutSeconds = 12,
                )
                if (batchRes.isSuccess && batchRes.stdout.isNotBlank()) {
                    val sections = parseBatchedKernelOutput(batchRes.stdout)
                    val resolverDump = sections["DNSRESOLVER"].orEmpty()
                    val natV4Target = parseDnatTarget(sections["NAT4"].orEmpty(), isIpv6 = false)
                    val natV6Target = parseDnatTarget(sections["NAT6"].orEmpty(), isIpv6 = true)
                    val (wifiInfoMac, wifiRandSetting, wifiRandMacHint) =
                        parseActiveWifiMacInfo(sections["WIFI_MAC"].orEmpty())

                    for (name in validIfaces) {
                        val snap = results[name] ?: continue
                        val isWifi = isLikelyWifiInterface(name)
                        val linkOut = if (isWifi) sections["LINK:$name"].orEmpty() else ""
                        results[name] = enrichFromSections(
                            snapshot = snap,
                            dnsResolverDump = resolverDump,
                            natV4Dns = natV4Target,
                            natV6Dns = natV6Target,
                            addr4Output = sections["ADDR4:$name"].orEmpty(),
                            addr6Output = sections["ADDR6:$name"].orEmpty(),
                            route4Output = sections["ROUTE4:$name"].orEmpty(),
                            route6Output = sections["ROUTE6:$name"].orEmpty(),
                            linkOutput = linkOut,
                            wifiInfoMac = if (isWifi) wifiInfoMac else null,
                            wifiRandomizationSetting = if (isWifi) wifiRandSetting else null,
                            wifiRandomizedMacHint = if (isWifi) wifiRandMacHint else null,
                        )
                    }
                }
            }

            val sorted = results.values.sortedWith(
                compareByDescending<InterfaceSnapshot> { it.isDefaultActive }
                    .thenByDescending { it.isUp }
                    .thenByDescending { it.ipv4Address.isNotBlank() }
                    .thenBy { it.interfaceName },
            )

            // Guarantee at least wlan0 placeholder entry if device exposes no active LAN interface yet
            if (sorted.isEmpty()) {
                listOf(InterfaceSnapshot(interfaceName = "wlan0", isUp = false))
            } else {
                sorted
            }
        }

    private fun enrichFromSections(
        snapshot: InterfaceSnapshot,
        dnsResolverDump: String,
        natV4Dns: String?,
        natV6Dns: String?,
        addr4Output: String,
        addr6Output: String,
        route4Output: String,
        route6Output: String,
        linkOutput: String = "",
        wifiInfoMac: String? = null,
        wifiRandomizationSetting: Int? = null,
        wifiRandomizedMacHint: String? = null,
    ): InterfaceSnapshot {
        var v4Addr = snapshot.ipv4Address
        var v4Prefix = snapshot.ipv4Prefix
        var v4Gw = snapshot.ipv4Gateway
        var v6Gw = snapshot.ipv6Gateway
        var v4Dns = snapshot.ipv4DnsServers
        var v6Dns = snapshot.ipv6DnsServers
        var v6Details = snapshot.ipv6AddressDetails
        var v6Addrs = snapshot.ipv6Addresses
        val overrideNotes = mutableListOf<String>()

        if (addr4Output.isNotBlank()) {
            val cidrMatch = Regex("""inet\s+(\d+\.\d+\.\d+\.\d+)/(\d+)""").find(addr4Output)
            if (cidrMatch != null) {
                val parsedIp = cidrMatch.groupValues[1]
                val parsedPrefix = cidrMatch.groupValues[2].toIntOrNull()
                if (IpValidator.isValidIpv4(parsedIp) && parsedPrefix != null && parsedPrefix in 1..32) {
                    v4Addr = parsedIp
                    v4Prefix = parsedPrefix
                }
            }
        }

        if (addr6Output.isNotBlank()) {
            val parsedV6 = parseIp6AddrShow(addr6Output)
            if (parsedV6.isNotEmpty()) {
                v6Details = parsedV6
                v6Addrs = parsedV6.map { it.address }
            }
        }

        if (route4Output.isNotBlank()) {
            val parsed = parseDefaultGateway(route4Output)
            if (parsed != null && IpValidator.isValidIpv4(parsed)) {
                v4Gw = parsed
            }
        }

        if (route6Output.isNotBlank()) {
            val parsed = parseDefaultGateway(route6Output, isIpv6 = true)
            if (parsed != null && IpValidator.isValidIpv6(parsed)) {
                v6Gw = IpValidator.stripZoneId(parsed)
            }
        }

        val netId = snapshot.netId
        if (netId != null && dnsResolverDump.isNotBlank()) {
            val (resolverV4, resolverV6) = parseDnsResolverServers(dnsResolverDump, netId)
            if (resolverV4.isNotEmpty() || resolverV6.isNotEmpty()) {
                v4Dns = resolverV4
                v6Dns = resolverV6
            }
        }

        if (natV4Dns != null) {
            v4Dns = listOf(natV4Dns)
            overrideNotes.add(context.getString(R.string.dns_override_ipv4_nat))
        }
        if (natV6Dns != null) {
            v6Dns = listOf(natV6Dns)
            overrideNotes.add(context.getString(R.string.dns_override_ipv6_nat))
        }

        val currentMac = normalizeMac(parseLinkEtherMac(linkOutput))
            ?: normalizeMac(wifiInfoMac)
            ?: normalizeMac(snapshot.macAddress)
            ?: ""
        val permMac = normalizeMac(parsePermanentMac(linkOutput))
        val macMode = classifyMacAddressMode(
            interfaceName = snapshot.interfaceName,
            currentMac = currentMac,
            permanentMac = permMac,
            randomizationSetting = wifiRandomizationSetting,
            randomizedMacHint = wifiRandomizedMacHint,
        )

        return snapshot.copy(
            ipv4Address = v4Addr,
            ipv4Prefix = v4Prefix,
            ipv4Gateway = v4Gw,
            ipv6Addresses = v6Addrs,
            ipv6AddressDetails = v6Details,
            ipv6Gateway = v6Gw,
            ipv4DnsServers = v4Dns,
            ipv6DnsServers = v6Dns,
            activeDnsOverrideNote = overrideNotes.joinToString(" · "),
            macAddress = currentMac,
            macAddressMode = macMode,
        )
    }

    internal fun parseDnatTarget(iptablesOutput: String, isIpv6: Boolean): String? {
        val regex = if (isIpv6) {
            Regex("""--to-destination\s+\[([^\]]+)]:53""")
        } else {
            Regex("""--to-destination\s+(\d+\.\d+\.\d+\.\d+):53""")
        }
        val match = regex.find(iptablesOutput) ?: return null
        val target = match.groupValues[1].trim()
        return if (isIpv6) {
            target.takeIf { IpValidator.isValidIpv6(it) }
        } else {
            target.takeIf { IpValidator.isValidIpv4(it) }
        }
    }

    internal fun parseDefaultGateway(routeOutput: String, isIpv6: Boolean = false): String? {
        val defaultGwRegex = Regex("""^default\s+via\s+(\S+)""")
        val metricRegex = Regex("""\bmetric\s+(\d+)\b""")
        val prefRegex = Regex("""\bpref\s+(high|medium|low)\b""", RegexOption.IGNORE_CASE)
        val defaultMetric = if (isIpv6) 1024 else 0

        var bestGw: String? = null
        var bestMetric = Int.MAX_VALUE
        var bestPrefRank = Int.MAX_VALUE

        for (rawLine in routeOutput.lineSequence()) {
            val line = rawLine.trim()
            val match = defaultGwRegex.find(line) ?: continue
            val gw = match.groupValues[1]
            val metric = metricRegex.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: defaultMetric
            val prefRank = when (prefRegex.find(line)?.groupValues?.get(1)?.lowercase()) {
                "high" -> 0
                "low" -> 2
                else -> 1 // medium
            }
            if (bestGw == null ||
                metric < bestMetric ||
                (metric == bestMetric && prefRank < bestPrefRank)
            ) {
                bestGw = gw
                bestMetric = metric
                bestPrefRank = prefRank
            }
        }
        return bestGw
    }

    internal fun parseDnsResolverServers(dump: String, targetNetId: Int): Pair<List<String>, List<String>> {
        val v4 = mutableListOf<String>()
        val v6 = mutableListOf<String>()
        val netIdHeaderRegex = Regex("""^\s*NetId:\s*(\d+)\b""", RegexOption.IGNORE_CASE)
        val serverSectionRegex = Regex("""^\s*DNS servers:""", RegexOption.IGNORE_CASE)
        val serverEntryRegex = Regex("""^\s*([0-9a-fA-F:.]+)\s*\(""")

        var inTargetNet = false
        var inServersSection = false

        for (line in dump.lineSequence()) {
            val headerMatch = netIdHeaderRegex.find(line)
            if (headerMatch != null) {
                val id = headerMatch.groupValues[1].toIntOrNull()
                if (inTargetNet && id != targetNetId) break
                inTargetNet = (id == targetNetId)
                inServersSection = false
                continue
            }
            if (!inTargetNet) continue

            if (serverSectionRegex.containsMatchIn(line)) {
                inServersSection = true
                continue
            }
            if (inServersSection) {
                val entryMatch = serverEntryRegex.find(line)
                if (entryMatch != null) {
                    val ip = entryMatch.groupValues[1].trim()
                    when {
                        IpValidator.isValidIpv4(ip) && !v4.contains(ip) -> v4.add(ip)
                        IpValidator.isValidIpv6(ip) && !v6.contains(ip) -> v6.add(ip)
                    }
                } else if (line.isNotBlank() && !line.trimStart().startsWith("No ")) {
                    // Also handle plain IP-only server lines without stats parentheses
                    val token = line.trim().split(" ", "\t").firstOrNull().orEmpty()
                    when {
                        IpValidator.isValidIpv4(token) && !v4.contains(token) -> v4.add(token)
                        IpValidator.isValidIpv6(token) && !v6.contains(token) -> v6.add(token)
                        else -> inServersSection = false
                    }
                }
            }
        }
        return v4 to v6
    }

    suspend fun detectCurrentWifiSsid(
        useRoot: Boolean,
        wifiInterfaceName: String? = null,
    ): String? = withContext(Dispatchers.IO) {
        val nonRootSsid = detectWifiSsidFromFramework()
        if (!useRoot) return@withContext nonRootSsid

        val safeIface = wifiInterfaceName?.trim()
            ?.takeIf { IpValidator.isValidInterfaceName(it) && isLikelyWifiInterface(it) }
            ?: "wlan0"

        // Root path works on Android 7–16 without requiring location permission
        val cmdRes = rootShell.execute("cmd wifi status 2>/dev/null", timeoutSeconds = 4)
        if (cmdRes.isSuccess && cmdRes.stdout.isNotBlank()) {
            val out = cmdRes.stdout
            parseWifiSsidFromOutput(out)?.let { return@withContext it }
            if (isWifiExplicitlyDisabledOrTurningOff(out)) {
                return@withContext null
            }
            if (isWifiExplicitlyDisconnected(out)) {
                // During rapid reconnects, `cmd wifi status` can briefly lag behind driver link state.
                // Check live driver output (iw/wpa_cli) without touching potentially stale framework caches.
                val liveRes = rootShell.execute(
                    "iw dev '$safeIface' link 2>/dev/null; echo ''; " +
                        "wpa_cli -i '$safeIface' status 2>/dev/null",
                    timeoutSeconds = 4,
                )
                if (liveRes.isSuccess && liveRes.stdout.isNotBlank()) {
                    parseWifiSsidFromOutput(liveRes.stdout)?.let { return@withContext it }
                }
                return@withContext null
            }
        }

        val fallbackRes = rootShell.execute(
            "iw dev '$safeIface' link 2>/dev/null; echo ''; " +
                "wpa_cli -i '$safeIface' status 2>/dev/null; echo ''; " +
                "dumpsys wifi 2>/dev/null | grep -m1 'mWifiInfo'",
            timeoutSeconds = 4,
        )
        if (fallbackRes.isSuccess && fallbackRes.stdout.isNotBlank()) {
            parseWifiSsidFromOutput(fallbackRes.stdout)?.let { return@withContext it }
        }
        nonRootSsid
    }

    private fun detectWifiSsidFromFramework(): String? = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            @Suppress("DEPRECATION")
            val wifiNet = cm.allNetworks.firstOrNull { net ->
                cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            }
            val caps = wifiNet?.let { cm.getNetworkCapabilities(it) }
            val info = caps?.transportInfo as? WifiInfo
            cleanWifiSsid(info?.ssid)?.let { return@runCatching it }
        }
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        @Suppress("DEPRECATION")
        val info = wm?.connectionInfo
        cleanWifiSsid(info?.ssid)
    }.getOrNull()

    suspend fun fetchPublicIps(): PublicIpState = withContext(Dispatchers.IO) {
        coroutineScope {
            val v4Deferred = async { fetchSinglePublicIp(PUBLIC_IPV4_URL, isIpv6 = false) }
            val v6Deferred = async { fetchSinglePublicIp(PUBLIC_IPV6_URL, isIpv6 = true) }
            PublicIpState(
                ipv4 = v4Deferred.await(),
                ipv6 = v6Deferred.await(),
                isFetching = false,
                fetchedAt = System.currentTimeMillis(),
            )
        }
    }

    private fun fetchSinglePublicIp(urlString: String, isIpv6: Boolean): String? {
        var connection: HttpsURLConnection? = null
        return try {
            val url = URL(urlString)
            val conn = (url.openConnection() as? HttpsURLConnection) ?: return null
            connection = conn
            conn.instanceFollowRedirects = false
            conn.requestMethod = "GET"
            conn.connectTimeout = PUBLIC_IP_TIMEOUT_MS
            conn.readTimeout = PUBLIC_IP_TIMEOUT_MS
            conn.useCaches = false
            conn.setRequestProperty("Cache-Control", "no-cache")
            conn.setRequestProperty("User-Agent", "GatewaySwitch/1.0")
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null

            val body = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(PUBLIC_IP_MAX_BYTES)
                var total = 0
                while (total < PUBLIC_IP_MAX_BYTES) {
                    val read = input.read(buf, 0, PUBLIC_IP_MAX_BYTES - total)
                    if (read == -1) break
                    out.write(buf, 0, read)
                    total += read
                }
                out.toString(Charsets.UTF_8.name())
            }
            parsePublicIpResponse(body, isIpv6 = isIpv6)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    companion object {
        const val PUBLIC_IPV4_URL = "https://ipv4.icanhazip.com"
        const val PUBLIC_IPV6_URL = "https://ipv6.icanhazip.com"
        private const val PUBLIC_IP_TIMEOUT_MS = 5000
        private const val PUBLIC_IP_MAX_BYTES = 128
        private const val BATCH_SECTION_PREFIX = "===GWSW_SEC:"
        private const val BATCH_SECTION_SUFFIX = "==="

        internal fun buildBatchedKernelInspectScript(interfaceNames: List<String>): String = buildString {
            appendLine("IP_BIN=/system/bin/ip")
            appendLine("[ -x \"\$IP_BIN\" ] || IP_BIN=ip")
            appendLine("echo '${BATCH_SECTION_PREFIX}DNSRESOLVER${BATCH_SECTION_SUFFIX}'")
            appendLine("dumpsys dnsresolver 2>/dev/null || true")
            appendLine("echo '${BATCH_SECTION_PREFIX}NAT4${BATCH_SECTION_SUFFIX}'")
            appendLine("iptables -t nat -S GWSW_DNS 2>/dev/null || true")
            appendLine("echo '${BATCH_SECTION_PREFIX}NAT6${BATCH_SECTION_SUFFIX}'")
            appendLine("ip6tables -t nat -S GWSW_DNS 2>/dev/null || true")
            val validIfaces = interfaceNames.filter { IpValidator.isValidInterfaceName(it) }
            if (validIfaces.any { isLikelyWifiInterface(it) }) {
                appendLine("echo '${BATCH_SECTION_PREFIX}WIFI_MAC${BATCH_SECTION_SUFFIX}'")
                appendLine(
                    "dumpsys wifi 2>/dev/null | awk '" +
                        "/mWifiInfo/ { print } " +
                        "/^[[:space:]]*(\\*[[:space:]]*)?ID:.*SSID:/ { print } " +
                        "/macRandomizationSetting|mRandomizedMacAddress|randomizedMac/ { print }" +
                        "' | head -n 300 || true",
                )
            }
            for (iface in validIfaces) {
                appendLine("echo '${BATCH_SECTION_PREFIX}ADDR4:$iface${BATCH_SECTION_SUFFIX}'")
                appendLine("\"\$IP_BIN\" -4 addr show dev '$iface' scope global 2>/dev/null || true")
                appendLine("echo '${BATCH_SECTION_PREFIX}ADDR6:$iface${BATCH_SECTION_SUFFIX}'")
                appendLine("\"\$IP_BIN\" -6 addr show dev '$iface' 2>/dev/null || true")
                appendLine("echo '${BATCH_SECTION_PREFIX}ROUTE4:$iface${BATCH_SECTION_SUFFIX}'")
                appendLine("\"\$IP_BIN\" -4 route show table all dev '$iface' 2>/dev/null || true")
                appendLine("echo '${BATCH_SECTION_PREFIX}ROUTE6:$iface${BATCH_SECTION_SUFFIX}'")
                appendLine("\"\$IP_BIN\" -6 route show table all dev '$iface' 2>/dev/null || true")
                if (isLikelyWifiInterface(iface)) {
                    appendLine("echo '${BATCH_SECTION_PREFIX}LINK:$iface${BATCH_SECTION_SUFFIX}'")
                    appendLine("\"\$IP_BIN\" link show dev '$iface' 2>/dev/null || true")
                    appendLine("cat '/sys/class/net/$iface/address' 2>/dev/null | sed 's/^/SYS_MAC: /' || true")
                    appendLine("if command -v ethtool >/dev/null 2>&1; then ethtool -P '$iface' 2>/dev/null || true; fi")
                }
            }
        }

        internal fun parseBatchedKernelOutput(output: String): Map<String, String> {
            val sections = mutableMapOf<String, StringBuilder>()
            var currentKey: String? = null
            for (rawLine in output.lineSequence()) {
                val trimmed = rawLine.trim()
                if (trimmed.startsWith(BATCH_SECTION_PREFIX) && trimmed.endsWith(BATCH_SECTION_SUFFIX)) {
                    val key = trimmed.removePrefix(BATCH_SECTION_PREFIX).removeSuffix(BATCH_SECTION_SUFFIX)
                    currentKey = key
                    sections.getOrPut(key) { StringBuilder() }
                    continue
                }
                val key = currentKey ?: continue
                val buf = sections.getOrPut(key) { StringBuilder() }
                if (buf.isNotEmpty()) buf.append('\n')
                buf.append(rawLine)
            }
            return sections.mapValues { it.value.toString() }
        }

        internal fun isLikelyWifiInterface(name: String): Boolean {
            val lower = name.trim().lowercase()
            return lower.startsWith("wlan") ||
                lower.startsWith("wifi") ||
                lower.startsWith("wlp") ||
                lower.startsWith("wls") ||
                lower.startsWith("wlo") ||
                lower.startsWith("wlx") ||
                lower.startsWith("mlan") ||
                lower.startsWith("swlan")
        }

        private val MAC_ADDRESS_REGEX = Regex("""\b([0-9a-fA-F]{2}(?::[0-9a-fA-F]{2}){5})\b""")
        private val LINK_ETHER_REGEX = Regex("""\blink/ether\s+([0-9a-fA-F]{2}(?::[0-9a-fA-F]{2}){5})\b""", RegexOption.IGNORE_CASE)
        private val SYS_MAC_REGEX = Regex("""^\s*SYS_MAC:\s*([0-9a-fA-F]{2}(?::[0-9a-fA-F]{2}){5})\s*$""", RegexOption.IGNORE_CASE)
        private val PERM_MAC_REGEX = Regex("""Permanent\s+address:\s*([0-9a-fA-F]{2}(?::[0-9a-fA-F]{2}){5})""", RegexOption.IGNORE_CASE)
        private val WIFI_INFO_MAC_REGEX = Regex("""\bMAC:\s*([0-9a-fA-F]{2}(?::[0-9a-fA-F]{2}){5})""", RegexOption.IGNORE_CASE)
        private val WIFI_INFO_NETID_REGEX = Regex("""\b(?:Net\s*ID|networkId)\s*[:=]\s*(\d+)""", RegexOption.IGNORE_CASE)
        private val WIFI_INFO_SSID_REGEX = Regex("""\bSSID:\s*"([^"]*)"""")
        private val CONFIG_ID_LINE_REGEX = Regex("""^\s*(\*)?\s*ID:\s*(\d+)\s+SSID:\s*"([^"]*)"""")
        private val MAC_RAND_SETTING_REGEX = Regex("""\bmacRandomizationSetting\s*[:=]\s*(\d+)""", RegexOption.IGNORE_CASE)
        private val RAND_MAC_ADDR_REGEX = Regex("""\bm?randomizedMac(?:Address)?\s*[:=]\s*([0-9a-fA-F]{2}(?::[0-9a-fA-F]{2}){5})""", RegexOption.IGNORE_CASE)

        internal fun normalizeMac(raw: String?): String? {
            val match = raw?.trim()?.let { MAC_ADDRESS_REGEX.find(it)?.groupValues?.get(1) } ?: return null
            val upper = match.uppercase()
            if (upper == "00:00:00:00:00:00" || upper == "02:00:00:00:00:00" || upper == "FF:FF:FF:FF:FF:FF") {
                return null
            }
            return upper
        }

        internal fun isLocallyAdministeredMac(mac: String): Boolean {
            val norm = normalizeMac(mac) ?: return false
            val firstOctet = norm.substring(0, 2).toIntOrNull(16) ?: return false
            return (firstOctet and 0x02) != 0 && (firstOctet and 0x01) == 0
        }

        internal fun parseLinkEtherMac(output: String): String? {
            LINK_ETHER_REGEX.find(output)?.groupValues?.get(1)?.let { return normalizeMac(it) }
            for (line in output.lineSequence()) {
                SYS_MAC_REGEX.matchEntire(line)?.groupValues?.get(1)?.let { return normalizeMac(it) }
            }
            return null
        }

        internal fun parsePermanentMac(output: String): String? =
            PERM_MAC_REGEX.find(output)?.groupValues?.get(1)?.let { normalizeMac(it) }

        internal data class WifiActiveMacInfo(
            val wifiInfoMac: String? = null,
            val randomizationSetting: Int? = null,
            val randomizedMacHint: String? = null,
        )

        internal fun parseActiveWifiMacInfo(dumpsysOutput: String): WifiActiveMacInfo {
            if (dumpsysOutput.isBlank()) return WifiActiveMacInfo()
            var wifiInfoMac: String? = null
            var activeNetId: Int? = null
            var activeSsid: String? = null

            for (rawLine in dumpsysOutput.lineSequence()) {
                if (rawLine.contains("mWifiInfo")) {
                    if (wifiInfoMac == null) {
                        wifiInfoMac = WIFI_INFO_MAC_REGEX.find(rawLine)?.groupValues?.get(1)?.let { normalizeMac(it) }
                    }
                    if (activeNetId == null) {
                        activeNetId = WIFI_INFO_NETID_REGEX.find(rawLine)?.groupValues?.get(1)?.toIntOrNull()
                    }
                    if (activeSsid == null) {
                        activeSsid = WIFI_INFO_SSID_REGEX.find(rawLine)?.groupValues?.get(1)?.let { cleanWifiSsid(it) }
                    }
                }
            }

            var blockMatchesActive = false
            var matchedRandSetting: Int? = null
            var matchedRandMac: String? = null
            var fallbackStarredSetting: Int? = null
            var fallbackStarredMac: String? = null
            var currentIsStarred = false

            for (rawLine in dumpsysOutput.lineSequence()) {
                val idMatch = CONFIG_ID_LINE_REGEX.find(rawLine)
                if (idMatch != null) {
                    currentIsStarred = idMatch.groupValues[1].isNotEmpty()
                    val blockId = idMatch.groupValues[2].toIntOrNull()
                    val blockSsid = cleanWifiSsid(idMatch.groupValues[3])
                    blockMatchesActive = (activeNetId != null && blockId == activeNetId) ||
                        (activeNetId == null && activeSsid != null && blockSsid == activeSsid)
                    continue
                }
                val randSetting = MAC_RAND_SETTING_REGEX.find(rawLine)?.groupValues?.get(1)?.toIntOrNull()
                if (randSetting != null) {
                    if (blockMatchesActive && matchedRandSetting == null) {
                        matchedRandSetting = randSetting
                    } else if (currentIsStarred && fallbackStarredSetting == null) {
                        fallbackStarredSetting = randSetting
                    }
                }
                val randMac = RAND_MAC_ADDR_REGEX.find(rawLine)?.groupValues?.get(1)?.let { normalizeMac(it) }
                if (randMac != null) {
                    if (blockMatchesActive && matchedRandMac == null) {
                        matchedRandMac = randMac
                    } else if (currentIsStarred && fallbackStarredMac == null) {
                        fallbackStarredMac = randMac
                    }
                }
            }

            return WifiActiveMacInfo(
                wifiInfoMac = wifiInfoMac,
                randomizationSetting = matchedRandSetting ?: fallbackStarredSetting,
                randomizedMacHint = matchedRandMac ?: fallbackStarredMac,
            )
        }

        internal fun classifyMacAddressMode(
            interfaceName: String,
            currentMac: String,
            permanentMac: String? = null,
            randomizationSetting: Int? = null,
            randomizedMacHint: String? = null,
        ): MacAddressMode {
            if (isLikelyWiredInterface(interfaceName)) return MacAddressMode.NOT_APPLICABLE
            if (!isLikelyWifiInterface(interfaceName)) return MacAddressMode.UNKNOWN

            val normCurrent = normalizeMac(currentMac)
            val normPerm = normalizeMac(permanentMac)
            if (normPerm != null && normCurrent != null) {
                return if (normCurrent == normPerm) MacAddressMode.DEVICE else MacAddressMode.RANDOMIZED
            }

            when (randomizationSetting) {
                0 -> return MacAddressMode.DEVICE
                1, 2, 3 -> return MacAddressMode.RANDOMIZED
            }

            val normHint = normalizeMac(randomizedMacHint)
            if (normHint != null && normCurrent != null && normCurrent == normHint) {
                return MacAddressMode.RANDOMIZED
            }

            if (normCurrent != null) {
                return if (isLocallyAdministeredMac(normCurrent)) {
                    MacAddressMode.RANDOMIZED
                } else {
                    MacAddressMode.DEVICE
                }
            }

            return MacAddressMode.UNKNOWN
        }

        internal fun isLikelyWiredInterface(name: String): Boolean {
            val lower = name.trim().lowercase()
            return lower.startsWith("eth") ||
                lower.startsWith("enp") ||
                lower.startsWith("enx") ||
                lower.startsWith("ens") ||
                lower.startsWith("eno") ||
                lower.startsWith("usb") ||
                lower.startsWith("rndis") ||
                lower.startsWith("lan")
        }

        internal fun cleanWifiSsid(raw: String?): String? {
            if (raw == null) return null
            var cleaned = raw.trim()
            if (cleaned.length >= 2 && cleaned.startsWith("\"") && cleaned.endsWith("\"")) {
                cleaned = cleaned.substring(1, cleaned.length - 1)
            }
            val lower = cleaned.lowercase()
            if (cleaned.isEmpty() ||
                lower == "<unknown ssid>" ||
                lower == "unknown ssid" ||
                lower == "0x" ||
                lower == "none" ||
                lower == "null"
            ) {
                return null
            }
            return cleaned
        }

        private val WIFI_DISABLED_REGEX = Regex(
            """Wifi is (?:disabled|turning off)""",
            RegexOption.IGNORE_CASE,
        )
        private val WIFI_DISCONNECTED_REGEX = Regex(
            """Wifi is (?:not connected|disabled|turning on|turning off)""",
            RegexOption.IGNORE_CASE,
        )
        private val CMD_WIFI_CONNECTED_REGEX = Regex("""Wifi is connected to\s+"([^"]+)"""")
        private val CMD_WIFI_UNQUOTED_REGEX = Regex("""Wifi is connected to\s+([^\r\n,]+)""")
        private val DUMPSYS_SSID_QUOTED_REGEX = Regex("""\bSSID:\s*"([^"]+)"""")
        private val DUMPSYS_SSID_UNQUOTED_REGEX = Regex("""\bSSID:\s*([^\r\n,]+)""")
        private val WPA_SSID_REGEX = Regex("""(?m)^ssid=(.+)$""")

        internal fun isWifiExplicitlyDisabledOrTurningOff(output: String?): Boolean {
            if (output.isNullOrBlank()) return false
            return WIFI_DISABLED_REGEX.containsMatchIn(output)
        }

        internal fun isWifiExplicitlyDisconnected(output: String?): Boolean {
            if (output.isNullOrBlank()) return false
            return WIFI_DISCONNECTED_REGEX.containsMatchIn(output)
        }

        internal fun parseWifiSsidFromOutput(output: String?): String? {
            if (output.isNullOrBlank()) return null
            if (isWifiExplicitlyDisconnected(output) && !output.contains("Wifi is connected to", ignoreCase = true)) {
                return null
            }
            CMD_WIFI_CONNECTED_REGEX.find(output)?.groupValues?.getOrNull(1)?.let {
                cleanWifiSsid(it)?.let { ssid -> return ssid }
            }
            CMD_WIFI_UNQUOTED_REGEX.find(output)?.groupValues?.getOrNull(1)?.let {
                cleanWifiSsid(it)?.let { ssid -> return ssid }
            }
            WPA_SSID_REGEX.find(output)?.groupValues?.getOrNull(1)?.let {
                cleanWifiSsid(it)?.let { ssid -> return ssid }
            }
            DUMPSYS_SSID_QUOTED_REGEX.find(output)?.groupValues?.getOrNull(1)?.let {
                cleanWifiSsid(it)?.let { ssid -> return ssid }
            }
            DUMPSYS_SSID_UNQUOTED_REGEX.find(output)?.groupValues?.getOrNull(1)?.let {
                cleanWifiSsid(it)?.let { ssid -> return ssid }
            }
            return null
        }

        internal fun parsePublicIpResponse(raw: String?, isIpv6: Boolean): String? {
            val clean = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= 64 } ?: return null
            return if (isIpv6) {
                if (!clean.contains('%') && IpValidator.isValidIpv6(clean)) clean else null
            } else {
                if (IpValidator.isValidIpv4(clean)) clean else null
            }
        }

        private val EXCLUDED_PREFIXES = listOf(
            "dummy",
            "rmnet",
            "r_rmnet",
            "rev_rmnet",
            "ccmni",
            "pdp",
            "clat",
            "v4-",
            "vgate",
            "epdg",
            "ims",
            "qmap",
            "p2p",
            "wlan_p2p",
            "wigig",
            "veth",
            "tun",
            "tap",
            "ppp",
            "ip_vti",
            "ip6_vti",
            "ip6tnl",
            "sit",
            "gre",
            "erspan",
            "teql",
            "ifb",
            "bond",
            "nflog",
            "nfqueue",
            "ipsec",
            "xfrm",
            "awdl",
            "wimax",
            "seth",
        )

        private val IPV6_LINE_REGEX = Regex("""^\s*inet6\s+([0-9a-fA-F:]+)(?:/(\d{1,3}))?\s+(.*)$""")
        private val TEMP_FLAG_REGEX = Regex("""\btemporary\b""", RegexOption.IGNORE_CASE)
        private val DEPRECATED_FLAG_REGEX = Regex("""\bdeprecated\b""", RegexOption.IGNORE_CASE)
        private val TENTATIVE_FLAG_REGEX = Regex("""\btentative\b""", RegexOption.IGNORE_CASE)

        internal val IPV6_INFO_COMPARATOR: Comparator<Ipv6AddressInfo> =
            compareBy<Ipv6AddressInfo> {
                when (it.scope) {
                    Ipv6AddressScope.GLOBAL -> 0
                    Ipv6AddressScope.GLOBAL_TEMP -> 1
                    Ipv6AddressScope.ULA -> 2
                    Ipv6AddressScope.LINK_LOCAL -> 3
                    Ipv6AddressScope.OTHER -> 4
                    Ipv6AddressScope.LOOPBACK -> 5
                }
            }
                .thenBy { it.isDeprecated }
                .thenBy { it.address.lowercase() }

        internal fun classifyIpv6Address(
            rawAddress: String,
            prefixLength: Int = 64,
            isTemporary: Boolean = false,
            isDeprecated: Boolean = false,
            isTentative: Boolean = false,
        ): Ipv6AddressInfo {
            val clean = IpValidator.stripZoneId(rawAddress)
            val safePrefix = prefixLength.takeIf { it in 0..128 } ?: 64
            val scope = when {
                IpValidator.isLoopbackIpv6(clean) -> Ipv6AddressScope.LOOPBACK
                IpValidator.isLinkLocalIpv6(clean) -> Ipv6AddressScope.LINK_LOCAL
                IpValidator.isUlaIpv6(clean) -> Ipv6AddressScope.ULA
                IpValidator.isValidIpv6(clean) && isTemporary -> Ipv6AddressScope.GLOBAL_TEMP
                IpValidator.isValidIpv6(clean) -> Ipv6AddressScope.GLOBAL
                else -> Ipv6AddressScope.OTHER
            }
            return Ipv6AddressInfo(
                address = clean,
                prefixLength = safePrefix,
                scope = scope,
                isTemporary = isTemporary,
                isDeprecated = isDeprecated,
                isTentative = isTentative,
            )
        }

        internal fun parseIp6AddrShow(output: String): List<Ipv6AddressInfo> {
            val map = LinkedHashMap<String, Ipv6AddressInfo>()
            for (line in output.lineSequence()) {
                val match = IPV6_LINE_REGEX.find(line) ?: continue
                val addr = match.groupValues[1].trim()
                if (!IpValidator.isValidIpv6(addr)) continue
                val prefix = match.groupValues[2].toIntOrNull()?.takeIf { it in 0..128 } ?: 64
                val flags = match.groupValues[3]
                // Match whole word `temporary` so `mngtmpaddr` (stable SLAAC template) is NOT marked temporary
                val isTemp = TEMP_FLAG_REGEX.containsMatchIn(flags)
                val isDeprecated = DEPRECATED_FLAG_REGEX.containsMatchIn(flags)
                val isTentative = TENTATIVE_FLAG_REGEX.containsMatchIn(flags)
                val info = classifyIpv6Address(
                    rawAddress = addr,
                    prefixLength = prefix,
                    isTemporary = isTemp,
                    isDeprecated = isDeprecated,
                    isTentative = isTentative,
                )
                val key = info.address.lowercase()
                val existing = map[key]
                map[key] = if (existing == null) {
                    info
                } else {
                    val mergedTemp = existing.isTemporary || info.isTemporary
                    val mergedDep = existing.isDeprecated || info.isDeprecated
                    val mergedTent = existing.isTentative || info.isTentative
                    classifyIpv6Address(
                        rawAddress = existing.address,
                        prefixLength = existing.prefixLength,
                        isTemporary = mergedTemp,
                        isDeprecated = mergedDep,
                        isTentative = mergedTent,
                    )
                }
            }
            return map.values.sortedWith(IPV6_INFO_COMPARATOR)
        }

        internal fun isRelevantLanInterface(name: String): Boolean {
            val clean = name.trim()
            if (clean.isEmpty() || !IpValidator.isValidInterfaceName(clean)) return false
            val lower = clean.lowercase()
            if (lower == "lo") return false
            return EXCLUDED_PREFIXES.none { lower.startsWith(it) }
        }
    }

    suspend fun testConnectivity(
        target: String,
        hasRoot: Boolean,
        interfaceName: String? = null,
    ): PingResult =
        withContext(Dispatchers.IO) {
            val clean = IpValidator.unwrapIpv6Brackets(target)
            val isV6 = IpValidator.isValidIpv6(clean)
            val isV4 = IpValidator.isValidIpv4(clean)
            if (!isV4 && !isV6) {
                return@withContext PingResult(clean, false, context.getString(R.string.ping_invalid_ip))
            }

            val isLinkLocalV6 = isV6 && IpValidator.isLinkLocalIpv6(clean)
            val explicitZone = if (isV6) clean.substringAfter("%", "").takeIf { it.isNotEmpty() } else null
            val scopeIface = explicitZone
                ?: interfaceName?.trim()?.takeIf {
                    IpValidator.isValidInterfaceName(it) && !GatewayCommandBuilder.isAutoInterface(it)
                }
            val displayTarget = if (isLinkLocalV6 && explicitZone == null && scopeIface != null) {
                "$clean%$scopeIface"
            } else {
                clean
            }

            if (hasRoot) {
                val cmdResult = GatewayCommandBuilder.buildPingScript(clean, isV6, scopeIface)
                if (cmdResult.isSuccess) {
                    val shell = rootShell.execute(cmdResult.getOrThrow(), timeoutSeconds = 8)
                    val rttMatch = Regex("""time=([0-9.]+)\s*ms""").find(shell.stdout)
                    val latency = rttMatch?.groupValues?.get(1)?.toDoubleOrNull()?.toLong()
                    val summary = if (shell.isSuccess) {
                        val lossLine = shell.stdout.lineSequence().firstOrNull { it.contains("packet loss") }
                            ?: context.getString(R.string.ping_reachable)
                        lossLine
                    } else {
                        shell.stderr.ifBlank { shell.stdout.ifBlank { context.getString(R.string.ping_unreachable) } }
                    }
                    return@withContext PingResult(displayTarget, shell.isSuccess, summary, latency)
                } else {
                    return@withContext PingResult(
                        displayTarget,
                        false,
                        cmdResult.exceptionOrNull()?.message ?: context.getString(R.string.ping_invalid_target),
                    )
                }
            }

            // Unprivileged fallback via InetAddress.isReachable (attach scope_id for link-local IPv6)
            val start = System.currentTimeMillis()
            try {
                val addr = if (isLinkLocalV6 && scopeIface != null) {
                    val bareAddr = clean.substringBefore("%")
                    val nif = NetworkInterface.getByName(scopeIface)
                    val raw = InetAddress.getByName(bareAddr)
                    if (nif != null && raw is Inet6Address) {
                        Inet6Address.getByAddress(bareAddr, raw.address, nif)
                    } else {
                        InetAddress.getByName(displayTarget)
                    }
                } else {
                    InetAddress.getByName(displayTarget)
                }
                val reachable = addr.isReachable(3000)
                val elapsed = System.currentTimeMillis() - start
                PingResult(
                    target = displayTarget,
                    success = reachable,
                    summary = if (reachable) {
                        context.getString(R.string.ping_java_reachable)
                    } else {
                        context.getString(R.string.ping_java_unreachable)
                    },
                    latencyMs = if (reachable) elapsed else null,
                )
            } catch (e: Exception) {
                PingResult(displayTarget, false, e.message ?: context.getString(R.string.ping_check_failed))
            }
        }

    suspend fun runNslookup(
        domain: String,
        dnsServer: String,
        hasRoot: Boolean,
        effectiveDnsSummary: String = "",
        preferredDnsServer: String? = null,
    ): DiagnosticResult = withContext(Dispatchers.IO) {
        val cleanDomain = domain.trim()
        val cleanServer = dnsServer.trim()
        if (!IpValidator.isValidHostnameOrIp(cleanDomain)) {
            return@withContext DiagnosticResult(
                target = cleanDomain,
                methodLabel = context.getString(R.string.diag_validation_failed),
                success = false,
                output = context.getString(R.string.diag_invalid_domain_or_ip, cleanDomain),
            )
        }
        if (cleanServer.isNotEmpty() &&
            !IpValidator.isValidIpv4(cleanServer) &&
            !IpValidator.isValidIpv6(cleanServer)
        ) {
            return@withContext DiagnosticResult(
                target = cleanDomain,
                methodLabel = context.getString(R.string.diag_validation_failed),
                success = false,
                output = context.getString(R.string.diag_invalid_dns_server, cleanServer),
            )
        }

        val isHostname = IpValidator.isValidHostname(cleanDomain)

        // If a custom DNS server is specified and domain is a hostname, query via pure-Kotlin UDP DNS
        // for structured A/AAAA + TTL + RTT output without relying on BusyBox nslookup availability.
        if (cleanServer.isNotEmpty() && isHostname) {
            val start = System.currentTimeMillis()
            val queryRes = DnsQueryClient.query(
                domain = cleanDomain,
                serverIp = cleanServer,
                timeoutMs = 3500,
                messages = DnsQueryMessages.fromContext(context),
            )
            val elapsed = System.currentTimeMillis() - start
            return@withContext queryRes.fold(
                onSuccess = { text ->
                    DiagnosticResult(
                        target = cleanDomain,
                        methodLabel = "UDP DNS · $cleanServer",
                        success = true,
                        output = text,
                        durationMs = elapsed,
                    )
                },
                onFailure = { err ->
                    DiagnosticResult(
                        target = cleanDomain,
                        methodLabel = "UDP DNS · $cleanServer",
                        success = false,
                        output = err.message ?: context.getString(R.string.diag_dns_query_failed),
                        durationMs = elapsed,
                    )
                },
            )
        }

        // Only invoke shell/BusyBox nslookup for reverse PTR (IP) queries where we have an explicit server,
        // because Android lacks /etc/resolv.conf and BusyBox nslookup otherwise falls back to hardcoded 8.8.8.8.
        val shellServer = cleanServer.ifEmpty {
            preferredDnsServer?.trim()?.takeIf {
                IpValidator.isValidIpv4(it) || IpValidator.isValidIpv6(it)
            }.orEmpty()
        }
        if (hasRoot && !isHostname && shellServer.isNotEmpty()) {
            val scriptRes = GatewayCommandBuilder.buildNslookupScript(cleanDomain, shellServer)
            if (scriptRes.isSuccess) {
                val shell = rootShell.execute(scriptRes.getOrThrow(), timeoutSeconds = 12)
                if (!shell.stdout.contains("NSLOOKUP_MISSING") && (shell.stdout.isNotBlank() || shell.stderr.isNotBlank())) {
                    val lines = shell.stdout.lineSequence().toList()
                    val method = lines.firstOrNull { it.startsWith("[METHOD]") }
                        ?.removePrefix("[METHOD]")?.trim() ?: "nslookup"
                    val body = lines.filterNot { it.startsWith("[METHOD]") }.joinToString("\n").trim()
                    val combined = buildString {
                        if (body.isNotEmpty()) append(body)
                        if (shell.stderr.isNotBlank()) {
                            if (isNotEmpty()) append("\n")
                            append(shell.stderr.trim())
                        }
                    }
                    return@withContext DiagnosticResult(
                        target = cleanDomain,
                        methodLabel = "$method · Root",
                        success = shell.isSuccess,
                        output = combined.ifBlank { context.getString(R.string.log_empty_output_with_code, shell.exitCode) },
                        durationMs = shell.durationMs,
                    )
                }
            }
        }

        // Default resolver: Android netd/dnsresolver (follows kernel GWSW_DNS NAT redirection & ndc overrides)
        val start = System.currentTimeMillis()
        try {
            val addrs = InetAddress.getAllByName(cleanDomain)
            val elapsed = System.currentTimeMillis() - start
            val v4 = addrs.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }.distinct()
            val v6 = addrs.filterIsInstance<Inet6Address>().mapNotNull { it.hostAddress?.substringBefore("%") }.distinct()
            val noneLabel = context.getString(R.string.value_none)
            val out = buildString {
                appendLine(context.getString(R.string.diag_system_resolver_header))
                if (effectiveDnsSummary.isNotBlank()) {
                    appendLine("DNS:      $effectiveDnsSummary")
                }
                appendLine("Query:    $cleanDomain")
                appendLine("Elapsed:  ${elapsed} ms")
                appendLine()
                appendLine("[IPv4 / A]")
                if (v4.isEmpty()) appendLine("  ($noneLabel)") else v4.forEach { appendLine("  $it") }
                appendLine()
                appendLine("[IPv6 / AAAA]")
                if (v6.isEmpty()) appendLine("  ($noneLabel)") else v6.forEach { appendLine("  $it") }
            }.trimEnd()
            DiagnosticResult(
                target = cleanDomain,
                methodLabel = context.getString(R.string.diag_system_resolver_label),
                success = true,
                output = out,
                durationMs = elapsed,
            )
        } catch (e: Exception) {
            val elapsed = System.currentTimeMillis() - start
            DiagnosticResult(
                target = cleanDomain,
                methodLabel = context.getString(R.string.diag_system_resolver_label),
                success = false,
                output = context.getString(
                    R.string.diag_resolve_failed,
                    e.message ?: context.getString(R.string.diag_unknown_error),
                ),
                durationMs = elapsed,
            )
        }
    }

    suspend fun runTraceroute(
        target: String,
        maxHops: Int,
        ipMode: TracerouteIpMode,
        hasRoot: Boolean,
        interfaceName: String? = null,
    ): DiagnosticResult = withContext(Dispatchers.IO) {
        val cleanTarget = IpValidator.unwrapIpv6Brackets(target)
        val scriptRes = GatewayCommandBuilder.buildTracerouteScript(
            target = cleanTarget,
            maxHops = maxHops,
            ipMode = ipMode,
            interfaceName = interfaceName,
        )
        if (scriptRes.isFailure) {
            return@withContext DiagnosticResult(
                target = cleanTarget,
                methodLabel = context.getString(R.string.diag_validation_failed),
                success = false,
                output = scriptRes.exceptionOrNull()?.message ?: context.getString(R.string.diag_invalid_target),
            )
        }
        val script = scriptRes.getOrThrow()
        val shell = if (hasRoot) {
            rootShell.execute(script, timeoutSeconds = 40)
        } else {
            rootShell.executeUnprivileged(listOf("sh", "-c", script), timeoutSeconds = 40)
        }
        val lines = shell.stdout.lineSequence().toList()
        val method = lines.firstOrNull { it.startsWith("[METHOD]") }
            ?.removePrefix("[METHOD]")?.trim() ?: "traceroute"
        val body = lines.filterNot { it.startsWith("[METHOD]") }.joinToString("\n").trim()
        val combined = buildString {
            if (body.isNotEmpty()) append(body)
            if (shell.stderr.isNotBlank()) {
                if (isNotEmpty()) append("\n")
                append("[STDERR]\n").append(shell.stderr.trim())
            }
        }
        val scopeLabel = if (hasRoot) {
            context.getString(R.string.diag_scope_root)
        } else {
            context.getString(R.string.diag_scope_unprivileged)
        }
        DiagnosticResult(
            target = cleanTarget,
            methodLabel = "$method · $scopeLabel",
            success = shell.isSuccess,
            output = combined.ifBlank { context.getString(R.string.log_empty_output_with_code, shell.exitCode) },
            durationMs = shell.durationMs,
        )
    }
}
