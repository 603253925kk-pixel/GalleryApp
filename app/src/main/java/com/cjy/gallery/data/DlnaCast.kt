package com.cjy.gallery.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Collections
import java.util.concurrent.TimeUnit

/**
 * DLNA/UPnP casting: SSDP discovery + AVTransport SOAP control, plus a
 * tiny HTTP file server so a TV on the same WiFi can stream a local file
 * (with Range support for seeking).
 *
 * Discovery needs no extra manifest permission beyond INTERNET (already
 * declared): M-SEARCH responses come back as unicast to our ephemeral
 * UDP port. A few ROMs additionally want a WifiManager.MulticastLock for
 * multicast receive; [discover] takes no Context, so if discovery comes
 * up empty on some device, the integrator can hold a MulticastLock
 * around the call.
 */
object DlnaCast {

    data class Renderer(val name: String, val controlUrl: String, val udn: String)

    private const val AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    // ------------------------------------------------------------------
    // Discovery
    // ------------------------------------------------------------------

    /**
     * Finds AVTransport renderers on the LAN. Sends SSDP M-SEARCH for the
     * AVTransport service type first, falls back to ssdp:all when nothing
     * answers, then fetches each device description to resolve its
     * AVTransport control URL.
     */
    suspend fun discover(timeoutMs: Long = 3000): List<Renderer> =
        withContext(Dispatchers.IO) {
            var locations = ssdpSearch(AV_TRANSPORT, timeoutMs)
            if (locations.isEmpty()) {
                locations = ssdpSearch("ssdp:all", timeoutMs)
            }
            val renderers = mutableListOf<Renderer>()
            val seen = mutableSetOf<String>()
            for (location in locations) {
                val renderer = runCatching { fetchRenderer(location) }.getOrNull()
                    ?: continue
                val key = renderer.udn.ifEmpty { renderer.controlUrl }
                if (seen.add(key)) renderers.add(renderer)
            }
            renderers
        }

    private fun ssdpSearch(st: String, timeoutMs: Long): List<String> {
        val locations = linkedSetOf<String>()
        val socket = try {
            DatagramSocket()
        } catch (e: Exception) {
            return emptyList()
        }
        try {
            socket.soTimeout = 500
            val message = (
                "M-SEARCH * HTTP/1.1\r\n" +
                    "HOST: 239.255.255.250:1900\r\n" +
                    "MAN: \"ssdp:discover\"\r\n" +
                    "MX: 2\r\n" +
                    "ST: $st\r\n\r\n"
                ).toByteArray(Charsets.UTF_8)
            val address = InetAddress.getByName("239.255.255.250")
            val packet = DatagramPacket(message, message.size, address, 1900)
            val deadline = System.currentTimeMillis() + timeoutMs
            var sends = 0
            val buf = ByteArray(4096)
            while (System.currentTimeMillis() < deadline) {
                // A few sends spread over the window; UDP to a multicast
                // group is lossy and some TVs only answer the second try.
                if (sends < 3) {
                    runCatching { socket.send(packet) }
                    sends++
                }
                val response = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(response)
                    val text = String(response.data, 0, response.length, Charsets.UTF_8)
                    headerValue(text, "LOCATION")?.let { locations.add(it.trim()) }
                } catch (e: SocketTimeoutException) {
                    // keep waiting until the deadline
                }
            }
        } catch (e: Exception) {
            // Return whatever was collected before the failure.
        } finally {
            runCatching { socket.close() }
        }
        return locations.toList()
    }

    private fun headerValue(headers: String, name: String): String? {
        for (line in headers.split("\r\n")) {
            val idx = line.indexOf(':')
            if (idx > 0 && line.substring(0, idx).trim().equals(name, ignoreCase = true)) {
                return line.substring(idx + 1)
            }
        }
        return null
    }

    /** GETs a device description XML and extracts the AVTransport endpoint. */
    private fun fetchRenderer(location: String): Renderer? {
        val request = Request.Builder()
            .url(location)
            .header("User-Agent", "LaHuaGallery/1.0 UPnP/1.0")
            .build()
        val xml = http.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string() ?: return null
        }
        val name = xmlUnescape(tagText(xml, "friendlyName") ?: "")
        val udn = tagText(xml, "UDN") ?: ""
        val urlBase = tagText(xml, "URLBase")?.takeIf { it.isNotEmpty() } ?: location

        var controlUrl: String? = null
        val serviceRegex = Regex("<service>(.*?)</service>", RegexOption.DOT_MATCHES_ALL)
        for (match in serviceRegex.findAll(xml)) {
            val block = match.groupValues[1]
            val type = tagText(block, "serviceType") ?: continue
            if (type.contains("AVTransport")) {
                controlUrl = tagText(block, "controlURL")
                break
            }
        }
        val raw = controlUrl?.takeIf { it.isNotEmpty() } ?: return null
        val resolved = runCatching { URL(URL(urlBase), raw).toString() }.getOrNull()
            ?: return null
        return Renderer(name.ifEmpty { "未知设备" }, resolved, udn)
    }

    private fun tagText(xml: String, tag: String): String? =
        Regex("<$tag>(.*?)</$tag>", RegexOption.DOT_MATCHES_ALL)
            .find(xml)?.groupValues?.get(1)?.trim()

    // ------------------------------------------------------------------
    // AVTransport control (SOAP)
    // ------------------------------------------------------------------

    /** SetAVTransportURI + Play. [mime] feeds the DIDL protocolInfo. */
    suspend fun play(
        renderer: Renderer,
        url: String,
        title: String,
        mime: String
    ): Result<Unit> {
        val didl = buildDidl(url, title, mime)
        val args = "<InstanceID>0</InstanceID>" +
            "<CurrentURI>${xmlEscape(url)}</CurrentURI>" +
            "<CurrentURIMetaData>${xmlEscape(didl)}</CurrentURIMetaData>"
        soap(renderer, "SetAVTransportURI", args).getOrElse {
            return Result.failure(it)
        }
        return soap(renderer, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
            .map { }
    }

    suspend fun pause(renderer: Renderer): Result<Unit> =
        soap(renderer, "Pause", "<InstanceID>0</InstanceID>").map { }

    suspend fun resume(renderer: Renderer): Result<Unit> =
        soap(renderer, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>").map { }

    suspend fun stop(renderer: Renderer): Result<Unit> =
        soap(renderer, "Stop", "<InstanceID>0</InstanceID>").map { }

    suspend fun seekMs(renderer: Renderer, ms: Long): Result<Unit> {
        val totalSec = (ms / 1000).coerceAtLeast(0)
        val target = "%d:%02d:%02d".format(
            totalSec / 3600, (totalSec % 3600) / 60, totalSec % 60
        )
        val args = "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>$target</Target>"
        return soap(renderer, "Seek", args).map { }
    }

    /** Current playback position in ms, or -1 when unknown/unsupported. */
    suspend fun positionMs(renderer: Renderer): Long {
        val body = soap(renderer, "GetPositionInfo", "<InstanceID>0</InstanceID>")
            .getOrNull() ?: return -1
        return parseRelTime(tagText(body, "RelTime"))
    }

    private fun parseRelTime(value: String?): Long {
        if (value.isNullOrEmpty() || value == "NOT_IMPLEMENTED") return -1
        val parts = value.trim().split(':')
        if (parts.size != 3) return -1
        val h = parts[0].toLongOrNull() ?: return -1
        val m = parts[1].toLongOrNull() ?: return -1
        val s = parts[2].toDoubleOrNull() ?: return -1
        return (h * 3600 + m * 60) * 1000 + (s * 1000).toLong()
    }

    private suspend fun soap(
        renderer: Renderer,
        action: String,
        args: String
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val envelope = "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
                "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
                "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">" +
                "<s:Body><u:$action xmlns:u=\"$AV_TRANSPORT\">$args</u:$action></s:Body>" +
                "</s:Envelope>"
            val request = Request.Builder()
                .url(renderer.controlUrl)
                .header("Content-Type", "text/xml; charset=\"utf-8\"")
                .header("SOAPACTION", "\"$AV_TRANSPORT#$action\"")
                .post(envelope.toRequestBody("text/xml; charset=utf-8".toMediaType()))
                .build()
            http.newCall(request).execute().use { resp ->
                val body = resp.body?.string() ?: ""
                val fault = tagText(body, "errorDescription")
                if (!resp.isSuccessful || fault != null) {
                    Result.failure(Exception("投屏设备返回错误：${fault ?: resp.code}"))
                } else {
                    Result.success(body)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun buildDidl(url: String, title: String, mime: String): String {
        val upnpClass = when {
            mime.startsWith("video/") -> "object.item.videoItem"
            mime.startsWith("audio/") -> "object.item.audioItem"
            mime.startsWith("image/") -> "object.item.imageItem.photo"
            else -> "object.item.videoItem"
        }
        return "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" " +
            "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">" +
            "<item id=\"0\" parentID=\"-1\" restricted=\"1\">" +
            "<dc:title>${xmlEscape(title)}</dc:title>" +
            "<upnp:class>$upnpClass</upnp:class>" +
            "<res protocolInfo=\"http-get:*:$mime:*\">${xmlEscape(url)}</res>" +
            "</item></DIDL-Lite>"
    }

    private fun xmlEscape(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun xmlUnescape(s: String): String = s
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")

    // ------------------------------------------------------------------
    // Local HTTP file server (Range-capable, for renderer streaming)
    // ------------------------------------------------------------------

    /**
     * Serves one file over HTTP on an ephemeral port. The accept loop is
     * single-threaded on a background thread; each accepted connection is
     * handled on its own short-lived daemon thread because renderers open
     * several connections (probe + stream + seek). Supports GET, HEAD and
     * single-range requests (206). Any request path serves the file —
     * renderers vary in what they ask for and there is only one file.
     */
    class LocalFileServer(private val file: File, private val mime: String) {

        @Volatile
        private var serverSocket: ServerSocket? = null

        @Volatile
        private var running = false

        private var acceptThread: Thread? = null

        private val clients: MutableSet<Socket> =
            Collections.synchronizedSet(mutableSetOf())

        /** Starts serving; returns the stream URL, e.g. http://192.168.1.5:54321/video. */
        fun start(): String {
            val ip = lanIpv4()
                ?: throw IllegalStateException("没有找到局域网地址，请连接 WiFi 后重试")
            val socket = ServerSocket(0)
            serverSocket = socket
            running = true
            acceptThread = Thread {
                while (running) {
                    val client = try {
                        socket.accept()
                    } catch (e: Exception) {
                        break
                    }
                    clients.add(client)
                    Thread { handle(client) }.apply {
                        isDaemon = true
                        start()
                    }
                }
            }.apply {
                isDaemon = true
                name = "DlnaFileServer"
                start()
            }
            return "http://$ip:${socket.localPort}/video"
        }

        fun stop() {
            running = false
            runCatching { serverSocket?.close() }
            serverSocket = null
            synchronized(clients) {
                clients.forEach { runCatching { it.close() } }
                clients.clear()
            }
            acceptThread?.interrupt()
            acceptThread = null
        }

        private fun handle(client: Socket) {
            try {
                client.soTimeout = 15_000
                val reader = BufferedReader(
                    InputStreamReader(client.getInputStream(), Charsets.ISO_8859_1)
                )
                val requestLine = reader.readLine() ?: return
                var rangeHeader: String? = null
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Range:", ignoreCase = true)) {
                        rangeHeader = line.substringAfter(':').trim()
                    }
                }
                val method = requestLine.split(' ').getOrNull(0) ?: "GET"
                val total = file.length()
                var start = 0L
                var end = total - 1
                var partial = false
                if (rangeHeader != null) {
                    parseRange(rangeHeader, total)?.let { (s, e) ->
                        start = s
                        end = e
                        partial = true
                    }
                }
                val length = (end - start + 1).coerceAtLeast(0)
                val out = client.getOutputStream()
                val head = StringBuilder()
                head.append(
                    if (partial) "HTTP/1.1 206 Partial Content\r\n"
                    else "HTTP/1.1 200 OK\r\n"
                )
                head.append("Content-Type: $mime\r\n")
                head.append("Accept-Ranges: bytes\r\n")
                head.append("Content-Length: $length\r\n")
                if (partial) head.append("Content-Range: bytes $start-$end/$total\r\n")
                head.append("Connection: close\r\n\r\n")
                out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
                if (method != "HEAD" && length > 0) {
                    RandomAccessFile(file, "r").use { raf ->
                        raf.seek(start)
                        val buf = ByteArray(64 * 1024)
                        var remaining = length
                        while (remaining > 0) {
                            val read = raf.read(
                                buf, 0, minOf(buf.size.toLong(), remaining).toInt()
                            )
                            if (read < 0) break
                            out.write(buf, 0, read)
                            remaining -= read
                        }
                    }
                }
                out.flush()
            } catch (e: Exception) {
                // Renderer hung up mid-stream; nothing to do.
            } finally {
                clients.remove(client)
                runCatching { client.close() }
            }
        }

        /** "bytes=a-b" / "bytes=a-" / "bytes=-n" → inclusive (start, end). */
        private fun parseRange(header: String, total: Long): Pair<Long, Long>? {
            if (total <= 0) return null
            val spec = header.removePrefix("bytes=").substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash < 0) return null
            val startPart = spec.substring(0, dash).trim()
            val endPart = spec.substring(dash + 1).trim()
            return if (startPart.isEmpty()) {
                // Suffix range: last N bytes.
                val n = endPart.toLongOrNull() ?: return null
                if (n <= 0) return null
                (total - n).coerceAtLeast(0) to (total - 1)
            } else {
                val start = startPart.toLongOrNull() ?: return null
                if (start < 0 || start >= total) return null
                val end = if (endPart.isEmpty()) total - 1
                else (endPart.toLongOrNull() ?: return null).coerceAtMost(total - 1)
                if (end < start) return null
                start to end
            }
        }
    }

    /** Site-local IPv4 of the WiFi interface if present, else any LAN IPv4. */
    fun lanIpv4(): String? {
        val candidates = mutableListOf<Pair<String, String>>()
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }
            .getOrNull() ?: return null
        for (ni in interfaces) {
            if (!ni.isUp || ni.isLoopback) continue
            for (addr in ni.inetAddresses) {
                if (addr is Inet4Address && addr.isSiteLocalAddress) {
                    addr.hostAddress?.let { candidates.add(ni.name to it) }
                }
            }
        }
        return candidates.firstOrNull { it.first.startsWith("wlan") }?.second
            ?: candidates.firstOrNull()?.second
    }
}
