package es.paco.cine.data

import android.content.Context
import android.net.ConnectivityManager
import es.paco.cine.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

class Repository private constructor(private val context: Context) {
    companion object {
        @Volatile private var instance: Repository? = null
        fun get(context: Context): Repository =
            instance ?: synchronized(this) { instance ?: Repository(context.applicationContext).also { instance = it } }
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val libraryFile = File(context.filesDir, "library.json")
    private val progressFile = File(context.filesDir, "progress.json")
    private val configFile = File(context.filesDir, "config.json")

    private val _library = MutableStateFlow((load<Library>(libraryFile) ?: Library()).also { Drive.ids = it.driveIds })
    val library: StateFlow<Library> = _library.asStateFlow()

    private val _progress = MutableStateFlow<Map<String, Progress>>(load(progressFile) ?: emptyMap())
    val progress: StateFlow<Map<String, Progress>> = _progress.asStateFlow()

    private val _config = MutableStateFlow(load(configFile) ?: ServerConfig())
    val config: StateFlow<ServerConfig> = _config.asStateFlow()

    val tmdbKey: String get() = _config.value.tmdbKey.ifBlank { BuildConfig.TMDB_KEY }

    private inline fun <reified T> load(file: File): T? =
        runCatching { json.decodeFromString<T>(file.readText()) }.getOrNull()

    private inline fun <reified T> save(file: File, value: T) {
        runCatching {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(value))
            tmp.renameTo(file)
        }
    }

    fun saveConfig(c: ServerConfig) {
        _config.value = c
        save(configFile, c)
    }

    // ---------- Torrents ----------

    /** Avisa de que se ha guardado un vídeo en el disco (para actualizar la biblioteca). */
    val torrentSaved = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 16)

    val torrents: TorrentManager by lazy {
        TorrentManager(
            dir = context.filesDir,
            saveOn = { _config.value.torrentSave && _config.value.host.isNotBlank() },
            upload = { files, item, _, role, progress ->
                SmbSource(_config.value).saveVideo(files, item.name, item.videos.size, role, item.saveAs, progress)
            },
            onSaved = { key, path ->
                moveProgress(key, path)
                torrentSaved.tryEmit(path)
            },
            directOn = { _config.value.torrentDirect },
            store = object : DirectStore {
                // Con los datos del disco de cada momento (pueden cambiar en Ajustes).
                private val now get() = SmbSource(_config.value).direct
                override fun open(item: TorrentItem, video: TorrentVideo, role: String, part: String) = now.open(item, video, role, part)
                override fun reader(part: String) = now.reader(part)
                override fun finish(part: String, subs: List<Pair<File, String>>) = now.finish(part, subs)
                override fun discard(part: String) = now.discard(part)
            },
            onBusy = { busy -> es.paco.cine.TorrentService.set(context, busy) },
        )
    }

    /** Buzón de Google Drive para mandar torrents desde fuera de casa. */
    val driveInbox: DriveInbox by lazy {
        DriveInbox(object : DriveInbox.Source {
            private val web = DrivePublic()
            private val account get() = Drive.enabled(_config.value)
            /** Carpetas que se leen por su enlace, sin cuenta. */
            private val open = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
            override val on get() = account || _config.value.driveBox.isNotBlank() || _config.value.driveFolders.isNotEmpty()
            override fun box() = Drive.folderId(_config.value.driveBox)?.let { open += it; DriveInbox.Entry(it, "Torrents", true, false, 0, 0) }
            override fun roots() = if (account) Drive.sharedFolders(_config.value)
                // Un enlace que no se puede leer no impide mirar los demás.
                else _config.value.driveFolders.mapNotNull { Drive.folderId(it) }.mapNotNull { id ->
                    runCatching { DriveInbox.Entry(id, web.folder(id).first, true, false, 0, 0).also { open += id } }.getOrNull()
                }
            override fun list(folder: String) = if (folder in open) web.folder(folder).second.onEach { open += it.id } else Drive.children(_config.value, folder)
            override fun read(e: DriveInbox.Entry) = if (e.id in open) web.read(e) else Drive.read(_config.value, e)
        }) { torrents }
    }

    /** Guarda la carpeta de Drive para torrents si se puede leer. Devuelve el aviso para el usuario. */
    fun setDriveBox(link: String): String {
        if (link == "quitar") { saveConfig(_config.value.copy(driveBox = "")); return "Carpeta quitada" }
        val id = Drive.folderId(link) ?: error("Eso no es el enlace de una carpeta de Drive")
        val (name, files) = try { DrivePublic().folder(id) } catch (e: java.io.IOException) { error("No se puede conectar con Google Drive") }
        saveConfig(_config.value.copy(driveBox = link.trim()))
        return "Conectada la carpeta «$name» (" + (if (files.size == 1) "1 elemento" else "${files.size} elementos") + "). KITTV la mira cada minuto."
    }

    /** Lee los .torrent de la carpeta Torrents del disco. */
    fun syncTorrents() {
        val cfg = _config.value
        if (cfg.host.isBlank()) return
        val smb = SmbSource(cfg)
        torrents.syncDisk(smb.torrentFiles()) { smb.readFile(it) }
    }

    /** Un vídeo de torrent ya guardado comparte el "por dónde voy" con el archivo del disco. */
    private fun progressKey(path: String) =
        if (TorrentManager.isTorrent(path)) torrents.state.value.saved[path] ?: path else path

    @Synchronized
    private fun moveProgress(from: String, to: String) {
        val p = _progress.value[from] ?: return
        _progress.value = _progress.value - from + (to to p)
        save(progressFile, _progress.value)
    }

    // ---------- Borrar del disco ----------

    /**
     * Borra para siempre archivos del disco y los quita de la biblioteca. Quien lo llame tiene que haber
     * pedido confirmación (ConfirmDialog). Lanza un error si el disco no deja borrar.
     */
    fun deleteFromDisk(paths: List<String>, onProgress: (Int) -> Unit = {}) {
        val smb = SmbSource(_config.value)
        val gone = mutableSetOf<String>()
        try {
            for (p in paths) {
                require(!Drive.isDrive(p) && !TorrentManager.isTorrent(p)) { "Solo se pueden borrar archivos del disco" }
                onProgress(gone.size + 1)
                smb.delete(p)
                gone += p
                removed += p
            }
        } finally {
            // El disco puede tardar: el bloqueo solo se coge aquí, para no parar la pantalla mientras.
            if (gone.isNotEmpty()) synchronized(this) {
                val lib = _library.value.without(gone)
                _library.value = lib
                save(libraryFile, lib)
                _progress.value = _progress.value - gone
                save(progressFile, _progress.value)
            }
            torrents.forgetFiles(gone)
        }
    }

    /** Lo borrado mientras se lee el disco, para que esa lectura no lo devuelva a la biblioteca. */
    private val removed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun Library.without(gone: Set<String>) = copy(
        movies = movies.filter { it.path !in gone },
        shows = shows.map { s -> s.copy(episodes = s.episodes.filter { it.path !in gone }) }.filter { it.episodes.isNotEmpty() },
        photos = photos.filter { it.path !in gone },
    )

    // ---------- Progress ----------

    @Synchronized
    fun updateProgress(path: String, positionMs: Long, durationMs: Long) {
        if (durationMs <= 0) return
        val watched = positionMs > durationMs * 0.92 || durationMs - positionMs < 180_000 && positionMs > durationMs / 2
        val key = progressKey(path)
        val now = System.currentTimeMillis()
        // Volver a verla no la saca de «Vistas»; pasarse de largo con un salto y retroceder enseguida, sí.
        val seen = _progress.value[key]?.let { it.seen || it.watched && now - it.updatedAt > 60_000 } == true
        val p = Progress(if (watched) 0 else positionMs, durationMs, watched, now, seen)
        _progress.value = _progress.value + (key to p)
        save(progressFile, _progress.value)
    }

    @Synchronized
    fun setWatched(paths: List<String>, watched: Boolean) {
        val now = System.currentTimeMillis()
        val m = _progress.value.toMutableMap()
        for (p in paths) {
            val old = m[p] ?: Progress()
            m[p] = old.copy(watched = watched, seen = watched, positionMs = 0, updatedAt = now)
        }
        _progress.value = m
        save(progressFile, m)
    }

    // ---------- Discovery ----------

    /** Candidate router addresses: the default gateway first, then the usual ones. */
    fun candidateHosts(): List<String> {
        val out = mutableListOf<String>()
        runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val lp = cm.getLinkProperties(cm.activeNetwork)
            lp?.routes?.filter { it.isDefaultRoute }?.mapNotNull { it.gateway as? Inet4Address }?.forEach {
                out += it.hostAddress!!
            }
        }
        out += listOf("192.168.1.1", "192.168.0.1", "192.168.1.254")
        return out.distinct()
    }

    data class Discovery(val host: String, val shares: List<String>)

    /** Devices in the local network with the SMB port (445) open, e.g. a network disk. */
    suspend fun smbHostsInSubnet(): List<String> = hostsWithPort(445)

    /** Devices in the local network with a TCP port open (445 = discos, 554 = cámaras). */
    suspend fun hostsWithPort(port: Int, timeoutMs: Int = 400): List<String> = coroutineScope {
        val local = runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            cm.getLinkProperties(cm.activeNetwork)?.linkAddresses
                ?.map { it.address }?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
        }.getOrNull() ?: return@coroutineScope emptyList()
        val prefix = local.substringBeforeLast('.')
        (1..254).map { i ->
            async(Dispatchers.IO) {
                val ip = "$prefix.$i"
                if (ip == local) return@async null
                runCatching {
                    Socket().use { it.connect(InetSocketAddress(ip, port), timeoutMs) }
                    ip
                }.getOrNull()
            }
        }.awaitAll().filterNotNull()
    }

    suspend fun discover(user: String = "", password: String = ""): Result<Discovery> = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        val found = mutableListOf<Discovery>()
        // LaCie CloudBox answers to the network name "CloudBox".
        val byName = listOf("CloudBox", "cloudbox.local").mapNotNull { name ->
            runCatching { SmbSource.buildContext("", "").nameServiceClient.getByName(name).hostAddress }.getOrNull()
        }
        val hosts = (byName + smbHostsInSubnet() + candidateHosts()).distinct()
        for (host in hosts) {
            try {
                val shares = SmbSource.listShares(host, user, password)
                if (shares.isNotEmpty()) found += Discovery(host, shares)
            } catch (e: Exception) {
                lastError = e
            }
        }
        // Prefer a device that is not the router (a network disk), then the router.
        val best = found.firstOrNull { it.host !in candidateHosts() } ?: found.firstOrNull()
        if (best != null) Result.success(best)
        else Result.failure(lastError ?: IllegalStateException("No se encontró ningún disco compartido"))
    }

    // ---------- Scan ----------

    suspend fun scan(onStatus: (String) -> Unit): Result<Library> = withContext(Dispatchers.IO) {
        runCatching {
            removed.clear()
            val cfg = _config.value
            val useDrive = Drive.enabled(cfg)
            val smbFiles = if (cfg.host.isBlank() && useDrive) emptyList() else {
                onStatus("Leyendo el disco…")
                // Con Drive configurado, un fallo del disco no impide leer Drive.
                if (useDrive) runCatching { SmbSource(cfg).scan { onStatus("Leyendo: $it") } }.getOrDefault(emptyList())
                else SmbSource(cfg).scan { onStatus("Leyendo: $it") }
            }
            if (cfg.host.isNotBlank()) runCatching { syncTorrents() }
            val (driveFiles, driveIds) = if (useDrive) {
                onStatus("Leyendo Google Drive…")
                runCatching { Drive.scan(cfg) { onStatus(it) } }.getOrElse { onStatus("Drive: ${it.message}"); emptyList<FoundFile>() to emptyMap() }
            } else emptyList<FoundFile>() to emptyMap()
            Drive.ids = driveIds
            val files = smbFiles + driveFiles
            val subsByDir = files.filter { NameParser.isSub(it.path) }.groupBy { it.path.substringBeforeLast('/') }
            val videos = files.filter { NameParser.isVideo(it.path) && (it.size == 0L || it.size > 30_000_000L) }

            fun subsFor(f: FoundFile): List<String> {
                val dir = f.path.substringBeforeLast('/')
                val base = NameParser.baseName(f.path.substringAfterLast('/'))
                val inDir = subsByDir[dir].orEmpty()
                val videosInDir = videos.count { it.path.substringBeforeLast('/') == dir }
                return inDir.filter {
                    val sb = it.path.substringAfterLast('/')
                    sb.startsWith(base, ignoreCase = true) || videosInDir == 1
                }.map { it.path }
            }

            val old = _library.value
            val oldMovies = old.movies.associateBy { it.path }
            val oldShows = old.shows.associateBy { it.key }
            val tmdb = Tmdb(tmdbKey)

            val movies = mutableListOf<Movie>()
            val episodesByShow = linkedMapOf<String, MutableList<Pair<String, Episode>>>()

            // Películas: solo la carpeta "Películas" si existe; el Álbum va aparte.
            val hasMoviesFolder = videos.any { NameParser.isInMoviesFolder(it.segments) }
            for (f in videos) {
                if (NameParser.isInAlbumFolder(f.segments)) continue
                val ep = NameParser.parseEpisode(f.segments)
                    ?.takeIf { NameParser.isInSeriesFolder(f.segments) || !it.show.isBlank() }
                if (ep != null) {
                    val key = NameParser.normalize(ep.show)
                    episodesByShow.getOrPut(key) { mutableListOf() } += ep.show to Episode(
                        path = f.path, season = ep.season, episode = ep.episode,
                        addedAt = f.modified, subtitles = subsFor(f), is4k = NameParser.is4k(f.path),
                    )
                } else if (!hasMoviesFolder || NameParser.isInMoviesFolder(f.segments)) {
                    val info = NameParser.parseMovie(f.segments)
                    val t = NameParser.unleet(NameParser.printable(info.title)).ifBlank { info.title }
                    movies += Movie(
                        path = f.path, fileTitle = t, title = t, year = info.year,
                        addedAt = f.modified, subtitles = subsFor(f), is4k = NameParser.is4k(f.path),
                    )
                }
            }

            // Metadata for movies (reuse what we already know).
            val total = movies.size + episodesByShow.size
            var done = 0
            val finalMovies = movies.map { m ->
                done++
                val prev = oldMovies[m.path]
                if (prev?.tmdbId != null || prev?.manualMatch == true) {
                    prev.copy(subtitles = m.subtitles, addedAt = m.addedAt)
                } else {
                    onStatus("Buscando carátulas ($done/$total): ${m.title}")
                    capped(m) {
                        val id = tmdb.findMovie(m.title, m.year)
                        if (id != null) tmdb.movieDetails(m, id) else m
                    }
                }
            }

            val finalShows = episodesByShow.map { (key, list) ->
                done++
                val name = list.first().first
                // Orden: temporada, episodio y, si no hay número, orden natural del nombre del archivo.
                val sorted = list.map { it.second }.sortedWith(
                    compareBy<Episode>({ it.season }, { if (it.episode == 0) Int.MAX_VALUE else it.episode }, { NameParser.naturalKey(it.path.substringAfterLast('/')) }),
                )
                val episodes = sorted.groupBy { it.season }.flatMap { (_, eps) ->
                    var next = (eps.maxOfOrNull { it.episode } ?: 0)
                    eps.map { if (it.episode == 0) it.copy(episode = ++next) else it }
                }.sortedWith(compareBy({ it.season }, { it.episode }))
                val prev = oldShows[key]
                val base = Show(key = key, title = NameParser.unleet(NameParser.printable(name)).ifBlank { name }, episodes = episodes)
                val prevEpisodes = prev?.episodes?.associateBy { it.path }.orEmpty()
                val allKnown = prev?.tmdbId != null && episodes.all { prevEpisodes[it.path]?.title?.isNotBlank() == true }
                when {
                    prev != null && prev.tmdbId == null && prev.manualMatch -> prev.copy(episodes = episodes)
                    prev?.tmdbId != null && allKnown ->
                        prev.copy(episodes = episodes.map { e -> prevEpisodes[e.path]!!.copy(subtitles = e.subtitles, addedAt = e.addedAt) })
                    prev?.tmdbId != null -> {
                        onStatus("Actualizando episodios ($done/$total): ${prev.title}")
                        capped(prev.copy(episodes = episodes)) { tmdb.showDetails(prev.copy(episodes = episodes), prev.tmdbId) }
                    }
                    else -> {
                        onStatus("Buscando carátulas ($done/$total): $name")
                        capped(base) {
                            val id = tmdb.findShow(name, null)
                            if (id != null) tmdb.showDetails(base, id) else base
                        }
                    }
                }
            }

            // Álbum: fotos y vídeos de la carpeta Álbum (o la elegida en Ajustes).
            val photos = files.filter {
                NameParser.isInAlbumFolder(it.segments) && (NameParser.isImage(it.path) || NameParser.isVideo(it.path))
            }.map { Photo(it.path, it.modified, isVideo = NameParser.isVideo(it.path)) }
                // Agrupadas por carpeta (cada carpeta es un grupo) y dentro en orden natural del nombre.
                .sortedWith(compareBy({ NameParser.naturalKey(it.path.substringBeforeLast('/')) }, { NameParser.naturalKey(it.path.substringAfterLast('/')) }))
            val lib = Library(
                photos = photos,
                movies = finalMovies.sortedBy { NameParser.normalize(it.title) },
                shows = finalShows.sortedBy { NameParser.normalize(it.title) },
                scannedAt = System.currentTimeMillis(),
                driveIds = driveIds,
            ).without(removed.toSet())
            _library.value = lib
            save(libraryFile, lib)
            lib
        }
    }

    /** Un título que tarda demasiado (o falla) no para la actualización: se deja sin carátula y se sigue. */
    private val metaPool = java.util.concurrent.Executors.newCachedThreadPool()
    private fun <T> capped(default: T, block: () -> T): T {
        val f = metaPool.submit<T> { block() }
        return try {
            f.get(40, java.util.concurrent.TimeUnit.SECONDS)
        } catch (e: Exception) {
            f.cancel(true)
            default
        }
    }

    // ---------- Manual fixes ----------

    suspend fun rematchMovie(movie: Movie, tmdbId: Int) = withContext(Dispatchers.IO) {
        val updated = Tmdb(tmdbKey).movieDetails(movie.copy(manualMatch = true), tmdbId)
        val lib = _library.value.let { l -> l.copy(movies = l.movies.map { if (it.path == movie.path) updated else it }) }
        _library.value = lib
        save(libraryFile, lib)
        updated
    }

    suspend fun rematchShow(show: Show, tmdbId: Int) = withContext(Dispatchers.IO) {
        val updated = Tmdb(tmdbKey).showDetails(show.copy(manualMatch = true), tmdbId)
        val lib = _library.value.let { l -> l.copy(shows = l.shows.map { if (it.key == show.key) updated else it }) }
        _library.value = lib
        save(libraryFile, lib)
        updated
    }

    /** Nombre escrito a mano: se guarda aunque TMDB no lo encuentre y no se pisa al reescanear. */
    fun renameManually(isShow: Boolean, id: String, title: String, year: Int?) {
        val l = _library.value
        val lib = if (isShow) l.copy(shows = l.shows.map { if (it.key == id) it.copy(title = title, year = year ?: it.year, manualMatch = true) else it })
        else l.copy(movies = l.movies.map { if (it.path == id) it.copy(title = title, year = year ?: it.year, manualMatch = true) else it })
        _library.value = lib
        save(libraryFile, lib)
    }

    fun searchTmdb(query: String, isShow: Boolean): List<Tmdb.SearchResult> {
        val t = Tmdb(tmdbKey)
        return if (isShow) t.searchShows(query) else t.searchMovies(query)
    }
}
