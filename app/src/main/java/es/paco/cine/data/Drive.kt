package es.paco.cine.data

import android.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec

/**
 * Google Drive como fuente extra (además del disco).
 *
 * Acceso con una "cuenta de servicio" de Google: cada persona comparte su carpeta de Drive con el
 * correo de esa cuenta y KITTV ve todas las carpetas compartidas con ella (varias cuentas a la vez).
 * También se pueden poner enlaces de carpetas concretas.
 *
 * Los archivos se guardan en la biblioteca con rutas "gdrive/<carpeta>/.../archivo.mkv";
 * el id de Drive de cada ruta está en [Library.driveIds].
 */
object Drive {
    const val PREFIX = "gdrive/"
    /** Solo se cambia en las pruebas. */
    @Volatile internal var google = "https://www.googleapis.com"
    private val API get() = "$google/drive/v3"
    private val json = Json { ignoreUnknownKeys = true }

    fun isDrive(path: String) = path.startsWith(PREFIX)

    /** Id de Drive de una ruta de la biblioteca. */
    @Volatile var ids: Map<String, String> = emptyMap()

    fun enabled(c: ServerConfig) = c.driveSaJson.isNotBlank()

    /** Correo de la cuenta de servicio (para que Paco comparta las carpetas con él). */
    fun serviceEmail(c: ServerConfig): String? = runCatching {
        json.parseToJsonElement(c.driveSaJson).jsonObject["client_email"]!!.jsonPrimitive.content
    }.getOrNull()

    // ---------- Acceso (token de la cuenta de servicio) ----------

    private class Token(val text: String, val exp: Long, val key: String)
    private val tokens = mutableMapOf<Boolean, Token>()

    /** Permiso para leer; con [write], también para cambiar los archivos en los que la cuenta es editora. */
    @Synchronized
    fun accessToken(c: ServerConfig, write: Boolean = false): String {
        val now = System.currentTimeMillis() / 1000
        tokens[write]?.let { if (it.key == c.driveSaJson && now < it.exp - 120) return it.text }
        val sa = json.parseToJsonElement(c.driveSaJson).jsonObject
        val email = sa["client_email"]!!.jsonPrimitive.content
        val pem = sa["private_key"]!!.jsonPrimitive.content
        val tokenUri = sa["token_uri"]?.jsonPrimitive?.content ?: "https://oauth2.googleapis.com/token"
        fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        val header = b64("""{"alg":"RS256","typ":"JWT"}""".toByteArray())
        val claims = b64(
            """{"iss":"$email","scope":"https://www.googleapis.com/auth/drive${if (write) "" else ".readonly"}","aud":"$tokenUri","iat":$now,"exp":${now + 3600}}""".toByteArray(),
        )
        val keyBytes = Base64.decode(
            pem.replace("-----BEGIN PRIVATE KEY-----", "").replace("-----END PRIVATE KEY-----", "").replace("\\s".toRegex(), ""),
            Base64.DEFAULT,
        )
        val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyBytes))
        val sig = Signature.getInstance("SHA256withRSA").run {
            initSign(key); update("$header.$claims".toByteArray()); sign()
        }
        val jwt = "$header.$claims.${b64(sig)}"
        val conn = URL(tokenUri).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.outputStream.use {
            it.write(("grant_type=" + enc("urn:ietf:params:oauth:grant-type:jwt-bearer") + "&assertion=" + jwt).toByteArray())
        }
        val body = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream).bufferedReader().use { it.readText() }
        if (conn.responseCode !in 200..299) error("Google no acepta la clave de Drive (${conn.responseCode})")
        val o = json.parseToJsonElement(body).jsonObject
        val t = Token(o["access_token"]!!.jsonPrimitive.content, now + (o["expires_in"]?.jsonPrimitive?.content?.toLongOrNull() ?: 3600), c.driveSaJson)
        tokens[write] = t
        return t.text
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun get(c: ServerConfig, url: String): JsonObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("Authorization", "Bearer " + accessToken(c))
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream).bufferedReader().use { it.readText() }
        if (code !in 200..299) error("Drive respondió $code")
        return json.parseToJsonElement(body).jsonObject
    }

    private data class Item(val id: String, val name: String, val isFolder: Boolean, val size: Long, val modified: Long, val isDoc: Boolean = false)

    private fun list(c: ServerConfig, q: String): List<Item> {
        val out = mutableListOf<Item>()
        var page: String? = null
        do {
            val url = "$API/files?q=${enc(q)}&pageSize=1000&supportsAllDrives=true&includeItemsFromAllDrives=true" +
                "&fields=${enc("nextPageToken,files(id,name,mimeType,size,modifiedTime,shortcutDetails)")}" +
                (page?.let { "&pageToken=" + enc(it) } ?: "")
            val o = get(c, url)
            o["files"]?.jsonArray?.forEach { e ->
                val f = e.jsonObject
                var id = f["id"]!!.jsonPrimitive.content
                var mime = f["mimeType"]?.jsonPrimitive?.content.orEmpty()
                // Accesos directos: seguir al destino.
                f["shortcutDetails"]?.jsonObject?.let { s ->
                    id = s["targetId"]?.jsonPrimitive?.content ?: id
                    mime = s["targetMimeType"]?.jsonPrimitive?.content ?: mime
                }
                out += Item(
                    id = id,
                    name = f["name"]!!.jsonPrimitive.content,
                    isFolder = mime == "application/vnd.google-apps.folder",
                    isDoc = mime == "application/vnd.google-apps.document",
                    size = f["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0,
                    modified = runCatching { java.time.Instant.parse(f["modifiedTime"]!!.jsonPrimitive.content).toEpochMilli() }.getOrDefault(0),
                )
            }
            page = o["nextPageToken"]?.jsonPrimitive?.content
        } while (page != null)
        return out
    }

    // ---------- Buzón de torrents ----------

    private fun entry(i: Item) = DriveInbox.Entry(i.id, i.name, i.isFolder, i.isDoc, i.size, i.modified)

    /** Carpetas compartidas con KITTV, más las puestas por enlace. */
    fun sharedFolders(c: ServerConfig): List<DriveInbox.Entry> {
        val shared = list(c, "sharedWithMe = true and mimeType = 'application/vnd.google-apps.folder' and trashed = false").map(::entry)
        val extra = c.driveFolders.mapNotNull { folderId(it) }.filter { id -> shared.none { it.id == id } }.mapNotNull { id ->
            runCatching { get(c, "$API/files/$id?fields=name&supportsAllDrives=true")["name"]!!.jsonPrimitive.content }.getOrNull()?.let { DriveInbox.Entry(id, it, true, false, 0, 0) }
        }
        return shared + extra
    }

    fun children(c: ServerConfig, folder: String): List<DriveInbox.Entry> = list(c, "'$folder' in parents and trashed = false").map(::entry)

    /** Contenido de un archivo pequeño; de un documento de Google, su texto. */
    fun read(c: ServerConfig, e: DriveInbox.Entry): ByteArray {
        val conn = URL("$API/files/${e.id}" + if (e.doc) "/export?mimeType=text/plain" else "?alt=media&supportsAllDrives=true").openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("Authorization", "Bearer " + accessToken(c))
        val code = conn.responseCode
        if (code == 401 || code == 429 || code >= 500) throw java.io.IOException("Drive respondió $code")
        if (code !in 200..299) error("Drive no deja leerlo ($code)")
        return conn.inputStream.use { it.readBytes() }
    }

    class Info(val name: String, val mime: String, val md5: String, val canEdit: Boolean)

    /** Datos de un archivo, o null si la cuenta no puede verlo. */
    fun info(c: ServerConfig, id: String): Info? {
        val conn = URL("$API/files/$id?fields=${enc("name,mimeType,md5Checksum,capabilities(canEdit)")}&supportsAllDrives=true").openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("Authorization", "Bearer " + accessToken(c, write = true))
        val code = conn.responseCode
        if (code == 403 || code == 404) return null
        if (code !in 200..299) throw java.io.IOException("Drive respondió $code")
        val o = json.parseToJsonElement(conn.inputStream.bufferedReader().use { it.readText() }).jsonObject
        fun s(k: String) = o[k]?.jsonPrimitive?.content.orEmpty()
        return Info(s("name"), s("mimeType"), s("md5Checksum"), o["capabilities"]?.jsonObject?.get("canEdit")?.jsonPrimitive?.content == "true")
    }

    /** Cambia el contenido de un archivo que ya existe. Devuelve el MD5 de lo que ha quedado guardado. */
    fun replace(c: ServerConfig, id: String, data: ByteArray, mime: String): String {
        val conn = URL("$google/upload/drive/v3/files/$id?uploadType=media&fields=md5Checksum&supportsAllDrives=true").openConnection() as HttpURLConnection
        // Fuera de Android, Java no conoce PATCH.
        try { conn.requestMethod = "PATCH" } catch (e: java.net.ProtocolException) { conn.requestMethod = "POST"; conn.setRequestProperty("X-HTTP-Method-Override", "PATCH") }
        conn.doOutput = true
        conn.connectTimeout = 15_000
        conn.readTimeout = 120_000
        conn.setFixedLengthStreamingMode(data.size)
        conn.setRequestProperty("Authorization", "Bearer " + accessToken(c, write = true))
        conn.setRequestProperty("Content-Type", mime)
        conn.outputStream.use { it.write(data) }
        val code = conn.responseCode
        if (code !in 200..299) throw java.io.IOException("Drive respondió $code")
        return json.parseToJsonElement(conn.inputStream.bufferedReader().use { it.readText() }).jsonObject["md5Checksum"]?.jsonPrimitive?.content.orEmpty()
    }

    /** Cómo se apunta una foto ("disco:ruta" o "drive:id"): las del Álbum que están en Drive, por su id. */
    fun photoKey(key: String): String = if (key.startsWith("disco:")) ids[key.substringAfter(':')]?.let { "drive:$it" } ?: key else key

    /** Id de carpeta a partir de un enlace de Drive (o el id tal cual). */
    fun folderId(link: String): String? {
        val t = link.trim()
        if (t.isBlank()) return null
        Regex("/folders/([\\w-]{10,})").find(t)?.let { return it.groupValues[1] }
        Regex("[?&]id=([\\w-]{10,})").find(t)?.let { return it.groupValues[1] }
        return t.takeIf { Regex("^[\\w-]{10,}$").matches(it) }
    }

    /** Carpeta raíz compartida: si se llama como una sección (Películas, Series, Álbum…) se respeta. */
    private fun keepsRootName(name: String): Boolean {
        val n = NameParser.normalize(name)
        return n in setOf("peliculas", "pelis", "movies", "cine", "series", "series tv", "album", "albumes", "fotos")
    }

    /** Recorre todas las carpetas de Drive. Devuelve los archivos y el mapa ruta → id. */
    fun scan(c: ServerConfig, onProgress: (String) -> Unit): Pair<List<FoundFile>, Map<String, String>> {
        val roots = linkedMapOf<String, String>() // id -> nombre
        list(c, "sharedWithMe = true and mimeType = 'application/vnd.google-apps.folder' and trashed = false")
            .forEach { roots[it.id] = it.name }
        for (link in c.driveFolders) {
            val id = folderId(link) ?: continue
            if (id in roots) continue
            val name = runCatching { get(c, "$API/files/$id?fields=name&supportsAllDrives=true")["name"]!!.jsonPrimitive.content }.getOrNull() ?: continue
            roots[id] = name
        }
        val files = mutableListOf<FoundFile>()
        val ids = mutableMapOf<String, String>()
        val usedNames = mutableSetOf<String>()
        for ((id, rawName) in roots) {
            var name = rawName.replace('/', '-')
            var n = 2
            while (!usedNames.add(name)) name = "${rawName.replace('/', '-')} (${n++})"
            walk(c, id, listOf(name), keepsRootName(rawName), 0, files, ids, onProgress)
        }
        return files to ids
    }

    private fun walk(
        c: ServerConfig, folderId: String, segs: List<String>, keepRoot: Boolean, depth: Int,
        out: MutableList<FoundFile>, ids: MutableMap<String, String>, onProgress: (String) -> Unit,
    ) {
        if (depth > 8) return
        onProgress("Drive: " + segs.joinToString("/"))
        val children = runCatching { list(c, "'$folderId' in parents and trashed = false") }.getOrDefault(emptyList())
        for (f in children) {
            val name = f.name.replace('/', '-')
            if (name.startsWith(".")) continue
            if (f.isFolder) {
                walk(c, f.id, segs + name, keepRoot, depth + 1, out, ids, onProgress)
            } else if (NameParser.isVideo(name) || NameParser.isSub(name) || NameParser.isImage(name)) {
                val path = PREFIX + (segs + name).joinToString("/")
                ids[path] = f.id
                out += FoundFile(
                    path = path,
                    // Igual que en el disco: la carpeta compartida hace de "recurso compartido" y no cuenta,
                    // salvo que ella misma sea Películas, Series o Álbum.
                    segments = (if (keepRoot) segs else segs.drop(1)) + name,
                    size = f.size,
                    modified = f.modified,
                )
            }
        }
    }

    /** Abre un archivo de Drive (fotos). */
    fun open(c: ServerConfig, path: String): InputStream {
        val id = ids[path] ?: error("No está en Drive")
        val conn = URL("$API/files/$id?alt=media&supportsAllDrives=true").openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("Authorization", "Bearer " + accessToken(c))
        if (conn.responseCode !in 200..299) error("Drive respondió ${conn.responseCode}")
        return conn.inputStream
    }

    // ---------- Proxy local para el reproductor ----------
    // libVLC no puede mandar la cabecera de autorización, así que lee de 127.0.0.1 y aquí se añade.

    @Volatile private var server: ServerSocket? = null
    @Volatile private var config: () -> ServerConfig = { ServerConfig() }

    /** URL local que libVLC (o el lector de miniaturas) puede abrir para una ruta de Drive. */
    fun url(c: () -> ServerConfig, path: String): String? {
        val id = ids[path] ?: return null
        config = c
        val s = ensureServer() ?: return null
        return "http://127.0.0.1:${s.localPort}/f/$id/" + android.net.Uri.encode(path.substringAfterLast('/'))
    }

    @Synchronized
    private fun ensureServer(): ServerSocket? {
        server?.let { if (!it.isClosed) return it }
        val s = runCatching { ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")) }.getOrNull() ?: return null
        server = s
        Thread {
            while (!s.isClosed) {
                val client = runCatching { s.accept() }.getOrNull() ?: break
                Thread { runCatching { proxy(client) }; runCatching { client.close() } }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
        return s
    }

    private fun proxy(client: Socket) {
        client.soTimeout = 60_000
        val input = client.getInputStream()
        val sb = StringBuilder()
        while (!sb.endsWith("\r\n\r\n") && sb.length < 16_000) {
            val b = input.read()
            if (b < 0) return
            sb.append(b.toChar())
        }
        val head = sb.toString()
        val first = head.lineSequence().first()
        val method = first.substringBefore(' ')
        val id = Regex("^\\w+ /f/([\\w-]+)").find(first)?.groupValues?.get(1)
        val out = client.getOutputStream()
        if (id == null) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); return
        }
        val range = Regex("(?im)^range:\\s*(.+)$").find(head)?.groupValues?.get(1)?.trim()
        val conn = URL("$API/files/$id?alt=media&supportsAllDrives=true&acknowledgeAbuse=true").openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 60_000
        conn.setRequestProperty("Authorization", "Bearer " + accessToken(config()))
        if (range != null) conn.setRequestProperty("Range", range)
        val code = conn.responseCode
        val status = when (code) { 200 -> "200 OK"; 206 -> "206 Partial Content"; 416 -> "416 Range Not Satisfiable"; else -> "$code Error" }
        val headers = StringBuilder("HTTP/1.1 $status\r\nAccept-Ranges: bytes\r\nConnection: close\r\n")
        conn.getHeaderField("Content-Type")?.let { headers.append("Content-Type: $it\r\n") }
        conn.getHeaderField("Content-Length")?.let { headers.append("Content-Length: $it\r\n") }
        conn.getHeaderField("Content-Range")?.let { headers.append("Content-Range: $it\r\n") }
        headers.append("\r\n")
        out.write(headers.toString().toByteArray())
        if (method == "HEAD") { conn.disconnect(); return }
        val body = if (code in 200..299) conn.inputStream else conn.errorStream
        body?.use { src ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = src.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
        }
        out.flush()
    }
}
