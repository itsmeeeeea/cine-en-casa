package es.paco.cine.data

import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import java.io.File
import java.util.Properties

data class FoundFile(val path: String, val segments: List<String>, val size: Long, val modified: Long)

/** Lists folders and files of the router's shared disk (SMB1, SMB2 or SMB3). */
class SmbSource(private val config: ServerConfig) {

    private val context: CIFSContext by lazy { buildContext(config.user, config.password) }

    companion object {
        private fun safe(s: String) = NameParser.printable(s.replace(Regex("""[\\/:*?"<>|]"""), " ")).trim('.', ' ').ifBlank { "Vídeo" }

        /** Carpetas (dentro de la sección) y nombre sin extensión con que se guarda un vídeo de un torrent. */
        fun placeFor(inside: String, torrentName: String, videosInTorrent: Int, role: String, saveAs: String = ""): Pair<List<String>, String> {
            if (role != "series" && saveAs.isNotBlank()) return safe(saveAs).let { listOf(it) to it }
            val segs = inside.split('/')
            val original = safe(NameParser.baseName(segs.last()))
            if (role == "series") {
                val ep = NameParser.parseEpisode(segs)
                val seasonInName = Regex("""(?i)\b(?:temporada|season|temp|s)[ ._-]*(\d{1,2})\b""")
                val folderSeason = (segs.dropLast(1) + torrentName).firstNotNullOfOrNull { seasonInName.find(it)?.groupValues?.get(1)?.toIntOrNull() }
                val show = ep?.show ?: NameParser.clean(seasonInName.replace(NameParser.baseNameIfVideo(torrentName), " "))
                val season = ep?.season ?: NameParser.seasonEpisode(original, folderSeason).first
                return listOf(safe(show.ifBlank { torrentName }), "Temporada %02d".format(season)) to original
            }
            // Varias películas en un torrent: todas en su carpeta, con su nombre.
            if (videosInTorrent > 1) return listOf(safe(torrentName)) to original
            val info = NameParser.parseMovie(segs)
            val title = safe(info.title.ifBlank { original }) + (info.year?.let { " ($it)" } ?: "")
            return listOf(title) to title
        }

        private val HIDDEN_SHARES = setOf("IPC$", "print$", "ADMIN$")

        fun buildContext(user: String, password: String): CIFSContext {
            val p = Properties().apply {
                setProperty("jcifs.smb.client.minVersion", "SMB1")
                setProperty("jcifs.smb.client.maxVersion", "SMB311")
                setProperty("jcifs.resolveOrder", "DNS,BCAST")
                setProperty("jcifs.smb.client.responseTimeout", "20000")
                setProperty("jcifs.smb.client.soTimeout", "35000")
                setProperty("jcifs.smb.client.connTimeout", "8000")
                setProperty("jcifs.smb.client.ipcSigningEnforced", "false")
                setProperty("jcifs.smb.lmCompatibility", "3")
                setProperty("jcifs.smb.client.disablePlainTextPasswords", "false")
            }
            val base = BaseContext(PropertyConfiguration(p))
            return if (user.isBlank()) base.withGuestCrendentials()
            else base.withCredentials(NtlmPasswordAuthenticator("", user, password))
        }

        /** Returns the visible shares of a host, trying guest and anonymous access. */
        fun listShares(host: String, user: String, password: String): List<String> {
            val contexts = if (user.isNotBlank()) listOf(buildContext(user, password))
            else listOf(buildContext("", ""), BaseContext(PropertyConfiguration(Properties())).withAnonymousCredentials())
            var lastError: Exception? = null
            for (ctx in contexts) {
                try {
                    val shares = SmbFile("smb://$host/", ctx).listFiles()
                        .map { it.name.trimEnd('/') }
                        .filter { it !in HIDDEN_SHARES && !it.endsWith("$") }
                    if (shares.isNotEmpty()) return shares
                } catch (e: Exception) {
                    lastError = e
                }
            }
            if (lastError != null) throw lastError
            return emptyList()
        }
    }

    /** Subcarpetas de una carpeta del disco ("" = las carpetas compartidas). */
    fun listDirs(path: String): List<String> {
        if (path.isBlank()) return config.availableShares.ifEmpty { config.shares }
        return SmbFile("smb://${config.host}/${path.trimEnd('/')}/", context).listFiles()
            .filter { runCatching { it.isDirectory }.getOrDefault(false) }
            .map { it.name.trimEnd('/') }
            .filter { !it.startsWith(".") && !it.startsWith("$") && !it.equals("System Volume Information", true) }
            .sortedBy { NameParser.normalize(it) }
    }

    /** Carpetas de cada sección: las elegidas en Ajustes o, si no, las que se llaman así en el disco. */
    fun sectionDirs(): Map<String, List<String>> {
        val auto by lazy {
            val found = mutableMapOf<String, MutableList<String>>()
            for (share in config.shares) {
                val tops = runCatching { listDirs(share) }.getOrDefault(emptyList())
                for (t in tops) {
                    val n = NameParser.normalize(t)
                    val role = when {
                        n in setOf("peliculas", "pelis", "movies", "cine") -> "movies"
                        n in setOf("series", "series tv") -> "series"
                        n == "album" || n == "albumes" -> "album"
                        n == "torrent" || n == "torrents" -> "torrents"
                        else -> null
                    } ?: continue
                    found.getOrPut(role) { mutableListOf() } += "$share/$t"
                }
            }
            found
        }
        val torrents = config.torrentDirs.ifEmpty { auto["torrents"].orEmpty() }
        // La carpeta Torrents es solo para los .torrent: Películas y Series nunca están dentro.
        // (Si se ha elegido una carpeta compartida entera como Torrents, todo está dentro y no cuenta.)
        fun List<String>.outside() = filter { d -> torrents.none { t -> '/' in t && (d == t || d.startsWith("$t/")) } }
        return mapOf(
            "movies" to config.movieDirs.outside().ifEmpty { auto["movies"].orEmpty() },
            "series" to config.seriesDirs.outside().ifEmpty { auto["series"].orEmpty() },
            "album" to config.albumDirs.ifEmpty { auto["album"].orEmpty() },
            "torrents" to torrents,
        )
    }

    /**
     * Lee solo las carpetas de Películas, Series y Álbum (mucho más rápido que todo el disco).
     * A cada archivo se le pone delante el nombre "oficial" de su sección para que el resto
     * de la app lo clasifique igual que antes. Si no hay ninguna, se lee el disco entero.
     */
    fun scan(onProgress: (String) -> Unit): List<FoundFile> {
        val out = mutableListOf<FoundFile>()
        val dirs = sectionDirs() - "torrents"
        if (dirs.values.all { it.isEmpty() }) {
            for (share in config.shares) {
                walk(SmbFile("smb://${config.host}/$share/", context), listOf(share), 0, out, onProgress, dropFirst = 1)
            }
            return out
        }
        val canonical = mapOf("movies" to "Películas", "series" to "Series", "album" to "Álbum")
        for ((role, list) in dirs) for (dir in list.distinct()) {
            val segs = dir.trim('/').split('/')
            val before = out.size
            walk(SmbFile("smb://${config.host}/${segs.joinToString("/")}/", context), segs, 0, out, onProgress, dropFirst = segs.size)
            // Ruta real intacta; "segments" empieza por la sección.
            for (i in before until out.size) out[i] = out[i].copy(segments = listOf(canonical.getValue(role)) + out[i].segments)
        }
        return out
    }

    /**
     * Archivos .torrent de la carpeta Torrents (o la elegida en Ajustes), con sus subcarpetas.
     * Si el disco falla lanza el error, para no confundirlo con una carpeta vacía.
     */
    fun torrentFiles(): List<FoundFile> {
        // Comprobar que se llega al disco: sectionDirs() devuelve listas vacías si no.
        if (config.torrentDirs.isEmpty()) config.shares.forEach { listDirs(it) }
        val out = mutableListOf<FoundFile>()
        fun walkTorrents(dir: SmbFile, path: String, depth: Int) {
            for (f in dir.listFiles()) {
                val name = f.name.trimEnd('/')
                if (name.startsWith(".") || name.startsWith("$")) continue
                if (f.isDirectory) { if (depth < 4) walkTorrents(f, "$path/$name", depth + 1) }
                else if (name.endsWith(".torrent", true) && f.length() in 1..10_000_000) {
                    out += FoundFile("$path/$name", "$path/$name".split('/'), f.length(), f.lastModified())
                }
            }
        }
        for (d in sectionDirs().getValue("torrents").distinct()) walkTorrents(file("$d/"), d, 0)
        return out
    }

    // ---------- Escribir en el disco ----------

    private fun file(path: String) = SmbFile("smb://${config.host}/$path", context)

    /**
     * Guarda en Películas o Series un vídeo descargado (y sus subtítulos), con la estructura que
     * espera la biblioteca. Se escribe con un nombre provisional y se renombra al acabar, para que
     * nunca quede en la biblioteca un vídeo a medias. Devuelve la ruta del vídeo en el disco.
     *
     * [files]: archivo local → ruta dentro del torrent; el primero es el vídeo.
     */
    fun saveVideo(files: List<Pair<File, String>>, torrentName: String, videosInTorrent: Int, role: String, saveAs: String = "", progress: (Float) -> Unit): String {
        check(config.host.isNotBlank()) { "no hay ningún disco configurado" }
        val (video, inside) = files.first()
        val size = video.length()
        val (dir, name, same) = place(inside, torrentName, videosInTorrent, role, size, saveAs)
        val ext = NameParser.ext(inside)
        if (same) return "$dir/$name.$ext" // Ya estaba guardado.
        copyTo(video, "$dir/$name.$ext", progress)
        copySubs(files.drop(1), "$dir/$name")
        return "$dir/$name.$ext"
    }

    private fun copySubs(subs: List<Pair<File, String>>, base: String) {
        for ((sub, subPath) in subs) runCatching {
            // "película.es.srt": conservar el idioma si el subtítulo lo lleva en el nombre.
            val lang = NameParser.baseName(subPath).substringAfterLast('.', "").takeIf { it.length in 2..8 && it.all(Char::isLetter) }
            copyTo(sub, base + (lang?.let { ".$it" } ?: "") + "." + NameParser.ext(subPath)) {}
        }
    }

    /** Carpeta (creándola) y nombre sin extensión para un vídeo; el tercer valor dice si ya está guardado. */
    /** Carpeta general donde se guardan las películas ("movies") o las series ("series"). */
    fun saveDir(role: String): String = sectionDirs().getValue(role).firstOrNull()
        ?: "${config.shares.firstOrNull() ?: error("no hay ninguna carpeta del disco elegida")}/${if (role == "series") "Series" else "Películas"}"

    private fun place(inside: String, torrentName: String, videosInTorrent: Int, role: String, size: Long, saveAs: String): Triple<String, String, Boolean> {
        val section = saveDir(role)
        val (folders, base) = placeFor(inside, torrentName, videosInTorrent, role, saveAs)

        var dir = section
        ensureDir(dir)
        for (f in folders) {
            // Reutilizar la carpeta de la serie aunque cambien mayúsculas o tildes.
            val same = listDirs(dir).firstOrNull { NameParser.normalize(it) == NameParser.normalize(f) }
            dir = "$dir/${same ?: f}"
            ensureDir(dir)
        }
        val ext = NameParser.ext(inside)
        var name = base
        var n = 2
        while (true) {
            val f = file("$dir/$name.$ext")
            if (!f.exists()) break
            if (f.length() == size) return Triple(dir, name, true)
            name = "$base (${n++})"
        }
        val free = runCatching { file("$dir/").diskFreeSpace }.getOrDefault(Long.MAX_VALUE)
        check(free > size) { "el disco no tiene sitio" }
        return Triple(dir, name, false)
    }

    /** Para la descarga directa de torrents. */
    val direct = object : DirectStore {
        override fun open(item: TorrentItem, video: TorrentVideo, role: String, part: String): DirectFile {
            check(config.host.isNotBlank()) { "no hay ningún disco configurado" }
            val reuse = part.isNotBlank() && file(part).exists()
            val path = if (reuse) part else {
                val (dir, name, _) = place(video.path, item.name, item.videos.size, role, -1, item.saveAs)
                "$dir/$name.${NameParser.ext(video.path)}.parte"
            }
            val raf = SmbRandomAccessFile(file(path), "rw")
            return object : DirectFile {
                override val part = path
                override val fresh = !reuse
                override fun write(pos: Long, buf: ByteArray, len: Int) { raf.seek(pos); raf.write(buf, 0, len) }
                override fun close() = raf.close()
            }
        }

        override fun reader(part: String): DirectReader {
            val raf = SmbRandomAccessFile(file(part), "r")
            return object : DirectReader {
                override fun read(pos: Long, buf: ByteArray, len: Int): Int { raf.seek(pos); return raf.read(buf, 0, len) }
                override fun close() = raf.close()
            }
        }

        override fun finish(part: String, subs: List<Pair<File, String>>): String {
            val final = part.removeSuffix(".parte")
            // Si se cortó justo al renombrar, ya tiene su nombre.
            if (file(part).exists()) file(part).renameTo(file(final)) else check(file(final).exists()) { "el archivo ya no está en el disco" }
            copySubs(subs, NameParser.baseName(final))
            return final
        }

        override fun discard(part: String) {
            if (part.endsWith(".parte") && file(part).exists()) file(part).delete()
        }
    }

    private fun ensureDir(path: String) {
        val d = file("$path/")
        if (!d.exists()) d.mkdir()
    }

    private fun copyTo(src: File, dest: String, progress: (Float) -> Unit) {
        val part = file("$dest.parte")
        val total = src.length().coerceAtLeast(1)
        try {
            src.inputStream().use { input ->
                part.outputStream.use { out ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    var shown = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done - shown > 5_000_000) { shown = done; progress(done.toFloat() / total) }
                    }
                }
            }
            check(file("$dest.parte").length() == src.length()) { "la copia no está completa" }
            part.renameTo(file(dest))
        } catch (e: Exception) {
            runCatching { file("$dest.parte").delete() }
            throw e
        }
    }

    fun exists(path: String): Boolean = file(path).exists()

    fun readFile(path: String): ByteArray = file(path).inputStream.use { it.readBytes() }

    private val keepDirs by lazy { sectionDirs().values.flatten().toSet() }

    /**
     * Borra del disco un archivo y los subtítulos que llevan su mismo nombre, y las carpetas que se
     * queden vacías (nunca las de Películas, Series o Álbum). No se puede deshacer: quien
     * lo llame tiene que haber pedido confirmación antes.
     */
    fun delete(path: String) {
        val f = file(path)
        // Nunca una carpeta: al borrarla se iría todo su contenido.
        require(!f.exists() || f.isFile) { "Eso es una carpeta, no un vídeo" }
        if (f.exists()) f.delete()
        var dir = path.substringBeforeLast('/')
        if (NameParser.isVideo(path.substringAfterLast('/'))) runCatching {
            val base = NameParser.baseName(path.substringAfterLast('/'))
            file("$dir/").listFiles()
                .filter { val n = it.name; NameParser.isSub(n) && (NameParser.baseName(n) == base || n.startsWith("$base.")) }
                .forEach { s -> runCatching { s.delete() } }
        }
        val keep = keepDirs
        while (dir.count { it == '/' } >= 2 && dir !in keep && keep.any { dir.startsWith("$it/") }) {
            val empty = runCatching { file("$dir/").listFiles().isEmpty() }.getOrDefault(false)
            if (!empty || runCatching { file("$dir/").delete() }.isFailure) break
            dir = dir.substringBeforeLast('/')
        }
    }

    private fun walk(dir: SmbFile, segs: List<String>, depth: Int, out: MutableList<FoundFile>, onProgress: (String) -> Unit, dropFirst: Int) {
        if (depth > 8) return
        onProgress(segs.joinToString("/"))
        val children = try { dir.listFiles() } catch (e: Exception) { return }
        for (f in children) {
            val name = f.name.trimEnd('/')
            if (name.startsWith(".") || name.startsWith("$") || name.equals("System Volume Information", true)) continue
            try {
                if (f.isDirectory) {
                    walk(f, segs + name, depth + 1, out, onProgress, dropFirst)
                } else if (NameParser.isVideo(name) || NameParser.isSub(name) || NameParser.isImage(name)) {
                    out += FoundFile(
                        path = (segs + name).joinToString("/"),
                        segments = segs.drop(dropFirst) + name,
                        size = runCatching { f.length() }.getOrDefault(0),
                        modified = runCatching { f.lastModified() }.getOrDefault(0),
                    )
                }
            } catch (_: Exception) {
            }
        }
    }
}

/** smb:// URL that libVLC can open. path is "share/folder/file.mkv". */
fun smbUrl(config: ServerConfig, path: String): String {
    val encoded = path.split('/').joinToString("/") { android.net.Uri.encode(it) }
    return "smb://${config.host}/$encoded"
}

/** URL para el reproductor: el disco (smb://) o Google Drive (a través del proxy local). */
fun mediaUrl(config: ServerConfig, path: String): String = when {
    Drive.isDrive(path) -> Drive.url({ config }, path) ?: ""
    TorrentManager.isTorrent(path) -> TorrentManager.current?.url(path) ?: ""
    else -> smbUrl(config, path)
}

/** Abre un archivo del disco o de Drive para leerlo (fotos del Álbum). */
fun openSmb(config: ServerConfig, path: String): java.io.InputStream {
    if (Drive.isDrive(path)) return Drive.open(config, path)
    val ctx = SmbSource.buildContext(config.user, config.password)
    return SmbFile("smb://${config.host}/$path", ctx).inputStream
}
