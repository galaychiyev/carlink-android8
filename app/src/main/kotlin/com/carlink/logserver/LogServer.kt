package com.carlink.logserver

import android.content.Context
import android.util.Base64
import com.carlink.logging.FileLogManager
import com.carlink.logging.LogBuffer
import com.carlink.logging.logInfo
import com.carlink.logging.logWarn
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import kotlin.concurrent.thread

/**
 * Tiny, dependency-free HTTP server that hands the app's logs to a phone or PC on the same
 * Wi-Fi — no USB stick, no "share" target, no internet needed (a phone hotspot the head unit
 * joins is enough). It serves a short index page listing the saved log files plus the current
 * in-memory log, each as a plain-text download.
 *
 * Protected by HTTP Basic auth: any username, the password is [getPassword] (shown and editable
 * in the app). The server only ever reads from the app's own logs directory and the in-memory
 * buffer, and a download is refused unless the requested name matches a real log file, so there
 * is no path traversal. It binds to all interfaces on [getPort]; reachable only to devices on
 * the same local network, and then only with the password.
 *
 * Single-user by design: requests are handled one at a time on the accept thread. Logs are
 * small and only the owner connects, so this is deliberately simple rather than concurrent.
 */
object LogServer {
    private const val PREFS = "carlink_logserver"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PASSWORD = "password"
    private const val KEY_PORT = "port"
    const val DEFAULT_PASSWORD = "carlink"
    const val DEFAULT_PORT = 8080
    private const val TAG = "LOGSRV"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun getPassword(context: Context): String =
        prefs(context).getString(KEY_PASSWORD, DEFAULT_PASSWORD).takeUnless { it.isNullOrBlank() }
            ?: DEFAULT_PASSWORD

    fun setPassword(
        context: Context,
        password: String,
    ) {
        val clean = password.trim().ifBlank { DEFAULT_PASSWORD }
        prefs(context).edit().putString(KEY_PASSWORD, clean).apply()
    }

    fun getPort(context: Context): Int = prefs(context).getInt(KEY_PORT, DEFAULT_PORT)

    @Volatile private var serverSocket: ServerSocket? = null

    @Volatile private var running = false

    val isRunning: Boolean get() = running

    /** Start the server if the user has switched it on; used on app launch. */
    fun startIfEnabled(context: Context) {
        if (isEnabled(context)) start(context)
    }

    @Synchronized
    fun start(context: Context) {
        if (running) return
        val app = context.applicationContext
        prefs(app).edit().putBoolean(KEY_ENABLED, true).apply()
        val port = getPort(app)
        try {
            val socket = ServerSocket(port)
            socket.reuseAddress = true
            serverSocket = socket
            running = true
            logInfo("[LOGSRV] Started on port $port", tag = TAG)
            thread(name = "carlink-logserver", isDaemon = true) { acceptLoop(app, socket) }
        } catch (e: Exception) {
            logWarn("[LOGSRV] Could not start on port $port: ${e.message}", tag = TAG)
            running = false
            serverSocket = null
        }
    }

    @Synchronized
    fun stop(context: Context? = null) {
        running = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        context?.let { prefs(it).edit().putBoolean(KEY_ENABLED, false).apply() }
        logInfo("[LOGSRV] Stopped", tag = TAG)
    }

    private fun acceptLoop(
        context: Context,
        socket: ServerSocket,
    ) {
        while (running) {
            val client =
                try {
                    socket.accept()
                } catch (_: Exception) {
                    break // socket closed by stop()
                }
            try {
                handle(context, client)
            } catch (e: Exception) {
                logWarn("[LOGSRV] Request failed: ${e.message}", tag = TAG)
            } finally {
                try {
                    client.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun handle(
        context: Context,
        client: Socket,
    ) {
        val reader = BufferedReader(InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8))
        val requestLine = reader.readLine() ?: return
        val parts = requestLine.split(" ")
        val path = parts.getOrElse(1) { "/" }

        // Read headers; capture Authorization.
        var auth: String? = null
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            if (line.startsWith("Authorization:", ignoreCase = true)) {
                auth = line.substringAfter(":").trim()
            }
        }

        val out = client.getOutputStream()
        if (!authorized(context, auth)) {
            sendUnauthorized(out)
            return
        }

        when {
            path == "/" || path.startsWith("/?") -> sendIndex(context, out)
            path.startsWith("/view") -> sendView(context, out, path)
            path.startsWith("/raw") -> sendRaw(context, out, path)
            path.startsWith("/live") -> sendLive(context, out)
            path.startsWith("/dl") -> sendDownload(context, out, path)
            else -> sendText(out, "404 Not Found", "404\n")
        }
    }

    /** The decoded `f=` query value from a path, or null (meaning the live log). */
    private fun fileNameParam(path: String): String? =
        path.substringAfter("?", "").split("&")
            .firstOrNull { it.startsWith("f=") }
            ?.substringAfter("=")
            ?.let { urlDecode(it) }
            ?.takeIf { it.isNotBlank() }

    private fun authorized(
        context: Context,
        authHeader: String?,
    ): Boolean {
        if (authHeader == null || !authHeader.startsWith("Basic ", ignoreCase = true)) return false
        return try {
            val decoded = String(Base64.decode(authHeader.substring(6).trim(), Base64.DEFAULT), StandardCharsets.UTF_8)
            // Form is "user:password"; we accept any username.
            val pass = decoded.substringAfter(":", "")
            pass == getPassword(context)
        } catch (_: Exception) {
            false
        }
    }

    private fun sendUnauthorized(out: OutputStream) {
        val body = "Password required.\n".toByteArray(StandardCharsets.UTF_8)
        val header =
            "HTTP/1.0 401 Unauthorized\r\n" +
                "WWW-Authenticate: Basic realm=\"Carlink logs\"\r\n" +
                "Content-Type: text/plain; charset=utf-8\r\n" +
                "Content-Length: ${body.size}\r\n" +
                "Connection: close\r\n\r\n"
        out.write(header.toByteArray(StandardCharsets.UTF_8))
        out.write(body)
        out.flush()
    }

    private fun sendIndex(
        context: Context,
        out: OutputStream,
    ) {
        val files = FileLogManager.getInstance(context).getLogFiles()
        val sb = StringBuilder()
        sb.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        sb.append("<title>Carlink logs</title>")
        sb.append(
            "<style>" +
                "body{font-family:sans-serif;margin:0;background:#0E1415;color:#DDE4E5}" +
                ".wrap{max-width:720px;margin:0 auto;padding:16px}" +
                "h2{color:#fff;font-size:20px}" +
                ".row{padding:14px;margin-bottom:10px;border-radius:14px;background:#30393A;" +
                "display:flex;align-items:center;gap:12px}" +
                ".row.live{background:#13272B;border:1px solid #2F5F68}" +
                ".info{flex:1;min-width:0}" +
                ".name{font-weight:600;word-break:break-all;color:#DDE4E5}" +
                ".sz{color:#AAB5B6;font-size:13px;margin-left:6px}" +
                ".note{color:#AAB5B6;font-size:14px}" +
                ".dot{display:inline-block;width:9px;height:9px;border-radius:50%;background:#81C784;" +
                "margin-right:8px;vertical-align:middle;animation:pulse 1.4s infinite}" +
                ".badge{display:inline-block;margin-left:8px;padding:2px 8px;border-radius:8px;" +
                "background:#81C784;color:#0E1415;font-size:11px;font-weight:700;vertical-align:middle}" +
                "@keyframes pulse{0%{opacity:1}50%{opacity:.25}100%{opacity:1}}" +
                "a.btn{flex:none;padding:10px 16px;border-radius:12px;margin-left:8px;" +
                "font-size:14px;cursor:pointer;text-decoration:none}" +
                "a.dl{background:#76C7D6;color:#003640;font-weight:600}" +
                "a.vw{background:#1A2324;color:#76C7D6;border:1px solid #3F484A}" +
                "</style></head><body><div class=\"wrap\">",
        )
        sb.append("<h2>Carlink logs</h2>")
        // Live log (current session).
        appendRow(sb, name = "Live log (current session)", query = null, kb = null)
        if (files.isEmpty()) {
            sb.append("<p class=\"note\">No saved log files. Turn on \"Save logs to file\" to keep them.</p>")
        } else {
            for (f in files) {
                appendRow(sb, name = f.name, query = f.name, kb = (f.length() + 1023) / 1024)
            }
        }
        sb.append("</div></body></html>")
        sendHtml(out, sb.toString())
    }

    private fun appendRow(
        sb: StringBuilder,
        name: String,
        query: String?,
        kb: Long?,
    ) {
        // query == null means the live log; otherwise it is a saved file name.
        val isLive = query == null
        val q = if (!isLive) "?f=" + urlEncode(query!!) else ""
        val saveUrl = if (!isLive) "/dl$q" else "/live"
        val viewUrl = "/view$q"
        // Name (and size) on the left, View + Save on the same line to the right.
        // The live row stands out: teal tint, a pulsing green dot and a LIVE badge.
        sb.append("<div class=\"row").append(if (isLive) " live" else "").append("\">")
        sb.append("<div class=\"info\">")
        if (isLive) sb.append("<span class=\"dot\"></span>")
        sb.append("<span class=\"name\">").append(escape(name)).append("</span>")
        if (isLive) sb.append("<span class=\"badge\">LIVE</span>")
        if (kb != null) sb.append("<span class=\"sz\">").append(kb).append(" KB</span>")
        sb.append("</div>")
        // View opens the log in the browser (live-follow + filter); Save downloads it.
        sb.append("<a class=\"btn vw\" href=\"").append(viewUrl).append("\">View</a>")
        sb.append("<a class=\"btn dl\" href=\"").append(saveUrl).append("\">Save</a>")
        sb.append("</div>")
    }

    private fun sendLive(
        context: Context,
        out: OutputStream,
    ) {
        val tmp = File(context.cacheDir, "live-log-serve.txt")
        val ok = LogBuffer.writeTo(tmp)
        if (!ok) {
            sendText(out, "200 OK", "The live log is empty.\n")
            return
        }
        streamFile(out, tmp, "carlink-live.txt", inline = false)
    }

    private fun sendDownload(
        context: Context,
        out: OutputStream,
        path: String,
    ) {
        val name = fileNameParam(path)
        // Only serve a name that matches a real log file (no path traversal).
        val file = FileLogManager.getInstance(context).getLogFiles().firstOrNull { it.name == name }
        if (name == null || file == null) {
            sendText(out, "404 Not Found", "No such log file.\n")
            return
        }
        streamFile(out, file, file.name, inline = false)
    }

    /** Raw log text served inline (for the in-browser viewer to fetch and poll). */
    private fun sendRaw(
        context: Context,
        out: OutputStream,
        path: String,
    ) {
        val name = fileNameParam(path)
        if (name == null) {
            // Live log.
            val tmp = File(context.cacheDir, "live-log-serve.txt")
            if (!LogBuffer.writeTo(tmp)) {
                sendText(out, "200 OK", "")
                return
            }
            streamFile(out, tmp, "carlink-live.txt", inline = true)
            return
        }
        val file = FileLogManager.getInstance(context).getLogFiles().firstOrNull { it.name == name }
        if (file == null) {
            sendText(out, "404 Not Found", "No such log file.\n")
            return
        }
        streamFile(out, file, file.name, inline = true)
    }

    /** In-browser log viewer: live-follow (for the live log), level filter and text search. */
    private fun sendView(
        context: Context,
        out: OutputStream,
        path: String,
    ) {
        val name = fileNameParam(path)
        val live = name == null
        if (!live) {
            // Guard: only a real file may be viewed.
            val exists = FileLogManager.getInstance(context).getLogFiles().any { it.name == name }
            if (!exists) {
                sendText(out, "404 Not Found", "No such log file.\n")
                return
            }
        }
        val rawUrl = if (live) "/raw" else "/raw?f=" + urlEncode(name!!)
        val title = if (live) "Live log" else name!!
        sendHtml(out, viewerHtml(rawUrl, live, title))
    }

    private fun streamFile(
        out: OutputStream,
        file: File,
        downloadName: String,
        inline: Boolean,
    ) {
        val disposition = if (inline) "inline" else "attachment; filename=\"$downloadName\""
        val header =
            "HTTP/1.0 200 OK\r\n" +
                "Content-Type: text/plain; charset=utf-8\r\n" +
                "Content-Disposition: $disposition\r\n" +
                "Cache-Control: no-store\r\n" +
                "Content-Length: ${file.length()}\r\n" +
                "Connection: close\r\n\r\n"
        out.write(header.toByteArray(StandardCharsets.UTF_8))
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
        }
        out.flush()
    }

    private fun viewerHtml(
        rawUrl: String,
        live: Boolean,
        title: String,
    ): String {
        // Triple-quoted so the embedded CSS/JS needs no escaping. Two placeholders are filled below.
        val liveControls =
            if (live) {
                """<label class="chip live"><input type="checkbox" id="auto" checked>&#9679; Live</label>"""
            } else {
                ""
            }
        // Plain triple-quoted string with __TOKEN__ placeholders; the content holds no '$',
        // so Kotlin string interpolation never triggers.
        val template =
            """<!DOCTYPE html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>__TITLE__ Carlink</title>
<style>
 body{margin:0;background:#0E1415;color:#DDE4E5;font-family:sans-serif}
 .bar{position:sticky;top:0;background:#1A2324;padding:10px;display:flex;flex-direction:column;gap:10px;
      border-bottom:1px solid #3F484A}
 .r1{display:flex;gap:10px;align-items:center}
 .r2{display:flex;gap:8px;align-items:center;flex-wrap:wrap}
 .bar a.back{color:#76C7D6;text-decoration:none;font-size:22px;line-height:1}
 #q{flex:1;min-width:120px;padding:10px 12px;border-radius:12px;border:1px solid #3F484A;
    background:#30393A;color:#DDE4E5;font-size:15px}
 #q:focus{outline:none;border-color:#76C7D6}
 .flbl{font-size:13px;color:#AAB5B6;margin-right:2px}
 .chip{padding:7px 14px;border-radius:12px;font-size:13px;cursor:pointer;user-select:none;
       border:1.5px solid;background:transparent}
 .chip input{display:none}
 .chip.E{color:#E57373;border-color:#E57373}
 .chip.W{color:#FFB74D;border-color:#FFB74D}
 .chip.I{color:#64B5F6;border-color:#64B5F6}
 .chip.D{color:#4DD0E1;border-color:#4DD0E1}
 .chip.live{color:#81C784;border-color:#81C784}
 .chip.E.on{background:#E57373;color:#0E1415}
 .chip.W.on{background:#FFB74D;color:#0E1415}
 .chip.I.on{background:#64B5F6;color:#0E1415}
 .chip.D.on{background:#4DD0E1;color:#0E1415}
 .chip.live.on{background:#81C784;color:#0E1415}
 .meta{font-size:12px;color:#AAB5B6;margin-left:auto}
 pre{margin:0;padding:10px;white-space:pre-wrap;word-break:break-word;font-size:12px;line-height:1.45;
     font-family:ui-monospace,Menlo,Consolas,monospace}
 .E{color:#E57373}.W{color:#FFB74D}.D{color:#4DD0E1}.I{color:#cfe3f5}.V{color:#889394}
</style></head><body>
<div class="bar">
 <div class="r1">
  <a class="back" href="/">&#8592;</a>
  <input id="q" type="text" placeholder="Filter text...">
 </div>
 <div class="r2">
  <span class="flbl">Show:</span>
  <label class="chip E"><input type="checkbox" class="lv" value="E" checked>Error</label>
  <label class="chip W"><input type="checkbox" class="lv" value="W" checked>Warning</label>
  <label class="chip I"><input type="checkbox" class="lv" value="I" checked>Info</label>
  <label class="chip D"><input type="checkbox" class="lv" value="D" checked>Debug</label>
  __LIVE_CONTROLS__
  <span class="meta" id="meta"></span>
 </div>
</div>
<pre id="log">Loading...</pre>
<script>
 var RAW="__RAW__", LIVE=__LIVE__, raw="";
 function esc(s){return s.replace(/&/g,"&amp;").replace(/</g,"&lt;").replace(/>/g,"&gt;");}
 function levels(){var a=[];document.querySelectorAll(".lv:checked").forEach(function(c){a.push(c.value);});return a;}
 function render(){
   var q=document.getElementById("q").value.toLowerCase();
   var lv=levels(), lines=raw.split("\n"), out=[], shown=0;
   for(var i=0;i<lines.length;i++){
     var ln=lines[i]; if(!ln) continue;
     var m=ln.match(/^\S+\s([EWIDVA])\s/); var L=m?m[1]:"I";
     if(lv.indexOf(L)<0 && "EWID".indexOf(L)>=0) continue;
     if(q && ln.toLowerCase().indexOf(q)<0) continue;
     var cls="EWIDV".indexOf(L)>=0?L:"I";
     out.push('<span class="'+cls+'">'+esc(ln)+"</span>"); shown++;
   }
   var atBottom=(window.innerHeight+window.scrollY)>=(document.body.scrollHeight-60);
   document.getElementById("log").innerHTML=out.join("\n")||"(no matching lines)";
   document.getElementById("meta").textContent=shown+" lines";
   if(LIVE && atBottom) window.scrollTo(0,document.body.scrollHeight);
 }
 function load(){
   fetch(RAW,{cache:"no-store"}).then(function(r){return r.text();}).then(function(t){raw=t;render();}).catch(function(){});
 }
 function syncChips(){document.querySelectorAll(".chip").forEach(function(ch){
   var cb=ch.querySelector("input"); if(cb.checked)ch.classList.add("on"); else ch.classList.remove("on");});}
 document.getElementById("q").addEventListener("input",render);
 document.querySelectorAll(".chip input").forEach(function(c){
   c.addEventListener("change",function(){syncChips();render();});});
 syncChips();
 load();
 if(LIVE){setInterval(function(){var a=document.getElementById("auto");if(!a||a.checked)load();},2000);}
</script></body></html>"""
        return template
            .replace("__TITLE__", escape(title))
            .replace("__LIVE_CONTROLS__", liveControls)
            .replace("__RAW__", rawUrl)
            .replace("__LIVE__", if (live) "true" else "false")
    }

    private fun sendHtml(
        out: OutputStream,
        html: String,
    ) {
        val body = html.toByteArray(StandardCharsets.UTF_8)
        val header =
            "HTTP/1.0 200 OK\r\n" +
                "Content-Type: text/html; charset=utf-8\r\n" +
                "Content-Length: ${body.size}\r\n" +
                "Connection: close\r\n\r\n"
        out.write(header.toByteArray(StandardCharsets.UTF_8))
        out.write(body)
        out.flush()
    }

    private fun sendText(
        out: OutputStream,
        status: String,
        text: String,
    ) {
        val body = text.toByteArray(StandardCharsets.UTF_8)
        val header =
            "HTTP/1.0 $status\r\n" +
                "Content-Type: text/plain; charset=utf-8\r\n" +
                "Content-Length: ${body.size}\r\n" +
                "Connection: close\r\n\r\n"
        out.write(header.toByteArray(StandardCharsets.UTF_8))
        out.write(body)
        out.flush()
    }

    private fun escape(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun urlEncode(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")

    private fun urlDecode(s: String): String =
        try {
            URLDecoder.decode(s, "UTF-8")
        } catch (_: Exception) {
            s
        }

    /** Best-effort local IPv4 address of this device (Wi-Fi/ethernet), or null if none is up. */
    fun localIpAddress(): String? =
        try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress }
                ?.hostAddress
        } catch (_: Exception) {
            null
        }

    /** The URL to type on the phone, e.g. "http://192.168.43.5:8080", or null if no network. */
    fun url(context: Context): String? {
        val ip = localIpAddress() ?: return null
        return "http://$ip:${getPort(context)}"
    }
}
