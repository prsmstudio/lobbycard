package tv.lobbycard

import android.content.Context
import android.util.Log
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Collections

/** Small LAN web page for managing Letterboxd lists while Lobbycard is open. */
internal class ListWebServer(private val app: Context, val port: Int) {
    private var socket: ServerSocket? = null
    private var worker: Thread? = null
    @Volatile private var running = false

    fun start(): Boolean {
        if (running) return true
        val server = try { ServerSocket(port) } catch (_: IOException) { return false }
        socket = server
        running = true
        worker = Thread({
            while (running) {
                val client = try { server.accept() } catch (_: IOException) { break }
                try {
                    client.use { handle(it) }
                } catch (e: Exception) {
                    Log.w("Lobbycard", "List web request failed: ${e.javaClass.simpleName}")
                }
            }
        }, "LobbycardListWeb").apply {
            isDaemon = true
            start()
        }
        return true
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
        socket = null
        worker?.interrupt()
        worker = null
    }

    private fun readLine(input: InputStream): String? {
        val bytes = ArrayList<Byte>()
        while (true) {
            val value = try { input.read() } catch (_: IOException) { return null }
            if (value < 0) return if (bytes.isEmpty()) null else String(bytes.toByteArray(), Charsets.UTF_8)
            if (value == '\n'.code) {
                if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.removeAt(bytes.lastIndex)
                return String(bytes.toByteArray(), Charsets.UTF_8)
            }
            bytes.add(value.toByte())
            if (bytes.size > 16 * 1024) return null
        }
    }

    private fun decode(value: String): String = runCatching {
        URLDecoder.decode(value, "UTF-8")
    }.getOrDefault(value)

    private fun parseForm(body: String): Map<String, String> =
        body.split('&').mapNotNull { pair ->
            if (pair.isEmpty()) return@mapNotNull null
            val key = decode(pair.substringBefore('='))
            val value = decode(pair.substringAfter('=', ""))
            key to value
        }.toMap()

    private fun formValue(body: String, key: String) = parseForm(body)[key].orEmpty().trim()

    private fun escape(value: String): String = value
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&#39;")

    private fun respond(client: Socket, status: String, type: String, body: String,
                        extra: String = "") {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 ").append(status).append("\r\n")
            append("Content-Type: ").append(type).append("\r\n")
            append("Content-Length: ").append(bytes.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n")
            if (extra.isNotEmpty()) append(extra).append("\r\n")
            append("\r\n")
        }
        client.getOutputStream().apply {
            write(headers.toByteArray(Charsets.UTF_8))
            write(bytes)
            flush()
        }
    }

    private fun redirect(client: Socket, message: String, ok: Boolean) {
        val query = "msg=" + URLEncoder.encode(message, "UTF-8") + "&ok=" + if (ok) "1" else "0"
        respond(client, "303 See Other", "text/plain; charset=utf-8", "",
            "Location: /?$query")
    }

    private fun renderList(list: LetterboxdList): String {
        val media = LetterboxdLists.media(app, list.path)
        val options = MediaFilter.entries.joinToString("") { option ->
            val selected = if (option == media) " selected" else ""
            "<option value=\"${option.name}\"$selected>${escape(option.labelFor("Letterboxd"))}</option>"
        }
        return """
            <div class="card">
              <div class="title">${escape(list.title)}</div>
              <div class="path">${escape(list.path)}</div>
              <div class="actions">
                <form method="post" action="/media">
                  <input type="hidden" name="path" value="${escape(list.path)}">
                  <select name="media" aria-label="Media type">$options</select>
                  <button type="submit" class="soft">Save media</button>
                </form>
                <form method="post" action="/remove" onsubmit="return confirm('Remove this list?')">
                  <input type="hidden" name="path" value="${escape(list.path)}">
                  <button type="submit" class="danger">Remove</button>
                </form>
              </div>
            </div>
        """.trimIndent()
    }

    private fun renderPage(message: String, ok: Boolean): String {
        val custom = LetterboxdLists.custom(app)
        val official = LetterboxdLists.official(app)
        val notice = if (message.isBlank()) "" else
            "<div class=\"notice ${if (ok) "good" else "bad"}\">${escape(message)}</div>"
        val customHtml = if (custom.isEmpty())
            "<p class=\"empty\">No added lists yet. Paste any Letterboxd list link above.</p>"
        else custom.joinToString("\n") { renderList(it) }
        val officialHtml = official.joinToString("\n") { list ->
            "<div class=\"card quiet\"><div class=\"title\">${escape(list.title)}</div>" +
                "<div class=\"path\">${escape(list.path)}</div></div>"
        }
        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width, initial-scale=1">
              <title>Lobbycard lists</title>
              <style>
                :root { color-scheme: dark; }
                * { box-sizing: border-box; }
                body { margin: 0; background: #0d0c12; color: #f5f1ee;
                  font: 15px/1.45 -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif; }
                main { max-width: 720px; margin: 0 auto; padding: 28px 18px 48px; }
                h1 { font-size: 26px; margin: 0 0 6px; }
                h2 { font-size: 17px; margin: 28px 0 10px; }
                .sub { color: #aaa2a8; margin: 0 0 18px; }
                .add { display: flex; gap: 8px; margin: 0 0 8px; }
                input[type=text], input:not([type]), select {
                  min-width: 0; flex: 1; background: #1c1a22; color: #f5f1ee;
                  border: 1px solid #3a3742; border-radius: 10px; padding: 11px 12px;
                  font: inherit; }
                input:focus, select:focus { outline: 2px solid #ff7a1a; outline-offset: 1px; }
                button { border: 0; border-radius: 10px; padding: 11px 14px; font: inherit;
                  font-weight: 600; cursor: pointer; }
                .add button { background: #ff6b1a; color: #160c05; }
                .notice { border-radius: 10px; padding: 10px 12px; margin: 10px 0; }
                .notice.good { background: #1d3a2a; color: #b8efd0; }
                .notice.bad { background: #442222; color: #ffc7bf; }
                .card { background: #19171e; border: 1px solid #2c2933; border-radius: 12px;
                  padding: 12px 14px; margin: 10px 0; }
                .card.quiet { opacity: .86; }
                .title { font-weight: 600; }
                .path { color: #9d959f; font-size: 13px; word-break: break-all; margin-top: 2px; }
                .actions { display: flex; flex-wrap: wrap; gap: 10px; align-items: center;
                  margin-top: 10px; }
                .actions form { display: flex; gap: 8px; align-items: center; flex: 1 1 220px; }
                .actions select { flex: 1; padding: 8px 10px; }
                .actions button { padding: 8px 11px; font-size: 14px; }
                .soft { background: #2b2833; color: #f5f1ee; }
                .danger { background: #3a2024; color: #ffb0a5; }
                .empty { color: #9d959f; }
              </style>
            </head>
            <body>
              <main>
                <h1>Lobbycard lists</h1>
                <p class="sub">Manage Letterboxd lists for your TV. Changes are saved on the TV.</p>
                $notice
                <form class="add" method="post" action="/add">
                  <input name="url" type="text" inputmode="url" autocomplete="off"
                    placeholder="https://letterboxd.com/user/list/..." required>
                  <button type="submit">Add list</button>
                </form>
                <h2>My lists</h2>
                $customHtml
                <h2>Official lists</h2>
                <p class="sub">Refreshed from Letterboxd’s official feed on the TV.</p>
                $officialHtml
              </main>
            </body>
            </html>
        """.trimIndent()
    }

    private fun handle(client: Socket) {
        client.soTimeout = 8000
        val input = BufferedInputStream(client.getInputStream())
        val requestLine = readLine(input) ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 2) return
        val method = parts[0].uppercase()
        val target = parts[1]
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "")
        var contentLength = 0
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val index = line.indexOf(':')
            if (index > 0 && line.substring(0, index).trim().equals("content-length", true)) {
                contentLength = line.substring(index + 1).trim().toIntOrNull() ?: 0
            }
        }
        var body = ""
        if (contentLength in 1..64 * 1024) {
            val bytes = ByteArray(contentLength)
            var read = 0
            while (read < contentLength) {
                val count = input.read(bytes, read, contentLength - read)
                if (count < 0) break
                read += count
            }
            body = String(bytes, 0, read, Charsets.UTF_8)
        }
        when {
            method == "GET" && path == "/" -> {
                val params = parseForm(query)
                respond(client, "200 OK", "text/html; charset=utf-8",
                    renderPage(params["msg"].orEmpty(), params["ok"] == "1"))
            }
            method == "GET" && path == "/favicon.ico" ->
                respond(client, "204 No Content", "image/x-icon", "")
            method == "POST" && path == "/add" -> {
                val link = formValue(body, "url")
                val result = runCatching {
                    if (link.isEmpty()) throw SourceError("Paste a Letterboxd list URL first.")
                    if (!Vault.configured(app)) throw SourceError("Set up TMDB on the TV first.")
                    val ref = Catalog(Vault.load(app)).resolveLetterboxdList(link)
                    val list = LetterboxdList(ref.title, ref.path)
                    if (!LetterboxdLists.addCustom(app, list))
                        throw SourceError("That list is already in My lists.")
                    list.title
                }
                if (result.isSuccess) onChanged?.invoke()
                result.fold(
                    { redirect(client, "Added “$it”.", true) },
                    { error ->
                        val message = (error as? SourceError)?.message
                            ?: "Couldn’t add that list. Check the URL and the TV’s connection."
                        redirect(client, message, false)
                    }
                )
            }
            method == "POST" && path == "/remove" -> {
                val listPath = formValue(body, "path")
                val removed = listPath.isNotEmpty() && LetterboxdLists.removeCustom(app, listPath)
                if (removed) onChanged?.invoke()
                redirect(client, if (removed) "List removed." else "List not found.", removed)
            }
            method == "POST" && path == "/media" -> {
                val listPath = formValue(body, "path")
                val media = runCatching { MediaFilter.valueOf(formValue(body, "media")) }.getOrNull()
                if (listPath.isNotEmpty() && media != null) {
                    LetterboxdLists.setMedia(app, listPath, media)
                    onChanged?.invoke()
                    redirect(client, "Media set to ${media.labelFor("Letterboxd")}.", true)
                } else redirect(client, "Couldn’t save that media choice.", false)
            }
            else -> respond(client, "404 Not Found", "text/plain; charset=utf-8", "Not found")
        }
    }

    companion object {
        private var instance: ListWebServer? = null
        var onChanged: (() -> Unit)? = null

        fun start(context: Context) {
            synchronized(this) {
                if (instance != null) return
                val app = context.applicationContext
                for (port in listOf(8765, 8766, 8767, 8768, 8770)) {
                    val candidate = ListWebServer(app, port)
                    if (candidate.start()) {
                        instance = candidate
                        return
                    }
                }
            }
        }

        fun stop() {
            synchronized(this) {
                instance?.stop()
                instance = null
            }
        }

        fun address(context: Context): String? {
            val server = instance ?: return null
            val host = localIpv4() ?: return null
            return "http://$host:${server.port}"
        }

        private fun localIpv4(): String? {
            val found = mutableListOf<Pair<String, String>>()
            try {
                for (nif in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                    if (!nif.isUp || nif.isLoopback) continue
                    for (address in Collections.list(nif.inetAddresses)) {
                        if (address is Inet4Address && !address.isLoopbackAddress &&
                            address.isSiteLocalAddress) {
                            address.hostAddress?.let { found.add((nif.name ?: "") to it) }
                        }
                    }
                }
            } catch (_: Exception) { }
            return (found.firstOrNull { it.first.startsWith("wlan") } ?: found.firstOrNull())?.second
        }
    }
}
