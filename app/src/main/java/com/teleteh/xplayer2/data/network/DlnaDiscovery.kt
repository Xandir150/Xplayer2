package com.teleteh.xplayer2.data.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.nio.charset.Charset
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class DlnaDiscovery {
    /**
     * Searches for [WINDOW_MS], reporting each device once through [onDevice] (main thread).
     * [onSearchEnded] runs on the search thread when the listening window closes, however it ends,
     * so the caller can drop the multicast lock the moment replies can no longer arrive.
     */
    fun discover(
        scope: CoroutineScope,
        onSearchEnded: () -> Unit = {},
        onDevice: (NetworkItem.DlnaDevice) -> Unit
    ) {
        scope.launch(Dispatchers.IO) {
            val socket = try {
                DatagramSocket().apply { soTimeout = 2000 }
            } catch (_: Exception) {
                onSearchEnded()
                return@launch
            }
            try {
                val searchRequest = ("M-SEARCH * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "MAN: \"ssdp:discover\"\r\n" +
                        "MX: 2\r\n" +
                        "ST: ssdp:all\r\n\r\n").toByteArray()
                val addr = InetAddress.getByName("239.255.255.250")
                val packet = DatagramPacket(searchRequest, searchRequest.size, addr, 1900)
                socket.send(packet)

                val buf = ByteArray(8192)
                val seen = HashSet<String>()
                val fetches = Semaphore(MAX_PARALLEL_FETCHES)
                val start = System.currentTimeMillis()
                var resent = false
                while (System.currentTimeMillis() - start < WINDOW_MS) {
                    // UDP has no retry, and one lost datagram otherwise means a device that never
                    // shows up. A second search mid-window is cheap; `seen` filters the repeats.
                    if (!resent && System.currentTimeMillis() - start >= RESEND_AFTER_MS) {
                        resent = true
                        try { socket.send(packet) } catch (_: Exception) { }
                    }
                    try {
                        val resp = DatagramPacket(buf, buf.size)
                        socket.receive(resp)
                        val text = String(resp.data, 0, resp.length, Charset.forName("UTF-8"))
                        val headers = parseHeaders(text)
                        val location = headers["location"]?.takeIf { NetLimits.isHttpUrl(it) } ?: continue
                        val usn = headers["usn"]
                        // By location, not by USN: one device answers `ssdp:all` once per service
                        // it offers, all with the same location, and each would cost a fetch and a
                        // place under the cap. The list keeps one row per location anyway.
                        if (seen.size < MAX_DEVICES && seen.add(location)) {
                            // Resolve device description in parallel so we don't block SSDP receive.
                            // Slow NAS can take 1-2s and would otherwise cost us subsequent packets.
                            scope.launch(Dispatchers.IO) {
                                val info = fetches.withPermit { fetchDeviceInfo(location) }
                                withContext(Dispatchers.Main) {
                                    onDevice(
                                        NetworkItem.DlnaDevice(
                                            info.first ?: "",
                                            location,
                                            usn,
                                            info.second
                                        )
                                    )
                                }
                            }
                        }
                    } catch (_: Exception) {
                        // ignore timeouts and parse errors
                    }
                }
            } catch (_: Exception) {
                // ignore
            } finally {
                try { socket.close() } catch (_: Exception) { }
                onSearchEnded()
            }
        }
    }

    private companion object {
        const val WINDOW_MS = 5000L
        const val RESEND_AFTER_MS = 1500L

        /** Any host on the LAN can answer, as often as it likes; no home network has this many. */
        const val MAX_DEVICES = 64
        const val MAX_PARALLEL_FETCHES = 4

        /** For one whole description, however slowly it trickles in. */
        const val FETCH_DEADLINE_MS = 10_000L
        const val DISCONNECT_RETRY_MS = 500L
    }

    private fun parseHeaders(raw: String): Map<String, String> {
        val map = HashMap<String, String>()
        raw.lines().forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                val k = line.substring(0, idx).trim().lowercase(Locale.US)
                val v = line.substring(idx + 1).trim()
                map[k] = v
            }
        }
        return map
    }

    /**
     * Name and icon of the device at [location], or nulls when it can't be read in time.
     *
     * The read timeout restarts with every byte, so a peer that trickles its headers could hold a
     * fetch slot for ever, with no way to look at the clock from inside the blocked call. A watchdog
     * closes the connection instead, at the deadline or when the search is cancelled. It repeats until
     * the read is over, because a disconnect that comes before the socket exists does nothing.
     */
    private suspend fun fetchDeviceInfo(location: String): Pair<String?, String?> = coroutineScope {
        val conn = try {
            URL(location).openConnection() as HttpURLConnection
        } catch (_: Exception) {
            return@coroutineScope Pair(null, null)
        }
        val deadline = System.nanoTime() + FETCH_DEADLINE_MS * 1_000_000L
        val done = AtomicBoolean(false)
        // Undispatched, so that it is already inside `try` if the scope is cancelled right away.
        val watchdog = launch(Dispatchers.IO, CoroutineStart.UNDISPATCHED) {
            try {
                delay(FETCH_DEADLINE_MS)
            } finally {
                withContext(NonCancellable) {
                    while (!done.get()) {
                        try { conn.disconnect() } catch (_: Exception) { }
                        delay(DISCONNECT_RETRY_MS)
                    }
                }
            }
        }
        try {
            readDeviceInfo(conn, location, expired = { System.nanoTime() - deadline >= 0 })
        } finally {
            done.set(true)
            watchdog.cancel()
        }
    }

    private fun readDeviceInfo(
        conn: HttpURLConnection,
        location: String,
        expired: () -> Boolean
    ): Pair<String?, String?> {
        return try {
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            conn.getInputStream().use { input ->
                val xml = NetLimits.readTextLimited(input, expired = expired)
                val name = run {
                    val start = xml.indexOf("<friendlyName>")
                    val end = xml.indexOf("</friendlyName>")
                    // "<friendlyName>" length is 14; use +14 to avoid cutting the first character
                    if (start >= 0 && end > start) xml.substring(start + 14, end) else null
                }
                // Try to extract first icon url from <iconList><icon><url>...</url>
                val iconUrl = run {
                    val iconStart = xml.indexOf("<iconList>")
                    val iconEnd = xml.indexOf("</iconList>")
                    if (iconStart >= 0 && iconEnd > iconStart) {
                        val block = xml.substring(iconStart, iconEnd)
                        val uStart = block.indexOf("<url>")
                        val uEnd = block.indexOf("</url>")
                        if (uStart >= 0 && uEnd > uStart) {
                            val rel = block.substring(uStart + 5, uEnd).trim()
                            // Only a real http(s) URL is ever handed to the image loader.
                            try {
                                URL(URL(location), rel).toString().takeIf { NetLimits.isHttpUrl(it) }
                            } catch (_: Exception) {
                                null
                            }
                        } else null
                    } else null
                }
                Pair(name, iconUrl)
            }
        } catch (_: Exception) {
            Pair(null, null)
        }
    }
}
