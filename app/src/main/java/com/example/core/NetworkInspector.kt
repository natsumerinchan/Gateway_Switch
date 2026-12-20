package com.example.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Collections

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
                // Prioritize wifi / ethernet networks
                if (caps == null ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                    name == activeIfaceName
                ) {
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
                val v6Addrs = lp.linkAddresses
                    .filter { it.address is Inet6Address }
                    .mapNotNull { it.address.hostAddress?.substringBefore("%") }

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
                    ipv6Gateway = v6Gw,
                    ipv6DnsServers = v6Dns,
                )
            }

            // 2. Discover additional physical LAN interfaces (wlan*, eth*, rndis*, usb*)
            try {
                val enumIfaces = NetworkInterface.getNetworkInterfaces()
                if (enumIfaces != null) {
                    for (nif in Collections.list(enumIfaces)) {
                        val name = nif.name ?: continue
                        if (!isRelevantLanInterface(name)) continue
                        if (results.containsKey(name)) continue

                        val addrs = nif.interfaceAddresses.orEmpty()
                        val v4 = addrs.firstOrNull { it.address is Inet4Address }
                        val v6s = addrs
                            .filter { it.address is Inet6Address }
                            .mapNotNull { it.address.hostAddress?.substringBefore("%") }

                        val mac = try {
                            nif.hardwareAddress?.joinToString(":") { "%02X".format(it) }.orEmpty()
                        } catch (_: Exception) {
                            ""
                        }

                        results[name] = InterfaceSnapshot(
                            interfaceName = name,
                            isUp = nif.isUp,
                            isDefaultActive = name == activeIfaceName,
                            ipv4Address = v4?.address?.hostAddress.orEmpty(),
                            ipv4Prefix = v4?.networkPrefixLength?.toInt() ?: 24,
                            ipv6Addresses = v6s,
                            macAddress = mac,
                        )
                    }
                }
            } catch (_: Exception) {
                // Ignore interface enumeration failures on restricted builds
            }

            // 3. Optionally enrich default gateways & live resolver DNS via root
            if (useRootEnrichment) {
                val resolverDump = rootShell.execute("dumpsys dnsresolver 2>/dev/null", timeoutSeconds = 5)
                for ((name, snap) in results.toMap()) {
                    if (!IpValidator.isValidInterfaceName(name)) continue
                    val enriched = enrichFromRoot(snap, if (resolverDump.isSuccess) resolverDump.stdout else "")
                    results[name] = enriched
                }
            }

            val sorted = results.values.sortedWith(
                compareByDescending<InterfaceSnapshot> { it.isDefaultActive }
                    .thenByDescending { it.isUp }
                    .thenByDescending { it.interfaceName.startsWith("wlan") || it.interfaceName.startsWith("eth") }
                    .thenBy { it.interfaceName },
            )

            // Guarantee at least wlan0 placeholder entry if device exposes no active LAN interface yet
            if (sorted.isEmpty()) {
                listOf(InterfaceSnapshot(interfaceName = "wlan0", isUp = false))
            } else {
                sorted
            }
        }

    private suspend fun enrichFromRoot(
        snapshot: InterfaceSnapshot,
        dnsResolverDump: String,
    ): InterfaceSnapshot {
        val iface = snapshot.interfaceName
        var v4Gw = snapshot.ipv4Gateway
        var v6Gw = snapshot.ipv6Gateway
        var v4Dns = snapshot.ipv4DnsServers
        var v6Dns = snapshot.ipv6DnsServers

        val v4Res = rootShell.execute("ip -4 route show table all dev '$iface'", timeoutSeconds = 4)
        if (v4Res.isSuccess && v4Res.stdout.isNotBlank()) {
            val parsed = parseDefaultGateway(v4Res.stdout)
            if (parsed != null && IpValidator.isValidIpv4(parsed)) {
                v4Gw = parsed
            }
        }

        val v6Res = rootShell.execute("ip -6 route show table all dev '$iface'", timeoutSeconds = 4)
        if (v6Res.isSuccess && v6Res.stdout.isNotBlank()) {
            val parsed = parseDefaultGateway(v6Res.stdout)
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

        return snapshot.copy(
            ipv4Gateway = v4Gw,
            ipv6Gateway = v6Gw,
            ipv4DnsServers = v4Dns,
            ipv6DnsServers = v6Dns,
        )
    }

    private fun parseDefaultGateway(routeOutput: String): String? {
        val regex = Regex("""^default\s+via\s+(\S+)""")
        for (line in routeOutput.lineSequence()) {
            val match = regex.find(line.trim())
            if (match != null) return match.groupValues[1]
        }
        return null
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

    private fun isRelevantLanInterface(name: String): Boolean {
        return name.startsWith("wlan") ||
            name.startsWith("eth") ||
            name.startsWith("enp") ||
            name.startsWith("rndis") ||
            name.startsWith("usb") ||
            name.startsWith("ap")
    }

    suspend fun testConnectivity(target: String, hasRoot: Boolean): PingResult =
        withContext(Dispatchers.IO) {
            val clean = target.trim()
            val isV6 = IpValidator.isValidIpv6(clean)
            val isV4 = IpValidator.isValidIpv4(clean)
            if (!isV4 && !isV6) {
                return@withContext PingResult(clean, false, "无效的 IPv4/IPv6 地址")
            }

            if (hasRoot) {
                val cmdResult = GatewayCommandBuilder.buildPingScript(clean, isV6)
                if (cmdResult.isSuccess) {
                    val shell = rootShell.execute(cmdResult.getOrThrow(), timeoutSeconds = 8)
                    val rttMatch = Regex("""time=([0-9.]+)\s*ms""").find(shell.stdout)
                    val latency = rttMatch?.groupValues?.get(1)?.toDoubleOrNull()?.toLong()
                    val summary = if (shell.isSuccess) {
                        val lossLine = shell.stdout.lineSequence().firstOrNull { it.contains("packet loss") } ?: "可达"
                        lossLine
                    } else {
                        shell.stderr.ifBlank { shell.stdout.ifBlank { "目标不可达" } }
                    }
                    return@withContext PingResult(clean, shell.isSuccess, summary, latency)
                }
            }

            // Unprivileged fallback via InetAddress.isReachable
            val start = System.currentTimeMillis()
            try {
                val addr = InetAddress.getByName(clean)
                val reachable = addr.isReachable(3000)
                val elapsed = System.currentTimeMillis() - start
                PingResult(
                    target = clean,
                    success = reachable,
                    summary = if (reachable) "可达（Java Reachable 检测）" else "超时或不可达（可能禁用 ICMP/TCP Echo）",
                    latencyMs = if (reachable) elapsed else null,
                )
            } catch (e: Exception) {
                PingResult(clean, false, e.message ?: "检测失败")
            }
        }
}
