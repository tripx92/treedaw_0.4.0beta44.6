package com.minidaw.app

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import javax.swing.SwingUtilities

/**
 * Локальный сервер (127.0.0.1) для HTML-курса и справочника Strudel: страницы открываются в системном браузере, а вместо Android-моста
 * (JavascriptInterface) в страницу внедряется window.Android -> fetch на /api/goTab и /api/tryCode. Порт фиксирован (47831),
 * чтобы localStorage с прогрессом курса сохранялся между запусками.
 */
object LocalWeb {
    private var server: HttpServer? = null
    var port = 0; private set
    @Volatile var onGo: ((String) -> Unit)? = null
    @Volatile var onTry: ((String) -> Unit)? = null

    private const val BRIDGE = "<script>window.Android={goTab:function(n){fetch('/api/goTab?name='+encodeURIComponent(n))},tryCode:function(c){fetch('/api/tryCode',{method:'POST',body:c})}};</script>"

    @Synchronized fun start(): Int {
        server?.let { return port }
        val s = runCatching { HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 47831), 0) }.getOrElse { HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0) }
        s.createContext("/api/goTab") { ex -> val n = query(ex, "name"); if (n.isNotBlank()) SwingUtilities.invokeLater { onGo?.invoke(n) }; reply(ex, 200, "text/plain", "ok".toByteArray()) }
        s.createContext("/api/tryCode") { ex -> val c = ex.requestBody.readBytes().toString(Charsets.UTF_8); if (c.isNotBlank()) SwingUtilities.invokeLater { onTry?.invoke(c) }; reply(ex, 200, "text/plain", "ok".toByteArray()) }
        s.createContext("/") { ex ->
            val name = ex.requestURI.path.trimStart('/').ifEmpty { "learn_treedaw_en.html" }
            val bytes = if (name.contains("..")) null else LocalWeb::class.java.classLoader.getResourceAsStream(name)?.use { it.readBytes() }
            if (bytes == null) reply(ex, 404, "text/plain", "not found".toByteArray())
            else if (name.endsWith(".html")) reply(ex, 200, "text/html; charset=utf-8", String(bytes, Charsets.UTF_8).let { h -> val i = h.indexOf("<head>"); if (i >= 0) h.substring(0, i + 6) + BRIDGE + h.substring(i + 6) else BRIDGE + h }.toByteArray())
            else reply(ex, 200, "application/octet-stream", bytes)
        }
        s.executor = java.util.concurrent.Executors.newCachedThreadPool { r -> Thread(r, "treedaw-web").apply { isDaemon = true } }
        s.start(); server = s; port = s.address.port; return port
    }
    private fun query(ex: HttpExchange, key: String): String = (ex.requestURI.rawQuery ?: "").split('&').firstOrNull { it.startsWith("$key=") }?.substringAfter('=')?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: ""
    private fun reply(ex: HttpExchange, code: Int, type: String, body: ByteArray) {
        ex.responseHeaders.add("Content-Type", type); ex.sendResponseHeaders(code, body.size.toLong()); ex.responseBody.use { it.write(body) }
    }

    fun open(page: String) {
        val url = "http://127.0.0.1:${start()}/$page"
        runCatching {
            if (java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) java.awt.Desktop.getDesktop().browse(URI(url))
            else ProcessBuilder(if (System.getProperty("os.name").lowercase().contains("mac")) "open" else "xdg-open", url).start()
        }
    }
}
