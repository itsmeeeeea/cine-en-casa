package es.paco.cine.data

import java.io.IOException

/**
 * Buzón para mandar torrents desde fuera de casa: una carpeta de Google Drive compartida con
 * KITTV (con el enlace, o con su cuenta de servicio). Se recogen los archivos .torrent y los enlaces (magnet o a un .torrent) escritos en
 * un documento de Google o en un .txt. Dentro puede haber carpetas «Películas» y «Series» para decidir el destino.
 *
 * KITTV solo puede leer en Drive, así que apunta lo ya recogido para no añadirlo dos veces.
 */
class DriveInbox(private val source: Source, private val torrents: () -> TorrentManager) {
    /** Un archivo o carpeta de Drive. */
    class Entry(val id: String, val name: String, val folder: Boolean, val doc: Boolean, val size: Long, val modified: Long)

    /** Drive no deja leerlo (todavía): no se da por recogido. */
    class NotShared : IllegalStateException("la carpeta no está compartida con «Cualquier persona con el enlace»")

    interface Source {
        val on: Boolean
        /** La carpeta elegida para esto, se llame como se llame. */
        fun box(): Entry?
        /** Otras carpetas compartidas con KITTV: vale la que se llame «Torrents». */
        fun roots(): List<Entry>
        fun list(folder: String): List<Entry>
        fun read(e: Entry): ByteArray
    }

    /** Última vez que se ha podido leer Drive, y lo último que ha fallado. */
    @Volatile var lastOk = 0L
        private set
    @Volatile var error: String? = null
        private set
    /** Carpetas «Torrents» encontradas la última vez. */
    @Volatile var folders = 0
        private set

    val on get() = source.on
    /** Archivos .torrent y documentos vistos la última vez. */
    @Volatile var seen = 0
        private set

    private fun named(e: Entry, vararg names: String) = e.folder && NameParser.normalize(e.name) in names

    /** Mira una vez. Devuelve los avisos de lo que ha añadido. */
    @Synchronized
    fun poll(): List<String> {
        if (!source.on) return emptyList()
        val said = mutableListOf<String>()
        try {
            val roots = source.roots()
            // «Torrents» compartida directamente, o dentro de otra carpeta compartida.
            val boxes = (listOfNotNull(source.box()) + roots.filter { named(it, "torrents", "torrent") } +
                roots.filterNot { named(it, "torrents", "torrent") }.flatMap { r -> source.list(r.id).filter { named(it, "torrents", "torrent") } }).distinctBy { it.id }
            folders = boxes.size
            seen = 0
            for (b in boxes) {
                val inside = source.list(b.id)
                collect(inside, null, said)
                inside.filter { named(it, "peliculas", "pelis", "movies") }.forEach { collect(source.list(it.id), "movies", said) }
                inside.filter { named(it, "series") }.forEach { collect(source.list(it.id), "series", said) }
            }
            error = null
            lastOk = System.currentTimeMillis()
        } catch (e: Exception) {
            error = if (e is IOException) "no se puede conectar" else e.message
        }
        return said
    }

    private fun collect(files: List<Entry>, role: String?, said: MutableList<String>) {
        val t = torrents()
        for (f in files) {
            if (f.folder) continue
            val name = f.name.lowercase()
            // Sin fecha no se sabe si un documento ha cambiado: se vuelve a leer y se añaden solo los enlaces nuevos.
            val dated = f.modified > 0
            val key = "${f.id}:${f.modified}"
            if (name.endsWith(".torrent") || f.doc || name.endsWith(".txt") || name.endsWith(".magnet")) seen++
            if (t.collected(key) && (dated || name.endsWith(".torrent"))) continue
            if (name.endsWith(".torrent")) {
                if (f.size <= 10_000_000) add(f.name, role, said) { source.read(f) }
                t.collect(key)
            } else if (f.doc || (name.endsWith(".txt") || name.endsWith(".magnet")) && f.size < 1_000_000) {
                var all = true
                val text = try { String(source.read(f), Charsets.UTF_8) } catch (e: IOException) { throw e } catch (e: NotShared) { throw e } catch (e: Exception) { if (!t.collected(key)) said += "${f.name}: ${e.message}"; t.collect(key); continue }
                for (l in links(text)) {
                    val id = "l:" + (Regex("(?i)btih:([a-z0-9]+)").find(l)?.groupValues?.get(1)?.lowercase() ?: l)
                    if (t.collected(id)) continue
                    if (l.startsWith("magnet:", true)) add("Enlace", role, said) { l.toByteArray() }
                    else {
                        // Si esa web no contesta ahora, se vuelve a probar la próxima vez.
                        val r = try { TorrentSearch.open(FoundTorrent("", "", "", TorrentSearch.archiveTorrent(l) ?: l)) } catch (e: IOException) { all = false; continue } catch (e: Exception) { null }
                        if (r != null) add("Enlace", role, said) { r.first?.toByteArray() ?: r.second!! }
                    }
                    t.collect(id)
                }
                if (all && dated) t.collect(key)
            }
        }
    }

    /** Un torrent estropeado se cuenta y no se repite; un fallo de red corta y se repite otra vez. */
    private fun add(name: String, role: String?, said: MutableList<String>, data: () -> ByteArray) {
        said += try { torrents().receive(data(), role, down = true).text } catch (e: IOException) { throw e } catch (e: NotShared) { throw e } catch (e: Exception) { "$name: ${e.message ?: "no se ha podido añadir"}" }
    }

    companion object {
        /** Enlaces de un texto: magnets, archivos .torrent y fichas de Internet Archive. */
        fun links(text: String): List<String> = Regex("(?i)(magnet:\\?|https?://)[^\\s<>\"]+").findAll(text).map { it.value }
            .filter { it.startsWith("magnet:", true) || Regex("(?i)\\.torrent([?#].*)?$").containsMatchIn(it) || TorrentSearch.archiveTorrent(it) != null }
            .distinct().toList()
    }

    // ---------- En marcha mientras KITTV esté vivo ----------

    private var thread: Thread? = null

    fun start(onAdded: (String) -> Unit) {
        if (thread?.isAlive == true) return
        thread = Thread({
            while (true) {
                val r = runCatching { poll() }.getOrDefault(emptyList())
                if (r.isNotEmpty()) onAdded(if (r.size == 1) "Desde Drive. ${r[0]}" else "Recogidos ${r.size} torrents de Drive")
                Thread.sleep(if (source.on) 60_000 else 10_000)
            }
        }, "drive-inbox").apply { isDaemon = true; start() }
    }
}
