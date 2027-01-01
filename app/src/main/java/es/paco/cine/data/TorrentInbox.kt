package es.paco.cine.data

import java.net.ServerSocket
import java.net.Socket

/**
 * Buzón de torrents: recibe los que manda la extensión de Chrome mientras KITTV esté abierto.
 *
 * También recibe los datos del panel del salvapantallas (/panel) que manda un atajo del iPhone.
 * Solo acepta eso y solo con el código de esta tele en la cabecera X-KITTV. Una página web cualquiera
 * no puede usarlo: el navegador le pide permiso antes de mandar esa cabecera y aquí no se le da.
 */
class TorrentInbox(private val code: () -> String, private val onAdd: (ByteArray) -> String, private val onPanel: (String) -> String, val port: Int = 8081) {
    @Volatile private var server: ServerSocket? = null

    fun start() {
        if (server != null) return
        val s = runCatching { ServerSocket(port) }.getOrNull() ?: return
        server = s
        Thread {
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                runCatching { handle(c) }
                runCatching { c.close() }
            }
        }.apply { isDaemon = true }.start()
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
    }

    private fun handle(c: Socket) {
        c.soTimeout = 10_000
        val input = c.getInputStream().buffered()
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n") && head.length < 16_000) {
            val b = input.read()
            if (b < 0) return
            head.append(b.toChar())
        }
        val lines = head.lines()
        fun header(name: String) = lines.firstOrNull { it.startsWith("$name:", true) }?.substringAfter(':')?.trim().orEmpty()
        val length = header("content-length").toIntOrNull() ?: 0
        val panel = lines[0].startsWith("POST /panel")
        val r = when {
            !lines[0].startsWith("POST ") -> "404 Not Found" to ""
            code().isBlank() || header("x-kittv") != code() -> {
                // De uno en uno y despacio: no se puede ir probando códigos.
                Thread.sleep(1000)
                "403 Forbidden" to "Ese no es el código de esta tele"
            }
            lines[0].startsWith("POST /ping") -> "200 OK" to "KITTV"
            !lines[0].startsWith("POST /add") && !panel -> "404 Not Found" to ""
            length !in 1..(if (panel) 200_000 else 10_000_000) -> "400 Bad Request" to if (panel) "No ha llegado ningún dato" else "El torrent está vacío o es demasiado grande"
            else -> {
                val body = ByteArray(length)
                var read = 0
                while (read < length) {
                    val n = input.read(body, read, length - read)
                    if (n < 0) return
                    read += n
                }
                runCatching { if (panel) onPanel(String(body, Charsets.UTF_8)) else onAdd(body) }.fold({ "200 OK" to it }, { "400 Bad Request" to (it.message ?: "No se ha podido añadir") })
            }
        }
        val b = r.second.toByteArray()
        c.getOutputStream().apply {
            write("HTTP/1.1 ${r.first}\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(b)
            flush()
        }
    }
}
