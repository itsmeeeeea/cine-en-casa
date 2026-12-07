package es.paco.cine.data

import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import java.util.Properties

data class FoundFile(val path: String, val segments: List<String>, val size: Long, val modified: Long)

/** Lists folders and files of the router's shared disk (SMB1, SMB2 or SMB3). */
class SmbSource(private val config: ServerConfig) {

    private val context: CIFSContext by lazy { buildContext(config.user, config.password) }

    companion object {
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
                        else -> null
                    } ?: continue
                    found.getOrPut(role) { mutableListOf() } += "$share/$t"
                }
            }
            found
        }
        return mapOf(
            "movies" to config.movieDirs.ifEmpty { auto["movies"].orEmpty() },
            "series" to config.seriesDirs.ifEmpty { auto["series"].orEmpty() },
            "album" to config.albumDirs.ifEmpty { auto["album"].orEmpty() },
        )
    }

    /**
     * Lee solo las carpetas de Películas, Series y Álbum (mucho más rápido que todo el disco).
     * A cada archivo se le pone delante el nombre "oficial" de su sección para que el resto
     * de la app lo clasifique igual que antes. Si no hay ninguna, se lee el disco entero.
     */
    fun scan(onProgress: (String) -> Unit): List<FoundFile> {
        val out = mutableListOf<FoundFile>()
        val dirs = sectionDirs()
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
fun mediaUrl(config: ServerConfig, path: String): String =
    if (Drive.isDrive(path)) Drive.url({ config }, path) ?: "" else smbUrl(config, path)

/** Abre un archivo del disco o de Drive para leerlo (fotos del Álbum). */
fun openSmb(config: ServerConfig, path: String): java.io.InputStream {
    if (Drive.isDrive(path)) return Drive.open(config, path)
    val ctx = SmbSource.buildContext(config.user, config.password)
    return SmbFile("smb://${config.host}/$path", ctx).inputStream
}
