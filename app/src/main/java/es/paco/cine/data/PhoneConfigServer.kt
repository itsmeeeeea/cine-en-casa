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
    /** Torrents mandados desde el móvil: (.torrent o magnet, "movies"/"series"/null, descargarlo ya) → texto de respuesta. */
    @Volatile var onTorrent: ((ByteArray, String?, Boolean) -> String)? = null
    /** Código para la extensión de Chrome («192.168.1.40/12345678»). */
    @Volatile var extensionCode: (() -> String?)? = null
    /** Comprueba el enlace del calendario recién guardado: (¿funciona?, texto para el móvil). */
    @Volatile var onCalendar: (() -> Pair<Boolean, String>)? = null
    @Volatile var onDrive: ((String) -> String)? = null
    /** Carpeta de Drive con las fotos de la portada (skin Reloj gigante). */
    @Volatile var onPhotos: ((String) -> String)? = null
    /** Datos del panel del salvapantallas, en JSON (ver Panel.receive). */
    @Volatile var onPanel: ((String) -> String)? = null
    /** Búsqueda escrita en el móvil, y dirección de una fuente nueva. */
    @Volatile var onSearch: ((String) -> String)? = null
    @Volatile var onSource: ((String) -> String)? = null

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
        if (requestLine.substringAfter(' ').let { it.startsWith("/torrent") || it.startsWith("/fotos") || it.startsWith("/panel") }) { torrent(socket, input, requestLine, length); return }
        var saved = false
        var calendar: Pair<Boolean, String>? = null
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
            val before = current().icalUrl
            onSave(form)
            if (current().icalUrl.let { it.isNotBlank() && it != before }) calendar = onCalendar?.invoke()
            saved = true
        }
        val html = page(current(), saved, calendar).toByteArray(Charsets.UTF_8)
        val out = socket.getOutputStream()
        out.write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${html.size}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(html)
        out.flush()
    }

    private fun respond(socket: Socket, code: String, type: String, text: String) {
        val b = text.toByteArray(Charsets.UTF_8)
        val out = socket.getOutputStream()
        out.write("HTTP/1.1 $code\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(b)
        out.flush()
    }

    /** /torrent: página para pegar un magnet o subir un .torrent; los envíos llegan en crudo. */
    private fun torrent(socket: Socket, input: java.io.InputStream, requestLine: String, length: Int) {
        if (!requestLine.startsWith("POST")) { respond(socket, "200 OK", "text/html", requestLine.substringAfter(' ').let { if (it.startsWith("/fotos")) photosPage(current()) else if (it.startsWith("/panel")) panelPage(current()) else torrentPage() }); return }
        val target = requestLine.split(' ')[1]
        val dest = Regex("dest=(movies|series)").find(target)?.groupValues?.get(1)
        val r = runCatching {
            require(length in 1..10_000_000) { "El archivo está vacío o es demasiado grande" }
            val body = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(body, read, length - read)
                if (n < 0) error("El envío se ha cortado")
                read += n
            }
            val text by lazy { String(body, Charsets.UTF_8).trim() }
            when {
                target.startsWith("/torrent/search") -> onSearch!!(text.take(200))
                target.startsWith("/panel") -> onPanel!!(text)
                target.startsWith("/fotos") -> onPhotos!!(text)
                target.startsWith("/torrent/drive") -> onDrive!!(text)
                target.startsWith("/torrent/source") -> onSource!!(text)
                else -> {
                    require(!target.startsWith("/torrent/magnet") || text.startsWith("magnet:?", true)) { "Eso no es un enlace magnet" }
                    onTorrent!!(if (target.startsWith("/torrent/magnet")) text.toByteArray() else body, dest, "down=1" in target)
                }
            }
        }
        respond(socket, if (r.isSuccess) "200 OK" else "400 Bad Request", "text/plain", r.getOrElse { it.message ?: "No se ha podido añadir" })
    }

    /** /fotos: la carpeta de Drive con las fotos de la portada (skin Reloj gigante). */
    private fun photosPage(c: ServerConfig): String = """
<!doctype html><html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>KITTV · Fotos de la portada</title>
<style>body{font-family:system-ui,sans-serif;background:#000;color:#fff;margin:0;padding:20px;max-width:560px;line-height:1.45}
label{display:block;margin:20px 0 6px;color:#bbb;font-size:14px}input{width:100%;box-sizing:border-box;padding:12px;font-size:16px;border-radius:8px;border:1px solid #444;background:#111;color:#fff}
button{margin-top:12px;width:100%;padding:14px;font-size:17px;font-weight:600;border:0;border-radius:8px;background:#e50914;color:#fff}
#r{padding:12px;border-radius:8px;margin-top:20px;display:none}</style></head><body>
<h2>Fotos de la portada</h2>
${if (c.clockDrive.isBlank()) "" else "<p>✓ Carpeta conectada. Las fotos nuevas que subas aparecen solas.</p>"}
<ol><li>En Google Drive crea una carpeta para las fotos y compártela: «Compartir», «Acceso general», <b>«Cualquier persona con el enlace»</b>, como lector.</li><li>Pulsa «Copiar enlace» y pégalo aquí.</li></ol>
<label for="u">Enlace de la carpeta de Google Drive</label><input id="u" inputmode="url" autocapitalize="none" autocorrect="off" value="${esc(c.clockDrive)}">
<button onclick="send(document.getElementById('u').value.trim())">Conectar carpeta</button>
${if (c.clockDrive.isBlank()) "" else "<button style=\"background:#333\" onclick=\"send('quitar')\">Quitar carpeta</button>"}
<div id="r" role="status"></div>
<h3>Guardar en Drive las fotos que gires</h3>
${Drive.serviceEmail(c)?.let { "<p>Comparte también la carpeta con este correo, como <b>editor</b>: <b style=\"user-select:all;-webkit-user-select:all;overflow-wrap:anywhere\">${esc(it)}</b></p><p>Al girar una foto en la tele, la girada sustituye a la original. Drive guarda la anterior 30 días. Solo con fotos JPEG.</p>" } ?: "<p>Falta la cuenta de Google de KITTV: se pone en <a href=\"/#drive\" style=\"color:#9ad\">Ajustes, Google Drive</a>. Mientras, KITTV recuerda el giro, pero la foto de Drive no cambia.</p>"}
<p>Quedan mejor las fotos horizontales con cielo en la parte de arriba: el reloj se mete detrás del paisaje. Quien tenga el enlace puede ver las fotos, así que no pongas ahí las familiares.</p>
<script>
function say(t,ok){var r=document.getElementById('r');r.style.display='block';r.style.background=ok?'#1b5e20':'#7f1d1d';r.textContent=t}
function send(b){if(!b){say('Falta pegar el enlace',0);return}say('Un momento…',1);
fetch('/fotos',{method:'POST',body:b}).then(function(x){return x.text().then(function(t){say(t,x.ok)})}).catch(function(){say('KITTV no contesta. Deja abierta la pantalla de Ajustes en la tele y vuelve a pulsar.',0)})}
</script></body></html>
"""

    /** /panel: lo que enseña el salvapantallas con panel, y cómo mandarlo solo desde el iPhone. */
    private fun panelPage(c: ServerConfig): String {
        val box = extensionCode?.invoke().orEmpty()
        val url = "http://" + box.substringBefore('/') + ":8081/panel"
        fun area(id: String, label: String, l: List<String>, hint: String) =
            "<label for=\"$id\">$label</label><textarea id=\"$id\" rows=\"${(l.size + 1).coerceIn(4, 14)}\" placeholder=\"$hint\">${esc(l.joinToString("\n"))}</textarea>"
        fun goal(k: String, label: String) = "<label for=\"meta_$k\">$label</label><input id=\"meta_$k\" inputmode=\"numeric\" value=\"${Panel.target(c, k)}\">"
        fun send(what: String) = "<li>Añade <b>«Obtener contenido de URL»</b> con la dirección de arriba. En sus opciones: Método <b>POST</b>; en Cabeceras, <b>X-KITTV</b> con el código de arriba; Cuerpo <b>JSON</b>, $what</li>"
        return """
<!doctype html><html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>KITTV · Panel del día</title>
<style>body{font-family:system-ui,sans-serif;background:#000;color:#fff;margin:0;padding:20px;max-width:560px;line-height:1.45}
label{display:block;margin:20px 0 6px;color:#bbb;font-size:14px}textarea,input{width:100%;box-sizing:border-box;padding:12px;font:16px system-ui,sans-serif;border-radius:8px;border:1px solid #444;background:#111;color:#fff}
button{margin-top:20px;width:100%;padding:14px;font-size:17px;font-weight:600;border:0;border-radius:8px;background:#e50914;color:#fff}
#r{position:sticky;bottom:12px;padding:12px;border-radius:8px;margin-top:20px;display:none}h2{margin-top:32px}small{color:#aaa}code{user-select:all;-webkit-user-select:all;font-size:17px;overflow-wrap:anywhere}li{margin:8px 0}</style></head><body>
<h2>Panel del día</h2>
${area("compra", "Lista de la compra (una cosa por línea)", c.panelBuy, "Leche&#10;Pan")}
${area("fechas", "Cumpleaños y fechas señaladas (una por línea)", c.panelDates, "12/3 Ana&#10;25/6/1980 Luis")}
<small>Día/mes y el nombre. Con el año, dice cuántos cumple. Los cumpleaños de tu calendario salen solos.</small>
${area("objetivos", "Objetivos de ejercicio (uno por línea)", c.panelGoals, "Andar 30 minutos")}
<h2>Objetivos del Apple Watch</h2><small>Se ven cuando el iPhone manda los datos del día.</small>
${goal("pasos", "Pasos")}${goal("energia", "Energía en movimiento (kcal)")}${goal("minutos", "Minutos de ejercicio")}
<button onclick="save()">Guardar</button>
<div id="r" role="status"></div>
<h2>Que el iPhone lo mande solo</h2>
<p>Se hace una vez en la app Atajos. KITTV tiene que estar abierta en la tele cuando el iPhone lo mande, y el iPhone en esta wifi. Los nombres pueden cambiar un poco según la versión de iOS.</p>
<p>Dirección:<br><code>${esc(url)}</code></p><p>Código:<br><code>${esc(box.substringAfter('/', ""))}</code></p>
<h3>La compra, desde Recordatorios</h3>
<ol><li>En Atajos crea uno nuevo y añade <b>«Buscar recordatorios»</b>: Lista es tu lista de la compra, y Completado es No.</li>
${send("campo de texto <b>compra</b> con la variable Recordatorios.")}
<li>Pulsa ▶ para probarlo y acepta los permisos.</li>
<li>En Automatización crea una de <b>App</b>: Recordatorios, «Se cierra», «Ejecutar inmediatamente», y elige el atajo.</li></ol>
<h3>El ejercicio, desde Salud</h3>
<ol><li>Crea otro atajo con <b>«Buscar muestras de salud»</b>: Tipo <b>Pasos</b>, Fecha de inicio es hoy, y Fuente tu Apple Watch (si no, los pasos del móvil cuentan dos veces).</li>
<li>Añade <b>«Calcular estadísticas»</b>: Suma.</li>
<li>Repite los dos pasos con la energía activa y con los minutos de ejercicio, si los quieres ver.</li>
${send("un campo de texto para cada suma: <b>pasos</b>, <b>energia</b> y <b>minutos</b>.")}
<li>En Automatización crea una de <b>App</b> con una que abras a menudo, «Se abre», «Ejecutar inmediatamente». A una hora fija no vale: con el iPhone bloqueado, Salud no da los datos.</li></ol>
<script>
function say(t,ok){var r=document.getElementById('r');r.style.display='block';r.style.background=ok?'#1b5e20':'#7f1d1d';r.textContent=t}
function save(){var o={};['compra','fechas','objetivos','meta_pasos','meta_energia','meta_minutos'].forEach(function(k){o[k]=document.getElementById(k).value});say('Un momento…',1);
fetch('/panel',{method:'POST',body:JSON.stringify(o)}).then(function(x){return x.text().then(function(t){say(t,x.ok)})}).catch(function(){say('KITTV no contesta. Deja abierta la pantalla de Ajustes en la tele y vuelve a pulsar: lo que has escrito no se borra.',0)})}
</script></body></html>
"""
    }

    private fun torrentPage(): String = """
<!doctype html><html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>KITTV · Torrents</title>
<style>body{font-family:system-ui,sans-serif;background:#000;color:#fff;margin:0;padding:20px;max-width:560px}
label{display:block;margin:20px 0 6px;color:#bbb;font-size:14px}textarea,input,select{width:100%;box-sizing:border-box;padding:12px;font-size:16px;border-radius:8px;border:1px solid #444;background:#111;color:#fff}
button{margin-top:12px;width:100%;padding:14px;font-size:17px;font-weight:600;border:0;border-radius:8px;background:#e50914;color:#fff}
.c{display:flex;gap:10px;align-items:center;color:#fff;font-size:16px}.c input{width:22px;height:22px}
#caja{border:2px dashed #666;border-radius:12px;padding:22px 16px;text-align:center;color:#ddd;cursor:pointer}.sobre #caja{border-color:#fff;background:#222}
#l{padding:0;list-style:none}#l li{padding:8px 0;border-bottom:1px solid #222;overflow-wrap:anywhere;font-size:15px}#l small{display:block;color:#aaa}#l .no{color:#ff8a80}#l .si{color:#9ccc9c}
code{user-select:all;font-size:18px;color:#fff}
#r{position:sticky;bottom:12px;overflow-wrap:anywhere;padding:12px;border-radius:8px;margin-top:20px;display:none}small{color:#888}a{color:#9ad}</style></head><body>
<h2>Buscar torrents</h2>
<label for="q">Título (el cine clásico, mejor en inglés)</label><input id="q" type="search">
<button onclick="send('/torrent/search',val('q'),'q')">Buscar en la tele</button>
<h2>Añadir torrent</h2>
<label for="d">Guardar en</label><select id="d"><option value="">Que lo decida KITTV</option><option value="movies">Películas</option><option value="series">Series</option></select>
<label class="c"><input type="checkbox" id="down" checked> Empezar a descargarlos al añadirlos</label>
<label for="f">Archivos .torrent (puedes elegir varios)</label>
<label for="f" id="caja" style="margin:0">Pulsa para elegirlos<br>o arrástralos aquí desde el ordenador</label><input id="f" type="file" multiple style="position:absolute;opacity:0;width:1px;height:1px;padding:0" onchange="subir(this.files);this.value=''">
<label for="m">Enlaces magnet (uno por línea)</label><textarea id="m" rows="4" placeholder="magnet:?xt=..."></textarea>
<button onclick="magnets()">Añadir enlaces</button>
<ul id="l" aria-live="polite"></ul>
<h2 id="fuera">Mandar desde fuera de casa</h2>
${awaySection(current())}
<h2 id="fuente">Añadir una fuente</h2>
<label for="su">Pega la dirección de la web o de su canal RSS o Torznab</label><input id="su" inputmode="url" autocapitalize="none" autocorrect="off">
<button onclick="send('/torrent/source',val('su'),'su')">Añadir fuente</button>
${extensionCode?.invoke()?.let { "<h2 id=\"extension\">Extensión de Chrome</h2><p>Manda a KITTV cada torrent que descargues en Chrome, en un ordenador de esta red. <a href=\"https://github.com/itsmeeeeea/cine-en-casa/releases/latest/download/kittv-chrome.zip\">Descargar la extensión</a></p><p>Descomprímela, abre chrome://extensions, activa «Modo de desarrollador», pulsa «Cargar descomprimida» y elige la carpeta. Luego pulsa el icono de KITTV y pega este código:</p><p><code>${esc(it)}</code></p>" }.orEmpty()}
<div id="r" role="status"></div>
<p><small>Usa solo contenido libre o del que tengas derechos. Mientras se descarga, tu dirección IP es visible para quienes comparten el archivo.</small></p>
<script>
function say(t,ok){var r=document.getElementById('r');r.style.display='block';r.style.background=ok?'#1b5e20':'#7f1d1d';r.textContent=t}
function val(i){return document.getElementById(i).value.trim()}
function url(u){return u+'?dest='+document.getElementById('d').value+(document.getElementById('down').checked?'&down=1':'')}
var cola=[],yendo=false,bien=0,mal=0;
function poner(n,u,b){var li=document.createElement('li'),s=document.createElement('small');li.textContent=n;s.textContent='En espera';li.appendChild(s);document.getElementById('l').appendChild(li);cola.push({s:s,u:url(u),b:b,n:n})}
function seguir(){if(yendo)return;var c=cola.shift();if(!c){if(bien+mal>1)say('Añadidos '+bien+' de '+(bien+mal)+(mal?'. Mira en la lista los que han fallado.':''),!mal);bien=mal=0;return}
yendo=true;c.s.textContent='Enviando…';function fin(t,ok){c.s.textContent=t;c.s.className=ok?'si':'no';ok?bien++:mal++;yendo=false;seguir()}
fetch(c.u,{method:'POST',body:c.b}).then(function(x){return x.text().then(function(t){fin(t,x.ok)})}).catch(function(){fin('KITTV no contesta. Deja abierta la pantalla Torrents en la tele y vuelve a añadirlo.',0)})}
function subir(fs){var a=Array.prototype.slice.call(fs),t=a.filter(function(f){return /\.torrent$/i.test(f.name)||/bittorrent/i.test(f.type)});
if(!t.length&&a.length){say('Eso no son archivos .torrent',0);return}
document.getElementById('r').style.display='none';t.forEach(function(f){poner(f.name,'/torrent/file',f)});if(a.length>t.length)say('He dejado fuera '+(a.length-t.length)+' que no son .torrent',0);seguir()}
function magnets(){var v=val('m').split(/\s+(?=magnet:)/i).map(function(x){return x.trim()}).filter(Boolean);if(!v.length){say('Falta pegar algún enlace',0);return}
document.getElementById('r').style.display='none';v.forEach(function(x){var n=/[?&]dn=([^&]*)/.exec(x);try{n=n&&decodeURIComponent(n[1].replace(/\+/g,' '))}catch(e){n=''}poner(n||x.slice(0,60),'/torrent/magnet',x)});document.getElementById('m').value='';seguir()}
var de=document.documentElement;
['dragenter','dragover'].forEach(function(e){addEventListener(e,function(v){v.preventDefault();de.classList.add('sobre')})});
addEventListener('dragleave',function(v){if(!v.relatedTarget)de.classList.remove('sobre')});
addEventListener('drop',function(v){v.preventDefault();de.classList.remove('sobre');subir(v.dataTransfer.files)});
function send(u,b,i){if(!b){say('Falta escribir algo',0);return}
say('Un momento…',1);
fetch(u+'?dest='+document.getElementById('d').value,{method:'POST',body:b}).then(function(x){return x.text().then(function(t){say(t,x.ok);if(x.ok&&i&&i!='q')document.getElementById(i).value=''})}).catch(function(){say('KITTV no contesta. En la tele, abre KITTV y entra en Torrents (tiene que verse el código QR). Luego vuelve a pulsar aquí: lo que has escrito no se borra.',0)})}
</script></body></html>
"""

    private fun awaySection(c: ServerConfig): String {
        val steps = "<ol><li>En Google Drive crea una carpeta y compártela: «Compartir», «Acceso general», <b>«Cualquier persona con el enlace»</b>, como lector.</li>" +
            "<li>Pulsa «Copiar enlace» y pégalo aquí.</li></ol>"
        val use = "<p>Guarda en ella archivos .torrent desde donde estés. Para enlaces magnet, crea dentro un documento de Google y pégalos, uno por línea. KITTV los recoge al encender la tele. " +
            "Si dentro creas las carpetas Películas y Series, cada cosa irá a su sitio sin preguntarte.</p>"
        val mail = Drive.serviceEmail(c)?.let { "<p><small>También vale una carpeta llamada Torrents compartida con ${esc(it)}.</small></p>" }.orEmpty()
        return (if (c.driveBox.isBlank()) steps else "<p>✓ Carpeta conectada.</p>") +
            "<label for=\"dr\">Enlace de la carpeta de Google Drive</label><input id=\"dr\" inputmode=\"url\" autocapitalize=\"none\" autocorrect=\"off\" value=\"${esc(c.driveBox)}\">" +
            "<button onclick=\"send('/torrent/drive',val('dr'))\">Conectar carpeta</button>" +
            (if (c.driveBox.isBlank()) "" else "<button style=\"background:#333\" onclick=\"send('/torrent/drive','quitar','dr')\">Quitar carpeta</button>") + use + mail
    }

    private fun fixSection(): String {
        val t = fixTarget ?: return ""
        return "<h3>Corregir nombre</h3><small>Ahora en la tele: ${esc(t)}</small>" +
            "<label>Título correcto</label><input name=\"fixTitle\" value=\"${esc(t)}\">" +
            "<label>Año (opcional)</label><input name=\"fixYear\" inputmode=\"numeric\">" +
            "<button type=\"submit\">Corregir</button>"
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")

    private fun page(c: ServerConfig, saved: Boolean, calendar: Pair<Boolean, String>?): String = """
<!doctype html><html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>KITTV · Ajustes</title>
<style>body{font-family:system-ui,sans-serif;background:#000;color:#fff;margin:0;padding:20px;max-width:560px}
label{display:block;margin:16px 0 4px;color:#bbb;font-size:14px}input{width:100%;box-sizing:border-box;padding:12px;font-size:16px;border-radius:8px;border:1px solid #444;background:#111;color:#fff}
button{margin-top:20px;width:100%;padding:14px;font-size:17px;font-weight:600;border:0;border-radius:8px;background:#e50914;color:#fff}
.ok,.no{background:#1b5e20;padding:10px;border-radius:8px}.no{background:#7f1d1d}small{color:#888}</style></head><body>
<h2>KITTV · Ajustes</h2>
${if (saved) "<p class=ok>Guardado. Ya puedes volver a la tele.</p>" else ""}
${calendar?.let { (ok, t) -> "<p class=${if (ok) "ok" else "no"}>${esc(t)}</p>" }.orEmpty()}
<form method="post">
${fixSection()}
<h3>General</h3><label>Ciudad (vacío = Manzanares)</label><input name="city" value="${esc(c.city)}">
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
<h3>Torrents</h3><p><a href="/torrent#fuente" style="color:#9ad">Buscar torrents y añadir fuentes</a></p>
<h3 id="drive">Google Drive</h3>
${Drive.serviceEmail(c)?.let { "<p class=ok>Conectado. Comparte cada carpeta de Drive (como lector) con:<br><b style=\"user-select:all\">${esc(it)}</b></p>" } ?: "<small>Elige el archivo .json de la clave de la cuenta de servicio de Google.</small>"}
<label>Clave de la cuenta de servicio (.json)</label><input type="file" accept=".json,application/json" onchange="var r=new FileReader();r.onload=function(){document.getElementById('sa').value=r.result};r.readAsText(this.files[0])">
<textarea id="sa" name="driveSa" style="display:none"></textarea>
<label>Enlaces de carpetas extra (opcional, uno por línea)</label><textarea name="driveFolders" rows="3" style="width:100%;box-sizing:border-box;padding:12px;font-size:15px;border-radius:8px;border:1px solid #444;background:#111;color:#fff">${esc(c.driveFolders.joinToString("\n"))}</textarea>
<small>Las carpetas compartidas con la cuenta salen solas; aquí solo hace falta poner otras.</small>
<button type="submit">Guardar</button></form></body></html>
"""
}
