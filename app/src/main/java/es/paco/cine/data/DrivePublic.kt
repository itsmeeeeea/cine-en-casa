package es.paco.cine.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lee una carpeta de Google Drive compartida con «Cualquier persona con el enlace», sin cuenta ni claves.
 *
 * Usa la vista de carpeta incrustable de Drive, que es una página sencilla con la lista de archivos (la misma
 * que usa gdown). No dice el tamaño ni la fecha.
 */
class DrivePublic(private val drive: String = "https://drive.google.com", private val docs: String = "https://docs.google.com") {
    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 25_000
        setRequestProperty("User-Agent", "Mozilla/5.0 (KITTV)")
    }

    private fun get(url: String): ByteArray {
        val c = open(url)
        try {
            val code = c.responseCode
            if (code == 429 || code >= 500) throw IOException("Drive respondió $code")
            // Sin permiso, Drive manda a iniciar sesión.
            if (code in setOf(401, 403, 404) || c.url.host == "accounts.google.com") throw DriveInbox.NotShared()
            if (code != 200) throw IOException("Drive respondió $code")
            return c.inputStream.use { i ->
                val out = java.io.ByteArrayOutputStream()
                val b = ByteArray(32 * 1024)
                while (true) { val n = i.read(b); if (n < 0) break; out.write(b, 0, n); if (out.size() > 12_000_000) error("es demasiado grande") }
                out.toByteArray()
            }
        } finally { c.disconnect() }
    }

    /** Nombre de la carpeta y lo que contiene. */
    fun folder(id: String): Pair<String, List<DriveInbox.Entry>> = parse(String(get("$drive/embeddedfolderview?id=$id"), Charsets.UTF_8))

    fun read(e: DriveInbox.Entry): ByteArray {
        if (e.doc) return get("$docs/document/d/${e.id}/export?format=txt")
        val b = get("$drive/uc?export=download&id=${e.id}")
        // Una página en vez del archivo: Drive pide algo antes de darlo.
        if (e.name.endsWith(".torrent", true) && b.firstOrNull() == '<'.code.toByte()) throw DriveInbox.NotShared()
        return b
    }

    companion object {
        private fun text(html: String) = html.replace(Regex("(?s)<[^>]*>"), "").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
            .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) } ?: "" }.replace("&amp;", "&").trim()

        fun parse(html: String): Pair<String, List<DriveInbox.Entry>> {
            val title = Regex("(?is)<title>(.*?)</title>").find(html)?.let { text(it.groupValues[1]) } ?: error("Google ha cambiado su página y KITTV no la entiende")
            val list = Regex("(?is)<a\\b[^>]*?href=\"([^\"]+)\"[^>]*>(.*?)</a>").findAll(html).mapNotNull { m ->
                val href = m.groupValues[1].replace("&amp;", "&")
                val name = text(m.groupValues[2])
                fun id(re: String) = Regex(re).find(href)?.groupValues?.get(1)
                id("/drive/(?:u/\\d+/)?folders/([\\w-]{10,})")?.let { return@mapNotNull DriveInbox.Entry(it, name, true, false, 0, 0) }
                id("docs\\.google\\.com/document/d/([\\w-]{10,})")?.let { return@mapNotNull DriveInbox.Entry(it, name, false, true, 0, 0) }
                id("/file/d/([\\w-]{10,})")?.let { return@mapNotNull DriveInbox.Entry(it, name, false, false, 0, 0) }
            }.distinctBy { it.id }.toList()
            return title to list
        }
    }
}
