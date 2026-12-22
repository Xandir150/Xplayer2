package com.teleteh.xplayer2.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface

/**
 * One local IPv4 network this device is on. Searches go out on each of them: the default route may be
 * mobile data or a VPN, and a multicast sent there never reaches the NAS on the Wi-Fi.
 */
class Lan(
    val address: Inet4Address,
    prefix: Int,
    val broadcast: InetAddress?,
    private val nif: NetworkInterface?,
    network: Long = 0
) {
    val prefix = prefix.coerceIn(0, 32)

    /** Differs for another network, even one that gives us the same address. */
    val key = "$network/${address.hostAddress}/$prefix"

    fun udpSocket(): DatagramSocket = MulticastSocket(InetSocketAddress(address, 0)).also { s ->
        try {
            nif?.let { s.networkInterface = it }
            s.broadcast = true
        } catch (e: Exception) {
            s.close()
            throw e
        }
    }

    /**
     * Whether connections to this network really go there. Under a VPN they can go into the tunnel, and
     * without Internet on the Wi-Fi to mobile data. Nothing is sent to find out.
     */
    fun isRouted(): Boolean {
        val neighbour = neighbours().firstOrNull() ?: return false
        return try {
            DatagramSocket().use { it.connect(neighbour, 9); it.localAddress == address }
        } catch (_: Exception) {
            false
        }
    }

    /** The other addresses of this network, at most the 254 around our own one. */
    fun neighbours(): List<InetAddress> {
        val own = toInt(address.address)
        val bits = 32 - prefix.coerceAtLeast(24)
        if (bits < 2) return emptyList()
        val base = own and (-1 shl bits)
        return (1 until (1 shl bits) - 1).map { base or it }.filter { it != own }
            .map { InetAddress.getByAddress(toBytes(it)) }
    }

    companion object {
        /** Mobile data and tunnels: no NAS there, and nobody wants to be probed. */
        private val NOT_LOCAL = Regex("^(rmnet|ccmni|pdp|ppp|tun|tap|wg|ipsec|clat|v4-|dummy|lo).*")

        private fun toInt(b: ByteArray) = b.fold(0) { acc, x -> (acc shl 8) or (x.toInt() and 0xFF) }
        private fun toBytes(i: Int) = ByteArray(4) { n -> (i ushr (24 - 8 * n)).toByte() }

        fun all(context: Context): List<Lan> {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val foreign = HashSet<String>()
            val handles = HashMap<String, Long>()
            try {
                @Suppress("DEPRECATION")
                for (n in cm?.allNetworks.orEmpty()) {
                    val name = cm?.getLinkProperties(n)?.interfaceName ?: continue
                    val caps = cm.getNetworkCapabilities(n) ?: continue
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                    ) foreign.add(name) else handles[name] = n.networkHandle
                }
            } catch (_: Exception) {
                // The names of the interfaces say enough.
            }
            return local { it !in foreign }.map { (nif, ia) ->
                Lan(ia.address as Inet4Address, ia.networkPrefixLength.toInt(), ia.broadcast, nif, handles[nif.name] ?: 0)
            }
        }

        internal fun local(accept: (String) -> Boolean = { true }) = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter {
                    accept(it.name) && !NOT_LOCAL.matches(it.name) &&
                        it.isUp && !it.isLoopback && !it.isPointToPoint && it.supportsMulticast()
                }
                .flatMap { nif -> nif.interfaceAddresses.filterNotNull().map { nif to it } }
                .filter { (_, ia) ->
                    ia.address is Inet4Address && (ia.address.isSiteLocalAddress || ia.address.isLinkLocalAddress)
                }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
