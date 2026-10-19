package app.pentastic.remote

import app.pentastic.data.MyRepository
import app.pentastic.data.Note
import app.pentastic.data.Page
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket

actual fun generateQrMatrix(content: String, size: Int): List<String>? {
    return try {
        val hints = mapOf(EncodeHintType.MARGIN to 1)
        val bitMatrix = MultiFormatWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints)
        (0 until bitMatrix.height).map { y ->
            (0 until bitMatrix.width).map { x -> if (bitMatrix[x, y]) '1' else '0' }.joinToString("")
        }
    } catch (e: Exception) {
        null
    }
}

class DesktopRemoteEditService(
    private val repository: MyRepository,
) : RemoteEditService {
    private val _isRunning = MutableStateFlow(false)
    override val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()
    private val _url = MutableStateFlow("")
    override val url: StateFlow<String> = _url.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null

    override fun start(): String {
        if (_isRunning.value) return _url.value
        val ip = getLocalIpAddress()
        val port = 8099
        return try {
            val ss = ServerSocket(port)
            serverSocket = ss
            _url.value = "http://$ip:$port/"
            _isRunning.value = true
            Thread {
                while (_isRunning.value && !ss.isClosed) {
                    try {
                        val socket = ss.accept()
                        Thread { handleClient(socket) }.start()
                    } catch (e: Exception) {
                        if (_isRunning.value) e.printStackTrace()
                    }
                }
            }.apply { isDaemon = true; start() }
            _url.value
        } catch (e: Exception) {
            e.printStackTrace()
            "http://$ip:$port/"
        }
    }

    override fun stop() {
        _isRunning.value = false
        try { serverSocket?.close() } catch (e: Exception) { e.printStackTrace() }
        serverSocket = null
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.use { sock ->
                val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(" ")
                val method = parts.getOrElse(0) { "" }
                val rawPath = parts.getOrElse(1) { "/" }
                val pathParts = rawPath.split("?", limit = 2)
                val routePath = pathParts.getOrElse(0) { "/" }
                val query = pathParts.getOrElse(1) { "" }
                val params = parseQuery(query)

                var contentLength = 0
                var line = reader.readLine()
                while (!line.isNullOrEmpty()) {
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        val key = line.substring(0, idx).trim().lowercase()
                        val value = line.substring(idx + 1).trim()
                        if (key == "content-length") contentLength = value.toIntOrNull() ?: 0
                    }
                    line = reader.readLine()
                }

                val body = if (contentLength > 0) {
                    val buf = CharArray(contentLength)
                    var read = 0
                    while (read < contentLength) {
                        val r = reader.read(buf, read, contentLength - read)
                        if (r < 0) break
                        read += r
                    }
                    String(buf, 0, read)
                } else ""

                val output = sock.getOutputStream()
                val response = route(method, routePath, params, body)
                output.write(response.toByteArray(Charsets.UTF_8))
                output.flush()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun route(method: String, path: String, params: Map<String, String>, body: String): String {
        return when {
            method == "GET" && path == "/" -> http(200, "text/html; charset=UTF-8", indexHtml())
            method == "GET" && path == "/api/pages" -> {
                val pages = runBlocking { repository.getRootPages().first() }
                http(200, "application/json", pagesToJson(pages))
            }
            method == "GET" && path == "/api/notes" -> {
                val pageId = params["pageId"]?.toLongOrNull() ?: 0L
                val notes = runBlocking { repository.getAllNotesByPage(pageId).first() }
                http(200, "application/json", notesToJson(notes))
            }
            method == "POST" && path == "/api/note/add" -> {
                val form = parseQuery(body)
                val pageId = (form["pageId"] ?: params["pageId"])?.toLongOrNull() ?: 0L
                val text = form["text"] ?: params["text"] ?: ""
                if (text.isNotBlank()) runBlocking { repository.insertNote(Note(pageId = pageId, text = text)) }
                http(200, "application/json", "{\"ok\":true}")
            }
            method == "POST" && path == "/api/note/toggle" -> {
                val id = (params["id"] ?: parseQuery(body)["id"])?.toLongOrNull()
                if (id != null) {
                    val note = runBlocking { repository.getNoteById(id) }
                    note?.let { runBlocking { repository.updateNote(it.copy(done = !it.done)) } }
                }
                http(200, "application/json", "{\"ok\":true}")
            }
            method == "POST" && path == "/api/note/update" -> {
                val form = parseQuery(body)
                val id = (params["id"] ?: form["id"])?.toLongOrNull()
                val text = form["text"] ?: params["text"] ?: ""
                if (id != null) {
                    val note = runBlocking { repository.getNoteById(id) }
                    note?.let { runBlocking { repository.updateNote(it.copy(text = text, updatedAt = System.currentTimeMillis())) } }
                }
                http(200, "application/json", "{\"ok\":true}")
            }
            method == "POST" && path == "/api/note/delete" -> {
                val id = (params["id"] ?: parseQuery(body)["id"])?.toLongOrNull()
                if (id != null) runBlocking { repository.deleteNote(id) }
                http(200, "application/json", "{\"ok\":true}")
            }
            method == "POST" && path == "/api/page/add" -> {
                val form = parseQuery(body)
                val name = form["name"] ?: params["name"] ?: "New Page"
                runBlocking { repository.insertPage(Page(name = name)) }
                http(200, "application/json", "{\"ok\":true}")
            }
            else -> http(404, "text/plain", "Not found")
        }
    }

    private fun pagesToJson(pages: List<Page>): String {
        return pages.joinToString(prefix = "[", postfix = "]") { p ->
            "{\"id\":${p.id},\"name\":\"${escape(p.name)}\",\"pageType\":${p.pageType}}"
        }
    }

    private fun notesToJson(notes: List<Note>): String {
        return notes.joinToString(prefix = "[", postfix = "]") { n ->
            "{\"id\":${n.id},\"text\":\"${escape(n.text)}\",\"done\":${n.done},\"priority\":${n.priority}}"
        }
    }

    private fun escape(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun http(status: Int, contentType: String, body: String): String {
        val statusText = if (status == 200) "OK" else "Not Found"
        return "HTTP/1.1 $status $statusText\r\nContent-Type: $contentType\r\nContent-Length: ${body.toByteArray(Charsets.UTF_8).size}\r\nConnection: close\r\n\r\n$body"
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split("&").mapNotNull { part ->
            val idx = part.indexOf('=')
            if (idx < 0) null else part.substring(0, idx) to java.net.URLDecoder.decode(part.substring(idx + 1), "UTF-8")
        }.toMap()
    }

    private fun getLocalIpAddress(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val intf = interfaces.nextElement()
                val addrs = intf.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (!addr.isLoopbackAddress && addr is java.net.Inet4Address) {
                        return addr.hostAddress ?: "127.0.0.1"
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return "127.0.0.1"
    }

    private fun indexHtml(): String = "<html><body><h1>Pentastic Remote Edit</h1><p>Use the Android app server.</p></body></html>"
}
