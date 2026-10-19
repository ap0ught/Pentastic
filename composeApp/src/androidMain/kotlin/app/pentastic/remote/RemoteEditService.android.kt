package app.pentastic.remote

import android.content.Context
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
import org.json.JSONArray
import org.json.JSONObject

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

class AndroidRemoteEditService(
    private val context: Context,
    private val repository: MyRepository,
) : RemoteEditService {
    private val _isRunning = MutableStateFlow(false)
    override val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()
    private val _url = MutableStateFlow("")
    override val url: StateFlow<String> = _url.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null

    override fun start(): String {
        if (_isRunning.value) return _url.value
        val ip = getLocalIpAddress()
        val port = 8099
        return try {
            val ss = ServerSocket(port)
            serverSocket = ss
            _url.value = "http://$ip:$port/"
            _isRunning.value = true
            acceptThread = Thread {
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
        try {
            serverSocket?.close()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        serverSocket = null
        acceptThread = null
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

                val headers = mutableMapOf<String, String>()
                var contentLength = 0
                var line = reader.readLine()
                while (!line.isNullOrEmpty()) {
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        val key = line.substring(0, idx).trim().lowercase()
                        val value = line.substring(idx + 1).trim()
                        headers[key] = value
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
                val arr = JSONArray()
                pages.forEach { p ->
                    arr.put(JSONObject().put("id", p.id).put("name", p.name).put("pageType", p.pageType))
                }
                http(200, "application/json", arr.toString())
            }
            method == "GET" && path == "/api/notes" -> {
                val pageId = params["pageId"]?.toLongOrNull() ?: 0L
                val notes = runBlocking { repository.getAllNotesByPage(pageId).first() }
                val arr = JSONArray()
                notes.forEach { n ->
                    arr.put(JSONObject()
                        .put("id", n.id)
                        .put("text", n.text)
                        .put("done", n.done)
                        .put("priority", n.priority))
                }
                http(200, "application/json", arr.toString())
            }
            method == "POST" && path == "/api/note/add" -> {
                val form = parseForm(body)
                val pageId = (form["pageId"] ?: params["pageId"])?.toLongOrNull() ?: 0L
                val text = form["text"] ?: params["text"] ?: ""
                if (text.isNotBlank()) {
                    runBlocking { repository.insertNote(Note(pageId = pageId, text = text)) }
                }
                http(200, "application/json", "{\"ok\":true}")
            }
            method == "POST" && path == "/api/note/toggle" -> {
                val id = (params["id"] ?: parseForm(body)["id"])?.toLongOrNull()
                if (id != null) {
                    val note = runBlocking { repository.getNoteById(id) }
                    note?.let { runBlocking { repository.updateNote(it.copy(done = !it.done)) } }
                }
                http(200, "application/json", "{\"ok\":true}")
            }
            method == "POST" && path == "/api/note/update" -> {
                val form = parseForm(body)
                val id = (params["id"] ?: form["id"])?.toLongOrNull()
                val text = form["text"] ?: params["text"] ?: ""
                if (id != null) {
                    val note = runBlocking { repository.getNoteById(id) }
                    note?.let { runBlocking { repository.updateNote(it.copy(text = text, updatedAt = System.currentTimeMillis())) } }
                }
                http(200, "application/json", "{\"ok\":true}")
            }
            method == "POST" && path == "/api/note/delete" -> {
                val id = (params["id"] ?: parseForm(body)["id"])?.toLongOrNull()
                if (id != null) runBlocking { repository.deleteNote(id) }
                http(200, "application/json", "{\"ok\":true}")
            }
            method == "POST" && path == "/api/page/add" -> {
                val form = parseForm(body)
                val name = form["name"] ?: params["name"] ?: "New Page"
                runBlocking { repository.insertPage(Page(name = name)) }
                http(200, "application/json", "{\"ok\":true}")
            }
            else -> http(404, "text/plain", "Not found")
        }
    }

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

    private fun parseForm(body: String): Map<String, String> {
        return parseQuery(body)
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

    private fun indexHtml(): String {
        return """
            <!DOCTYPE html>
            <html>
            <head>
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>Pentastic Remote Edit</title>
                <style>
                    :root { color-scheme: light dark; }
                    * { box-sizing: border-box; }
                    body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; margin: 0; padding: 16px; background: #f2f2f7; color: #1c1c1e; }
                    .container { max-width: 680px; margin: 0 auto; }
                    header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 20px; }
                    header h1 { font-size: 30px; margin: 0; letter-spacing: -0.5px; }
                    header .badge { font-size: 12px; background: #5b6cff; color: #fff; padding: 4px 10px; border-radius: 999px; }
                    .page { background: #fff; border-radius: 16px; padding: 18px; margin-bottom: 16px; box-shadow: 0 4px 16px rgba(0,0,0,0.06); transition: transform .15s ease; }
                    .page:hover { transform: translateY(-1px); }
                    .page h2 { margin: 0 0 14px; font-size: 19px; display: flex; align-items: center; gap: 8px; }
                    .page h2::before { content: ''; width: 4px; height: 18px; background: #5b6cff; border-radius: 2px; }
                    .note { display: flex; align-items: center; gap: 12px; padding: 10px 0; border-bottom: 1px solid #f0f0f5; }
                    .note:last-of-type { border-bottom: none; }
                    .note input[type="checkbox"] { width: 20px; height: 20px; accent-color: #5b6cff; cursor: pointer; }
                    .note .text { flex: 1; font-size: 16px; line-height: 1.4; cursor: pointer; padding: 4px 6px; border-radius: 6px; }
                    .note .text:hover { background: #f4f4f9; }
                    .note .text.editing { background: #fffbe6; }
                    .note.done .text { text-decoration: line-through; color: #9a9aa0; }
                    .actions { display: flex; gap: 6px; }
                    .btn { padding: 8px 14px; border: none; border-radius: 10px; font-size: 14px; font-weight: 500; cursor: pointer; transition: opacity .15s; }
                    .btn:hover { opacity: .85; }
                    .btn-primary { background: #5b6cff; color: #fff; }
                    .btn-ghost { background: transparent; color: #5b6cff; }
                    .btn-danger { background: #ff3b30; color: #fff; }
                    .row { display: flex; gap: 8px; margin-top: 14px; }
                    input[type="text"] { flex: 1; padding: 10px 12px; border: 1px solid #d1d1d6; border-radius: 10px; font-size: 16px; background: #fafafa; }
                    input[type="text"]:focus { outline: none; border-color: #5b6cff; background: #fff; }
                    .empty { text-align: center; color: #9a9aa0; padding: 20px 0; font-style: italic; }
                    .toast { position: fixed; bottom: 20px; left: 50%; transform: translateX(-50%) translateY(80px); background: #1c1c1e; color: #fff; padding: 10px 18px; border-radius: 999px; font-size: 14px; opacity: 0; transition: all .25s ease; z-index: 10; }
                    .toast.show { transform: translateX(-50%) translateY(0); opacity: 1; }
                    .spinner { display: inline-block; width: 18px; height: 18px; border: 2px solid #d1d1d6; border-top-color: #5b6cff; border-radius: 50%; animation: spin .7s linear infinite; vertical-align: middle; }
                    @keyframes spin { to { transform: rotate(360deg); } }
                    footer { text-align: center; color: #9a9aa0; font-size: 12px; margin-top: 24px; }
                    @media (prefers-color-scheme: dark) {
                        body { background: #000; color: #f2f2f7; }
                        .page { background: #1c1c1e; box-shadow: none; }
                        .note { border-bottom-color: #2c2c2e; }
                        .note .text:hover { background: #2c2c2e; }
                        input[type="text"] { background: #1c1c1e; color: #f2f2f7; border-color: #3a3a3c; }
                        input[type="text"]:focus { background: #2c2c2e; }
                        .btn-ghost { color: #8e8eff; }
                        .toast { background: #f2f2f7; color: #1c1c1e; }
                    }
                </style>
            </head>
            <body>
                <div class="container">
                    <header>
                        <h1>Pentastic</h1>
                        <span class="badge" id="status">Connected</span>
                    </header>
                    <div id="app"><div class="empty"><span class="spinner"></span> Loading…</div></div>
                    <footer>Remote edit · changes sync instantly</footer>
                </div>
                <div class="toast" id="toast"></div>
                <script>
                    let toastTimer = null;
                    function showToast(msg) {
                        const t = document.getElementById('toast');
                        t.textContent = msg;
                        t.classList.add('show');
                        if (toastTimer) clearTimeout(toastTimer);
                        toastTimer = setTimeout(() => t.classList.remove('show'), 1800);
                    }
                    async function api(path, opts) { const r = await fetch(path, opts); return r.json(); }
                    function escapeHtml(s){ return s.replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c])); }
                    async function load() {
                        try {
                            const pages = await api('/api/pages');
                            let html = '';
                            if (pages.length === 0) {
                                html = '<div class="page"><div class="empty">No pages yet. Create one below.</div></div>';
                            }
                            for (const p of pages) {
                                const notes = await api('/api/notes?pageId=' + p.id);
                                html += '<div class="page"><h2>' + escapeHtml(p.name) + '</h2>';
                                if (notes.length === 0) {
                                    html += '<div class="empty">No tasks yet.</div>';
                                } else {
                                    html += notes.map(n => noteHtml(n)).join('');
                                }
                                html += '<div class="row"><input id="new-' + p.id + '" type="text" placeholder="New task" onkeydown="if(event.key===\'Enter\')add(' + p.id + ')"><button class="btn-primary" onclick="add(' + p.id + ')">Add</button></div>';
                                html += '</div>';
                            }
                            html += '<div class="page"><h2>New page</h2><div class="row"><input id="newpage" type="text" placeholder="Page name" onkeydown="if(event.key===\'Enter\')addPage()"><button class="btn-primary" onclick="addPage()">Add page</button></div></div>';
                            document.getElementById('app').innerHTML = html;
                        } catch (e) {
                            document.getElementById('status').textContent = 'Offline';
                            showToast('Connection lost');
                        }
                    }
                    function noteHtml(n) {
                        return '<div class="note ' + (n.done ? 'done' : '') + '" id="note-' + n.id + '">' +
                            '<input type="checkbox" ' + (n.done ? 'checked' : '') + ' onchange="toggle(' + n.id + ')">' +
                            '<span class="text" onclick="startEdit(' + n.id + ', this)" data-text="' + escapeHtml(n.text).replace(/"/g,'&quot;') + '">' + escapeHtml(n.text) + '</span>' +
                            '<div class="actions"><button class="btn btn-danger" onclick="del(' + n.id + ')">Delete</button></div>' +
                            '</div>';
                    }
                    async function toggle(id){ await api('/api/note/toggle?id=' + id, {method:'POST'}); load(); }
                    async function del(id){
                        if (!confirm('Delete this task?')) return;
                        await api('/api/note/delete?id=' + id, {method:'POST'}); showToast('Deleted'); load();
                    }
                    async function add(pid){
                        const input = document.getElementById('new-' + pid);
                        const text = input.value.trim();
                        if (!text) return;
                        const fd = new URLSearchParams(); fd.append('pageId', pid); fd.append('text', text);
                        await api('/api/note/add', {method:'POST', headers:{'Content-Type':'application/x-www-form-urlencoded'}, body: fd.toString()});
                        input.value = ''; showToast('Added'); load();
                    }
                    async function addPage(){
                        const input = document.getElementById('newpage');
                        const name = input.value.trim();
                        if (!name) return;
                        const fd = new URLSearchParams(); fd.append('name', name);
                        await api('/api/page/add', {method:'POST', headers:{'Content-Type':'application/x-www-form-urlencoded'}, body: fd.toString()});
                        input.value = ''; showToast('Page added'); load();
                    }
                    function startEdit(id, el) {
                        if (el.querySelector('input')) return;
                        const current = el.getAttribute('data-text') || el.textContent;
                        const input = document.createElement('input');
                        input.type = 'text';
                        input.value = current;
                        input.className = 'editing';
                        input.style.flex = '1';
                        el.textContent = '';
                        el.appendChild(input);
                        input.focus();
                        input.select();
                        const save = async () => {
                            const val = input.value.trim();
                            if (val && val !== current) {
                                const fd = new URLSearchParams(); fd.append('id', id); fd.append('text', val);
                                await api('/api/note/update', {method:'POST', headers:{'Content-Type':'application/x-www-form-urlencoded'}, body: fd.toString()});
                                showToast('Saved');
                            }
                            load();
                        };
                        input.onblur = save;
                        input.onkeydown = (e) => { if (e.key === 'Enter') { input.blur(); } if (e.key === 'Escape') { load(); } };
                    }
                    load();
                    setInterval(load, 8000);
                </script>
            </body>
            </html>
        """.trimIndent()
    }
}
