package es.paco.cine.data

import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * Pequeña página web en el Fire Stick para escribir los ajustes largos (enlace del calendario,
 * contraseñas, clave de TMDB) desde el móvil, conectado a la misma wifi.
 */
class PhoneConfigServer(
    private val current: () -> ServerConfig,
    private val onSave: (Map<String, String>) -> Unit,
) {
    @Volatile private var server: ServerSocket? = null
    /** Si la tele está en "Corregir", el título que se está corrigiendo (sale arriba en la página). */
    @Volatile var fixTarget: String? = null
    val port = 8080

    fun address(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
    }.getOrNull()?.let { "http://$it:$port" }

    fun start() {
        if (server != null) return
        val s = runCatching { ServerSocket(port) }.getOrNull() ?: return
        server = s
        Thread {
            while (!s.isClosed) {
                val client = runCatching { s.accept() }.getOrNull() ?: break
                runCatching { handle(client) }
                runCatching { client.close() }
            }
        }.apply { isDaemon = true }.start()
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
    }

    private fun handle(socket: Socket) {
        socket.soTimeout = 10_000
        val input = socket.getInputStream().buffered()
        val headerBytes = StringBuilder()
        var last4 = ""
        while (true) {
            val b = input.read()
            if (b < 0) break
            headerBytes.append(b.toChar())
            last4 = (last4 + b.toChar()).takeLast(4)
            if (last4 == "\r\n\r\n" || headerBytes.length > 16_000) break
        }
        val header = headerBytes.toString()
        val requestLine = header.lineSequence().firstOrNull().orEmpty()
        val length = Regex("(?i)content-length:\\s*(\\d+)").find(header)?.groupValues?.get(1)?.toInt() ?: 0
        var saved = false
        if (requestLine.startsWith("POST") && length in 1..200_000) {
            val body = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(body, read, length - read)
                if (n < 0) break
                read += n
            }
            val form = String(body, 0, read, Charsets.UTF_8).split('&').mapNotNull {
                val k = it.substringBefore('=', "")
                if (k.isBlank()) null else URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
            }.toMap()
            onSave(form)
            saved = true
        }
        val html = page(current(), saved).toByteArray(Charsets.UTF_8)
        val out = socket.getOutputStream()
        out.write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${html.size}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(html)
        out.flush()
    }

    private fun fixSection(): String {
        val t = fixTarget ?: return ""
        return "<h3>Corregir nombre</h3><small>Ahora en la tele: ${esc(t)}</small>" +
            "<label>Título correcto</label><input name=\"fixTitle\" value=\"${esc(t)}\">" +
            "<label>Año (opcional)</label><input name=\"fixYear\" inputmode=\"numeric\">" +
            "<button type=\"submit\">Corregir</button>"
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")

    private fun page(c: ServerConfig, saved: Boolean): String = """
<!doctype html><html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>KITTV · Ajustes</title>
<style>body{font-family:system-ui,sans-serif;background:#000;color:#fff;margin:0;padding:20px;max-width:560px}
label{display:block;margin:16px 0 4px;color:#bbb;font-size:14px}input{width:100%;box-sizing:border-box;padding:12px;font-size:16px;border-radius:8px;border:1px solid #444;background:#111;color:#fff}
button{margin-top:20px;width:100%;padding:14px;font-size:17px;font-weight:600;border:0;border-radius:8px;background:#e50914;color:#fff}
.ok{background:#1b5e20;padding:10px;border-radius:8px}small{color:#888}</style></head><body>
<h2>KITTV · Ajustes</h2>
${if (saved) "<p class=ok>Guardado. Ya puedes volver a la tele.</p>" else ""}
<form method="post">
${fixSection()}
<h3>General</h3><label>Ciudad (vacío = automática por internet)</label><input name="city" value="${esc(c.city)}">
<label>Enlace privado del calendario (iCal / .ics)</label><input name="ical" value="${esc(c.icalUrl)}" placeholder="https://calendar.google.com/calendar/ical/.../basic.ics">
<small>Google Calendar: Configuración &gt; tu calendario &gt; Dirección secreta en formato iCal.</small>
<h3 id="camaras">Cámaras Tapo</h3><small>En la app Tapo: cámara &gt; Ajustes &gt; Ajustes avanzados &gt; Cuenta de la cámara.</small>
<label>Usuario de la "Cuenta de la cámara"</label><input name="camUser" value="${esc(c.camUser)}">
<label>Cámaras Tapo: contraseña (vacío = no cambiar)</label><input name="camPass" type="password">
<label>IP de las cámaras, separadas por comas</label><input name="cameras" value="${esc(c.cameras.joinToString(", "))}">
<h3>Subtítulos (OpenSubtitles)</h3><small>Tu cuenta de opensubtitles.com.</small>
<label>Usuario de OpenSubtitles</label><input name="osUser" value="${esc(c.osUser)}">
<label>Contraseña de OpenSubtitles (vacío = no cambiar)</label><input name="osPass" type="password">
<h3>Disco y carátulas</h3>
<label>Usuario del disco (vacío = invitado)</label><input name="user" value="${esc(c.user)}">
<label>Contraseña del disco (vacío = no cambiar)</label><input name="password" type="password">
<label>Clave de TMDB (carátulas)</label><input name="tmdb" value="${esc(c.tmdbKey)}">
<h3 id="drive">Google Drive</h3>
${Drive.serviceEmail(c)?.let { "<p class=ok>Conectado. Comparte cada carpeta de Drive (como lector) con:<br><b style=\"user-select:all\">${esc(it)}</b></p>" } ?: "<small>Elige el archivo .json de la clave de la cuenta de servicio de Google.</small>"}
<label>Clave de la cuenta de servicio (.json)</label><input type="file" accept=".json,application/json" onchange="var r=new FileReader();r.onload=function(){document.getElementById('sa').value=r.result};r.readAsText(this.files[0])">
<textarea id="sa" name="driveSa" style="display:none"></textarea>
<label>Enlaces de carpetas extra (opcional, uno por línea)</label><textarea name="driveFolders" rows="3" style="width:100%;box-sizing:border-box;padding:12px;font-size:15px;border-radius:8px;border:1px solid #444;background:#111;color:#fff">${esc(c.driveFolders.joinToString("\n"))}</textarea>
<small>Las carpetas compartidas con la cuenta salen solas; aquí solo hace falta poner otras.</small>
<button type="submit">Guardar</button></form></body></html>
"""
}
