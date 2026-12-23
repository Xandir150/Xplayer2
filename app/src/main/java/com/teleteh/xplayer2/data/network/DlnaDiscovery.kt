package com.teleteh.xplayer2.data.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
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

class DlnaDiscovery {
    /**
     * Searches for [WINDOW_MS], reporting each device once through [onDevice] (main thread).
     * [onSearchEnded] runs on the search thread when the listening window closes, however it ends,
     * so the caller can drop the multicast lock the moment replies can no longer arrive.
     * [onAllRead] runs once more, when the devices found have been asked for their names as well.
     */
    fun discover(
        scope: CoroutineScope,
        lans: () -> List<Lan>,
        onSearchEnded: () -> Unit = {},
        onAllRead: () -> Unit = {},
        onDevice: (NetworkItem.DlnaDevice) -> Unit
    ) {
        // The descriptions are read past the end of the search: a slow NAS needs its time.
        val reading = SupervisorJob(scope.coroutineContext[Job])
        reading.invokeOnCompletion { onAllRead() }
        scope.launch(Dispatchers.IO) {
            try {
                // From each local network: the default route may lead to mobile data or a VPN.
                val sockets = lans().mapNotNull { lan ->
                    try { lan.udpSocket() } catch (_: Exception) { null }
                }.ifEmpty { listOf(DatagramSocket()) }
                val seen = java.util.Collections.synchronizedSet(HashSet<String>())
                val fetches = Semaphore(MAX_PARALLEL_FETCHES)
                coroutineScope {
                    for (socket in sockets) launch { socket.use { search(it, scope, reading, seen, fetches, onDevice) } }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // No network to search in.
            }
        }.invokeOnCompletion {
            // Here and not in a finally: a search cancelled before it started has ended too.
            onSearchEnded()
            reading.complete()
        }
    }

    private fun search(
        socket: DatagramSocket,
        scope: CoroutineScope,
        reading: Job,
        seen: MutableSet<String>,
        fetches: Semaphore,
        onDevice: (NetworkItem.DlnaDevice) -> Unit
    ) {
        try {
            socket.soTimeout = 2000
            val searchRequest = ("M-SEARCH * HTTP/1.1\r\n" +
                    "HOST: 239.255.255.250:1900\r\n" +
                    "MAN: \"ssdp:discover\"\r\n" +
                    "MX: 2\r\n" +
                    "ST: ssdp:all\r\n\r\n").toByteArray()
            val addr = InetAddress.getByName("239.255.255.250")
            val packet = DatagramPacket(searchRequest, searchRequest.size, addr, 1900)
            socket.send(packet)

            val buf = ByteArray(8192)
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
                    val location = NetLimits.httpUrl(headers["location"]) ?: continue
                    val usn = headers["usn"]
                    // By location, not by USN: one device answers `ssdp:all` once per service
                    // it offers, all with the same location, and each would cost a fetch and a
                    // place under the cap. The list keeps one row per location anyway.
                    if (seen.size < MAX_DEVICES && seen.add(location)) {
                        // Resolve device description in parallel so we don't block SSDP receive.
                        // Slow NAS can take 1-2s and would otherwise cost us subsequent packets.
                        scope.launch(Dispatchers.IO + reading) {
                            val info = fetches.withPermit { fetchDeviceInfo(location) }
                            if (info === NO_FILES) return@launch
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
        }
    }

    internal companion object {
        /** A television or a speaker: it plays what it is sent and has nothing to browse. */
        private val NO_FILES = Pair<String?, String?>(null, null)

        /** A whole description without the service that lists files. A broken one is given a chance. */
        fun mayHoldFiles(description: String): Boolean =
            !description.contains("</root>", ignoreCase = true) ||
                description.contains("ContentDirectory", ignoreCase = true)

        private const val WINDOW_MS = 5000L
        private const val RESEND_AFTER_MS = 1500L

        /** Any host on the LAN can answer, as often as it likes; no home network has this many. */
        private const val MAX_DEVICES = 64
        private const val MAX_PARALLEL_FETCHES = 4

        /** For one whole description, however slowly it trickles in. */
        private const val FETCH_DEADLINE_MS = 10_000L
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

    /** Name and icon of the device at [location], or nulls when it can't be read in time. */
    private suspend fun fetchDeviceInfo(location: String): Pair<String?, String?> = try {
        val conn = URL(location).openConnection() as HttpURLConnection
        NetLimits.withDeadline(conn, FETCH_DEADLINE_MS) { expired -> readDeviceInfo(conn, location, expired) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        Pair(null, null)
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
                if (!mayHoldFiles(xml)) return NO_FILES
                val name = run {
                    val start = xml.indexOf("<friendlyName>")
                    val end = xml.indexOf("</friendlyName>")
                    // "<friendlyName>" length is 14; use +14 to avoid cutting the first character
                    if (start >= 0 && end > start) {
                        // "Tom &amp; Jerry"
                        android.text.Html.fromHtml(
                            xml.substring(start + 14, end), android.text.Html.FROM_HTML_MODE_LEGACY
                        ).toString().trim()
                    } else null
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
                                NetLimits.httpUrl(URL(URL(location), rel).toString())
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
