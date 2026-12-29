package es.paco.cine.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.Entry
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.swig.add_torrent_params
import org.libtorrent4j.swig.byte_vector
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.libtorrent
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Un vídeo dentro de un torrent. [path] es su ruta dentro del torrent. */
@Serializable
data class TorrentVideo(val path: String, val size: Long, val subs: List<String> = emptyList())

@Serializable
data class TorrentItem(
    /** Identificador del torrent (infohash). */
    val id: String,
    val name: String,
    val videos: List<TorrentVideo> = emptyList(),
    val addedAt: Long = 0,
    val magnet: String = "",
    /** Ruta del .torrent en el disco; vacío = añadido desde el móvil. */
    val diskPath: String = "",
    val diskModified: Long = 0,
    /** Enlace magnet del que aún no se sabe el contenido. */
    val pending: Boolean = false,
)

/** Un vídeo que se está descargando (o esperando a copiarse al disco). */
@Serializable
data class TorrentJob(val id: String, val path: String, val done: Boolean = false, val paused: Boolean = false) {
    val key: String get() = TorrentManager.key(id, path)
}

@Serializable
data class TorrentState(
    val items: List<TorrentItem> = emptyList(),
    val jobs: List<TorrentJob> = emptyList(),
    /** Vídeo → ruta en el disco donde se ha guardado. */
    val saved: Map<String, String> = emptyMap(),
    /** Torrent → "movies" o "series" (lo elegido a mano; si no, se deduce del nombre). */
    val dest: Map<String, String> = emptyMap(),
)

/** Estado en vivo de una descarga, para pintarlo en la tele. */
data class TorrentLive(val text: String, val fraction: Float = 0f, val error: Boolean = false)

/**
 * Torrents en KITTV: lista los vídeos de cada torrent, los reproduce mientras se descargan
 * y, al terminar, los copia al disco (Películas o Series).
 *
 * libVLC lee de un servidor local (127.0.0.1) que va dando el archivo según llega: cada trozo que
 * pide el reproductor se pone el primero de la cola, así también se puede avanzar.
 *
 * La descarga va a una carpeta temporal del Fire Stick que se borra en cuanto deja de hacer falta.
 */
class TorrentManager(
    private val dir: File,
    /** Guardar en el disco al terminar (Ajustes). */
    private val saveOn: () -> Boolean,
    /** Copia el archivo al disco y devuelve su ruta. */
    private val upload: (files: List<Pair<File, String>>, item: TorrentItem, video: TorrentVideo, role: String, progress: (Float) -> Unit) -> String,
    private val onSaved: (key: String, diskPath: String) -> Unit = { _, _ -> },
    /** Hay (o ya no hay) descargas en marcha: para que sigan aunque KITTV no esté en pantalla. */
    private val onBusy: (Boolean) -> Unit = {},
    /** Borra archivos temporales de esta carpeta (las pruebas lo sustituyen). */
    private val wipe: (File) -> Unit = { it.deleteRecursively() },
) {
    companion object {
        const val PREFIX = "torrent/"
        private const val RESERVE = 400L * 1024 * 1024
        private const val KEEP_MS = 10 * 60_000L
        private const val RETRY_MS = 10 * 60_000L

        /** El gestor en uso (para que el reproductor encuentre la dirección local). */
        @Volatile var current: TorrentManager? = null

        fun isTorrent(path: String) = path.startsWith(PREFIX)
        fun key(id: String, path: String) = "$PREFIX$id/$path"
        fun size(bytes: Long): String =
            if (bytes >= 1_000_000_000) String.format(java.util.Locale("es"), "%.1f GB", bytes / 1e9) else "${bytes / 1_000_000} MB"
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val torrentDir = File(dir, "torrents").apply { mkdirs() }
    private val tmpDir = File(dir, "torrents_tmp").apply { mkdirs() }
    private val stateFile = File(dir, "torrents.json")

    private val _state = MutableStateFlow(runCatching { json.decodeFromString<TorrentState>(stateFile.readText()) }.getOrDefault(TorrentState()))
    val state: StateFlow<TorrentState> = _state.asStateFlow()
    private val _live = MutableStateFlow<Map<String, TorrentLive>>(emptyMap())
    val live: StateFlow<Map<String, TorrentLive>> = _live.asStateFlow()

    private val lock = Any()
    private var session: SessionManager? = null
    private val handles = ConcurrentHashMap<String, Open>()
    /** Vídeo que se está viendo ahora. */
    @Volatile private var playing: String? = null
    private val lastPlayed = ConcurrentHashMap<String, Long>()
    private val retryAt = ConcurrentHashMap<String, Long>()
    private val fetching = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var uploading: String? = null
    /** Último error al abrir un vídeo, para el reproductor. */
    @Volatile var lastError: String? = null

    private fun daemon(name: String) = java.util.concurrent.ThreadFactory { r -> Thread(r, name).apply { isDaemon = true } }
    private val timer = Executors.newSingleThreadScheduledExecutor(daemon("torrent-pump"))
    private val uploader = Executors.newSingleThreadExecutor(daemon("torrent-save"))
    private val magnets = Executors.newFixedThreadPool(2, daemon("torrent-magnet"))

    init {
        current = this
        timer.execute {
            // Lo que quedó de otra vez y no se va a guardar, fuera.
            if (!saveOn()) edit { it.copy(jobs = emptyList()) }
            val keep = _state.value.jobs.map { it.id }.toSet()
            tmpDir.listFiles()?.filter { it.name !in keep }?.forEach { wipe(it) }
        }
        timer.scheduleWithFixedDelay({ runCatching { pump() } }, 1, 1, TimeUnit.SECONDS)
    }

    @Synchronized
    private fun edit(f: (TorrentState) -> TorrentState) {
        val old = _state.value
        val s = f(old)
        if (s == old) return
        _state.value = s
        runCatching {
            val tmp = File(stateFile.path + ".tmp")
            tmp.writeText(json.encodeToString(s))
            tmp.renameTo(stateFile)
        }
    }

    @Synchronized
    private fun show(key: String, l: TorrentLive?) {
        _live.value = if (l == null) _live.value - key else _live.value + (key to l)
    }

    fun item(id: String) = _state.value.items.firstOrNull { it.id == id }

    /** Busca el torrent y el vídeo de una clave "torrent/<id>/<ruta>". */
    fun find(key: String): Pair<TorrentItem, TorrentVideo>? {
        val item = item(key.removePrefix(PREFIX).substringBefore('/')) ?: return null
        val path = key.removePrefix(PREFIX).substringAfter('/')
        return item.videos.firstOrNull { it.path == path }?.let { item to it }
    }

    /** Dónde se guarda: "movies" o "series". */
    fun destOf(item: TorrentItem): String = _state.value.dest[item.id] ?: guessDest(item)

    private fun guessDest(item: TorrentItem): String =
        if (item.videos.any { NameParser.parseEpisode(it.path.split('/')) != null } || Regex("""(?i)\b(temporada|season|s\d{1,2})\b""").containsMatchIn(item.name)) "series" else "movies"

    fun setDest(id: String, role: String) = edit { it.copy(dest = it.dest + (id to role)) }

    // ---------- Añadir y quitar ----------

    private fun load(bytes: ByteArray): add_torrent_params {
        val ec = error_code()
        val p = add_torrent_params.load_torrent_buffer(byte_vector(bytes), ec)
        require(ec.value() == 0) { "No es un archivo .torrent válido" }
        return p
    }

    private class FileEntry(val path: String, val size: Long, val offset: Long, val pad: Boolean)

    /** Datos del torrent copiados a Kotlin. */
    private class Layout(val hash: String, val name: String, val pieceLen: Long, val files: List<FileEntry>) {
        fun index(path: String) = files.indexOfFirst { it.path == path }.also { check(it >= 0) { "El vídeo ya no está en el torrent" } }
    }

    /**
     * Copia lo que hace falta del torrent. Los objetos de libtorrent apuntan a memoria que se libera
     * con [p] (y cerraban la app de golpe si se usaban después), así que no se guarda ninguno.
     */
    private fun layout(p: add_torrent_params): Layout {
        val ti = checkNotNull(AddTorrentParams(p).torrentInfo) { "No es un archivo .torrent válido" }
        val fs = ti.files()
        val l = Layout(
            ti.infoHash().toHex(), ti.name(), ti.pieceLength().toLong(),
            (0 until fs.numFiles()).map { FileEntry(fs.filePath(it), fs.fileSize(it), fs.fileOffset(it), fs.padFileAt(it)) },
        )
        // Usar p aquí impide que el recolector lo libere mientras se leía lo de arriba.
        p.max_uploads
        return l
    }

    private class Open(val h: TorrentHandle, val l: Layout, val dir: File) {
        val isValid get() = h.isValid
        fun got(path: String): Long = h.fileProgress()[l.index(path)]
    }

    private fun parse(bytes: ByteArray): TorrentItem {
        val l = layout(load(bytes))
        val all = l.files.filter { !it.pad }.map { it.path to it.size }
        val subs = all.filter { NameParser.isSub(it.first) && it.second in 1..5_000_000 }.map { it.first }
        val videos = all.filter { NameParser.isVideo(it.first.substringAfterLast('/')) && it.second > 0 }
            // Las muestras ("sample") estorban si hay más vídeos.
            .let { l -> l.filterNot { it.second < 80_000_000 && Regex("""(?i)\bsample\b""").containsMatchIn(it.first) }.ifEmpty { l } }
            .sortedBy { NameParser.naturalKey(it.first) }
        return TorrentItem(
            id = l.hash, name = l.name, addedAt = System.currentTimeMillis(),
            videos = videos.map { (path, size) ->
                val base = NameParser.baseName(path.substringAfterLast('/'))
                TorrentVideo(path, size, subs.filter { videos.size == 1 || it.substringAfterLast('/').startsWith(base, true) }.take(6))
            },
        )
    }

    /** Añade un archivo .torrent. Devuelve el torrent con sus vídeos o lanza un error con el motivo. */
    fun addFile(bytes: ByteArray, role: String? = null, diskPath: String = "", diskModified: Long = 0, magnet: String = ""): TorrentItem {
        val old = _state.value
        val parsed = parse(bytes)
        val prev = old.items.firstOrNull { it.id == parsed.id }
        val item = parsed.copy(
            // Si ya estaba añadido desde el móvil, sigue siendo suyo.
            diskPath = if (prev != null && !prev.pending) prev.diskPath else diskPath,
            diskModified = diskModified,
            magnet = magnet.ifBlank { prev?.magnet.orEmpty() },
            addedAt = if (diskModified > 0) diskModified else prev?.addedAt ?: parsed.addedAt,
        )
        File(torrentDir, "${item.id}.torrent").writeBytes(bytes)
        edit { s ->
            s.copy(
                items = (s.items.filter { it.id != item.id } + item).sortedByDescending { it.addedAt },
                dest = if (role != null) s.dest + (item.id to role) else s.dest,
            )
        }
        return item
    }

    /** Añade un enlace magnet; su contenido se busca en segundo plano. */
    fun addMagnet(uri: String, role: String? = null): TorrentItem {
        val link = uri.trim()
        require(link.startsWith("magnet:?", ignoreCase = true)) { "Eso no es un enlace magnet" }
        val p = runCatching { AddTorrentParams.parseMagnetUri(link) }.getOrNull() ?: error("El enlace magnet no es válido")
        val hash = p.infoHashes
        val id = (if (hash.hasV1()) hash.v1 else hash.best).toHex()
        if (role != null) setDest(id, role)
        item(id)?.let { if (!it.pending) return it }
        val item = TorrentItem(id, p.name.orEmpty().ifBlank { "Torrent ${id.take(8)}" }, addedAt = System.currentTimeMillis(), magnet = link, pending = true)
        edit { s -> s.copy(items = listOf(item) + s.items.filter { it.id != id }) }
        resolve(id)
        return item
    }

    /** Pide a los demás usuarios la lista de archivos de un magnet. */
    fun resolve(id: String) {
        val item = item(id)?.takeIf { it.pending } ?: return
        if (!fetching.add(id)) return
        show(id, TorrentLive("Buscando el contenido…"))
        magnets.execute {
            val r = runCatching {
                val bytes = fetchContent(item) ?: error("Nadie responde ahora. Pulsa para volver a intentarlo.")
                // Puede haberse quitado mientras se buscaba.
                if (item(id) != null) {
                    val added = addFile(bytes, magnet = item.magnet)
                    if (added.id != id) edit { s -> s.copy(items = s.items.filter { it.id != id }) }
                }
            }
            fetching.remove(id)
            show(id, r.exceptionOrNull()?.let { TorrentLive(it.message ?: "No se ha podido leer el enlace", error = true) })
        }
    }

    /**
     * Contenido (.torrent) de un magnet, o null si nadie responde en 2 minutos.
     * No se usa SessionManager.fetchMagnet porque falla con los torrents híbridos (v1+v2).
     */
    private fun fetchContent(item: TorrentItem): ByteArray? {
        val s = startSession()
        val p = AddTorrentParams.parseMagnetUri(item.magnet)
        p.savePath = File(tmpDir, item.id).apply { mkdirs() }.path
        // UPLOAD_MODE: solo la lista de archivos, sin descargar nada.
        p.setFlags(TorrentFlags.UPDATE_SUBSCRIBE.or_(TorrentFlags.UPLOAD_MODE))
        val hash = p.infoHashes.best
        s.swig().async_add_torrent(p.swig())
        var h: TorrentHandle? = null
        try {
            val end = System.currentTimeMillis() + 120_000
            while (System.currentTimeMillis() < end && item(item.id) != null) {
                Thread.sleep(250)
                h = h ?: s.find(hash)
                val ti = h?.takeIf { it.isValid && it.status().hasMetadata() }?.torrentFile() ?: continue
                val out = add_torrent_params()
                out.set_ti(ti.swig())
                val e = libtorrent.write_torrent_file(out, libtorrent.getAllow_missing_piece_layer())
                return Entry(e).bencode()
            }
            return null
        } finally {
            h?.let { runCatching { s.remove(it) } }
            // Que haya salido de la sesión antes de volver a añadirlo para descargar.
            for (i in 0 until 40) { if (runCatching { h?.isValid != true }.getOrDefault(true)) break; Thread.sleep(50) }
        }
    }

    /**
     * Pone al día los .torrent encontrados en el disco. [read] lee uno; los que no han cambiado no se vuelven a leer.
     */
    fun syncDisk(files: List<FoundFile>, read: (String) -> ByteArray) {
        val known = _state.value.items.filter { it.diskPath.isNotBlank() }.associateBy { it.diskPath }
        for (f in files) {
            val k = known[f.path]
            if (k != null && k.diskModified == f.modified) continue
            runCatching { addFile(read(f.path), diskPath = f.path, diskModified = f.modified) }
        }
        val paths = files.map { it.path }.toSet()
        _state.value.items.filter { it.diskPath.isNotBlank() && it.diskPath !in paths }.forEach { remove(it.id) }
    }

    /** Quita un torrent de la lista y borra lo descargado en el Fire Stick (lo guardado en el disco no se toca). */
    fun remove(id: String) {
        edit { s ->
            s.copy(items = s.items.filter { it.id != id }, jobs = s.jobs.filter { it.id != id }, dest = s.dest - id, saved = s.saved.filterKeys { !it.startsWith("$PREFIX$id/") })
        }
        wipe(File(torrentDir, "$id.torrent"))
        _live.value.keys.filter { it == id || it.startsWith("$PREFIX$id/") }.forEach { show(it, null) }
        timer.execute { closeHandle(id) }
    }

    /** Cancela la descarga de un vídeo y borra lo que hubiera en el Fire Stick. */
    fun cancel(key: String) {
        edit { s -> s.copy(jobs = s.jobs.filter { it.key != key }) }
        show(key, null)
        timer.execute { dropData(key) }
    }

    // ---------- Lista de descargas ----------

    /** Pone un vídeo al final de la lista. */
    fun enqueue(key: String) {
        val (item, video) = find(key) ?: return
        retryAt.remove(key)
        edit { s -> if (s.jobs.any { it.key == key }) s else s.copy(jobs = s.jobs + TorrentJob(item.id, video.path)) }
    }

    fun setPaused(key: String, paused: Boolean) {
        retryAt.remove(key)
        show(key, TorrentLive(if (paused) "En pausa" else "En espera", _live.value[key]?.fraction ?: 0f))
        edit { s -> s.copy(jobs = s.jobs.map { if (it.key == key) it.copy(paused = paused) else it }) }
    }

    /** Pasa una descarga al primer puesto. */
    fun moveFirst(key: String) = edit { s -> s.copy(jobs = s.jobs.sortedBy { if (it.key == key) 0 else 1 }) }

    /** Vuelve a intentar ya una descarga o un guardado que ha fallado. */
    fun retry(key: String) { retryAt.remove(key); show(key, null) }

    /** El archivo guardado ya no está en el disco. */
    fun forgetSaved(key: String) = edit { it.copy(saved = it.saved - key) }

    // ---------- Sesión de torrent ----------

    private fun startSession(): SessionManager = synchronized(lock) {
        session?.let { return it }
        val sp = SettingsPack()
            .connectionsLimit(60)
            .maxQueuedDiskBytes(4 * 1024 * 1024)
            .activeDownloads(2)
            .uploadRateLimit(256 * 1024)
            .alertQueueSize(500)
        val s = SessionManager(false)
        // Lectura y escritura normales: el modo por defecto (mmap) cambia el control de errores de
        // memoria del sistema y puede cerrar la app de golpe.
        s.start(SessionParams(sp).apply { setPosixDiskIO() })
        session = s
        s
    }

    private fun stopSession() = synchronized(lock) {
        handles.clear()
        session?.let { s -> runCatching { s.stop() } }
        session = null
    }

    private fun openHandle(item: TorrentItem): Open = synchronized(lock) {
        handles[item.id]?.takeIf { it.isValid }?.let { return it }
        val s = startSession()
        val raw = load(File(torrentDir, "${item.id}.torrent").readBytes())
        val l = layout(raw)
        val p = AddTorrentParams(raw)
        if (item.magnet.isNotBlank()) runCatching {
            val m = AddTorrentParams.parseMagnetUri(item.magnet)
            p.trackers = (p.trackers + m.trackers).distinct()
            p.setTrackerTiers(p.trackers.map { 0 })
            p.peers(p.peers() + m.peers())
        }
        val dir = File(tmpDir, item.id).apply { mkdirs() }
        p.savePath = dir.path
        p.filePriorities(Priority.array(Priority.IGNORE, l.files.size))
        p.setFlags(TorrentFlags.UPDATE_SUBSCRIBE.or_(TorrentFlags.SEQUENTIAL_DOWNLOAD))
        val hash = Sha1Hash.parseHex(l.hash)
        s.swig().async_add_torrent(p.swig())
        var h: TorrentHandle? = null
        for (i in 0 until 100) {
            h = s.find(hash)
            if (h != null && h.isValid) break
            Thread.sleep(50)
        }
        val ok = h?.takeIf { it.isValid } ?: error("No se ha podido abrir el torrent")
        Open(ok, l, dir).also { handles[item.id] = it }
    }

    private fun closeHandle(id: String) = synchronized(lock) {
        handles.remove(id)?.h?.let { h ->
            runCatching { session?.remove(h) }
            // Esperar a que suelte los archivos antes de borrarlos.
            for (i in 0 until 40) { if (runCatching { !h.isValid }.getOrDefault(true)) break; Thread.sleep(50) }
        }
        wipe(File(tmpDir, id))
        Unit
    }

    /** Borra del Fire Stick los datos de un vídeo; si era el único del torrent, cierra el torrent. */
    private fun dropData(key: String) {
        val id = key.removePrefix(PREFIX).substringBefore('/')
        val path = key.removePrefix(PREFIX).substringAfter('/')
        if (_state.value.jobs.none { it.id == id } && playing?.startsWith("$PREFIX$id/") != true) { closeHandle(id); return }
        handles[id]?.let { h -> runCatching { h.h.filePriority(h.l.index(path), Priority.IGNORE) } }
        wipe(File(File(tmpDir, id), path))
        // El torrent cree que ese archivo sigue ahí: se cierra para que vuelva a comprobarlo al abrirse.
        synchronized(lock) { handles.remove(id)?.let { o -> runCatching { session?.remove(o.h) }; Thread.sleep(300) } }
    }

    private fun localBytes(key: String): Long {
        val id = key.removePrefix(PREFIX).substringBefore('/')
        val path = key.removePrefix(PREFIX).substringAfter('/')
        val h = handles[id]?.takeIf { it.isValid } ?: return 0
        return runCatching { h.got(path) }.getOrDefault(0)
    }

    private fun missingSpace(key: String, size: Long): Long = size - localBytes(key) + RESERVE - tmpDir.usableSpace

    // ---------- Descarga (se revisa cada segundo) ----------

    private var wasBusy = false
    private fun pump() {
        val now = System.currentTimeMillis()
        val play = playing
        // Al limpiar se cierra el torrent: no hacerlo si se está viendo otro vídeo (capítulo) suyo.
        fun inUse(j: TorrentJob) = uploading == j.key || play?.startsWith("$PREFIX${j.id}/") == true
        // Sin guardar en el disco, lo visto se borra a los 10 minutos de salir.
        if (!saveOn()) {
            _state.value.jobs.filter { !inUse(it) && now - (lastPlayed[it.key] ?: 0) > KEEP_MS }.forEach { cancel(it.key) }
        }
        // Ya guardado y sin verse: fuera del Fire Stick.
        _state.value.jobs.filter { it.key in _state.value.saved && !inUse(it) }.forEach { cancel(it.key) }

        val jobs = _state.value.jobs
        // Primero lo que se está viendo; si no, lo pendiente por orden.
        val watching = jobs.firstOrNull { it.key == play }
        val current = when {
            watching != null && !watching.done -> watching
            !saveOn() -> null
            else -> jobs.firstOrNull { !it.done && !it.paused && (retryAt[it.key] ?: 0) < now }
        }
        if (current != null) runCatching { drive(current, current == watching) }.onFailure {
            retryAt[current.key] = now + 60_000
            show(current.key, TorrentLive(it.message ?: "Error en la descarga", error = true))
        }
        for ((id, h) in handles) if (id != current?.id) runCatching { h.h.pause() }
        for (j in jobs) if (!j.done && j != current && _live.value[j.key]?.error != true) {
            val f = _live.value[j.key]?.fraction ?: 0f
            show(j.key, TorrentLive(if (j.paused) "En pausa" else "En espera", f))
        }

        if (saveOn() && uploading == null) {
            jobs.firstOrNull { it.done && !it.paused && it.key !in _state.value.saved && (retryAt[it.key] ?: 0) < now }?.let { startUpload(it) }
        }
        val busy = current != null || uploading != null
        if (busy != wasBusy) { wasBusy = busy; onBusy(busy) }
        if (session != null && jobs.isEmpty() && play == null && fetching.isEmpty()) stopSession()
    }

    /** Hace avanzar una descarga y actualiza su estado. */
    private fun drive(job: TorrentJob, watching: Boolean) {
        val (item, video) = find(job.key) ?: run { cancel(job.key); return }
        val fresh = handles[item.id]?.isValid != true
        val o = openHandle(item)
        val h = o.h
        if (!watching && !fresh && missingSpace(job.key, video.size) > 0) {
            h.pause()
            retryAt[job.key] = System.currentTimeMillis() + RETRY_MS
            show(job.key, TorrentLive("No cabe en el Fire Stick (${size(video.size)})", error = true))
            return
        }
        want(o, video)
        h.resume()
        val got = o.got(video.path)
        val st = h.status()
        val f = got.toFloat() / video.size
        if (got >= video.size) {
            edit { s -> s.copy(jobs = s.jobs.map { if (it.key == job.key) it.copy(done = true) else it }) }
            show(job.key, TorrentLive("Descargado", 1f))
            return
        }
        val users = st.numPeers()
        show(
            job.key,
            TorrentLive(
                when {
                    st.state().name.startsWith("CHECKING") -> "Comprobando lo descargado…"
                    users == 0 -> "${(f * 100).toInt()} % · buscando usuarios que lo compartan…"
                    else -> "${(f * 100).toInt()} % · " + String.format(java.util.Locale("es"), "%.1f MB/s", st.downloadPayloadRate() / 1e6) + " · $users usuarios"
                }, f,
            ),
        )
    }

    /** Pide el vídeo y sus subtítulos; el resto del torrent no se descarga. */
    private fun want(o: Open, video: TorrentVideo) {
        val done = _state.value.jobs.filter { it.id == o.l.hash && it.done }.map { it.path }.toSet()
        val wanted = Array(o.l.files.size) { i ->
            when (o.l.files[i].path) { video.path, in done -> Priority.DEFAULT; in video.subs -> Priority.TOP_PRIORITY; else -> Priority.IGNORE }
        }
        if (!o.h.filePriorities().contentEquals(wanted)) o.h.prioritizeFiles(wanted)
    }

    private fun startUpload(job: TorrentJob) {
        val (item, video) = find(job.key) ?: return
        uploading = job.key
        show(job.key, TorrentLive("Guardando en el disco…", 0f))
        uploader.execute {
            val base = File(tmpDir, item.id)
            val r = runCatching {
                // Los subtítulos, solo si han llegado enteros.
                val h = handles[item.id]
                val subs = video.subs.filter { s ->
                    runCatching { h!!.got(s) >= h.l.files[h.l.index(s)].size }.getOrDefault(false)
                }
                val files = (listOf(video.path) + subs).map { File(base, it) to it }
                check(files.first().first.length() == video.size) { "El archivo no está completo" }
                upload(files, item, video, destOf(item)) { f ->
                    check(_state.value.jobs.any { it.key == job.key }) { "cancelado" }
                    show(job.key, TorrentLive("Guardando en el disco… ${(f * 100).toInt()} %", f))
                }
            }
            r.onSuccess { path ->
                if (_state.value.jobs.any { it.key == job.key }) {
                    edit { it.copy(saved = it.saved + (job.key to path)) }
                    show(job.key, null)
                }
                runCatching { onSaved(job.key, path) }
            }.onFailure {
                if (_state.value.jobs.none { it.key == job.key }) { show(job.key, null); return@onFailure }
                retryAt[job.key] = System.currentTimeMillis() + RETRY_MS
                // Si falta el archivo temporal, hay que descargarlo otra vez.
                if (!File(base, video.path).exists()) edit { s -> s.copy(jobs = s.jobs.map { j -> if (j.key == job.key) j.copy(done = false) else j }) }
                show(job.key, TorrentLive("No se ha podido guardar: " + when {
                    it.message?.contains("denied", true) == true -> "el disco no deja escribir a KITTV"
                    it is java.io.IOException -> "el disco no responde (${it.message})"
                    else -> it.message ?: it.javaClass.simpleName
                }, 1f, error = true))
            }
            uploading = null
        }
    }

    // ---------- Reproducción ----------

    /** Comprueba que el vídeo cabe y lo pone en marcha. Devuelve el motivo si no se puede. */
    fun prepare(key: String): String? {
        val (item, video) = find(key) ?: return "Ese vídeo ya no está en la lista"
        return runCatching {
            openHandle(item)
            if (missingSpace(key, video.size) > 0) {
                // Hacer sitio: los datos de otras descargas a medias se pueden volver a bajar.
                val copied = _state.value.jobs.filter { it.key != key && it.key != uploading && it.key in _state.value.saved }.map { it.key }
                edit { s -> s.copy(jobs = s.jobs.filter { it.key !in copied }) }
                timer.submit { copied.forEach { k -> show(k, null); dropData(k) } }.get(20, TimeUnit.SECONDS)
                val others = _state.value.jobs.filter { it.key != key && it.key != uploading && !it.done }.map { it.key }
                timer.submit { others.forEach { k -> runCatching { closeOther(k, item.id) } } }.get(20, TimeUnit.SECONDS)
                openHandle(item)
            }
            val lack = missingSpace(key, video.size)
            if (lack > 0) return "Este vídeo ocupa ${size(video.size)} y no cabe en el Fire Stick: faltan ${size(lack)} libres."
            retryAt.remove(key)
            lastPlayed[key] = System.currentTimeMillis()
            enqueue(key)
            edit { s -> s.copy(jobs = s.jobs.map { if (it.key == key) it.copy(paused = false) else it }) }
            null
        }.getOrElse { it.message ?: "No se puede abrir el torrent" }
    }

    private fun closeOther(key: String, keepId: String) {
        val id = key.removePrefix(PREFIX).substringBefore('/')
        if (id != keepId && _state.value.jobs.none { it.id == id && it.done }) closeHandle(id)
    }

    /** El reproductor se ha cerrado: la descarga sigue solo si se va a guardar. */
    fun stopPlaying() {
        playing?.let { lastPlayed[it] = System.currentTimeMillis() }
        playing = null
    }

    @Volatile private var server: ServerSocket? = null
    /** Solo cuenta la última petición de cada archivo: al avanzar, la anterior se abandona. */
    private val generation = ConcurrentHashMap<String, AtomicInteger>()

    /** Dirección local que libVLC puede abrir para un vídeo (o subtítulo) de un torrent. */
    fun url(key: String): String? {
        val s = ensureServer() ?: return null
        return "http://127.0.0.1:${s.localPort}/" + key.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
    }

    @Synchronized
    private fun ensureServer(): ServerSocket? {
        server?.let { if (!it.isClosed) return it }
        val s = runCatching { ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")) }.getOrNull() ?: return null
        server = s
        Thread {
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                Thread { runCatching { serve(c) }; runCatching { c.close() } }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
        return s
    }

    private fun serve(client: Socket) {
        client.soTimeout = 30_000
        val input = client.getInputStream()
        val sb = StringBuilder()
        while (!sb.endsWith("\r\n\r\n") && sb.length < 16_000) {
            val b = input.read()
            if (b < 0) return
            sb.append(b.toChar())
        }
        val head = sb.toString()
        val (method, target) = head.lineSequence().first().split(' ').let { it[0] to it.getOrElse(1) { "" } }
        val key = URLDecoder.decode(target.trimStart('/').replace("+", "%2B"), "UTF-8")
        val out = client.getOutputStream()
        fun fail(code: String) = out.write("HTTP/1.1 $code\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())

        val id = key.removePrefix(PREFIX).substringBefore('/')
        val path = key.removePrefix(PREFIX).substringAfter('/')
        val item = item(id) ?: return fail("404 Not Found")
        val video = item.videos.firstOrNull { it.path == path }
        if (video == null && item.videos.none { path in it.subs }) return fail("404 Not Found")
        if (video != null) {
            playing = key
            prepare(key)?.let { lastError = it; playing = null; return fail("507 Insufficient Storage") }
            lastError = null
        }
        val o = openHandle(item)
        val h = o.h
        val entry = o.l.files[o.l.index(path)]
        val size = entry.size
        if (video != null) { want(o, video); h.resume() }

        val range = Regex("(?im)^range:\\s*bytes=(\\d*)-(\\d*)").find(head)
        val from = range?.groupValues?.get(1)?.toLongOrNull() ?: 0
        val to = (range?.groupValues?.get(2)?.toLongOrNull() ?: (size - 1)).coerceAtMost(size - 1)
        if (from >= size) {
            out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$size\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); return
        }
        val offset = entry.offset
        val pieceLen = o.l.pieceLen
        // Un subtítulo que no llega no debe dejar el vídeo esperando.
        if (video == null && !waitPiece(h, ((offset + from) / pieceLen).toInt(), 15_000) { true }) return fail("404 Not Found")

        val status = if (range != null) "206 Partial Content\r\nContent-Range: bytes $from-$to/$size" else "200 OK"
        out.write("HTTP/1.1 $status\r\nAccept-Ranges: bytes\r\nContent-Type: application/octet-stream\r\nContent-Length: ${to - from + 1}\r\nConnection: close\r\n\r\n".toByteArray())
        if (method == "HEAD") return

        val gen = generation.getOrPut(key) { AtomicInteger() }
        val mine = gen.incrementAndGet()
        val lastPiece = ((offset + size - 1) / pieceLen).toInt()
        val firstPiece = ((offset + from) / pieceLen).toInt()
        if (video != null) runCatching {
            // Saltar a este punto: lo que hace falta ahora, delante de todo.
            h.clearPieceDeadlines()
            h.setSequentialRange(firstPiece, lastPiece)
        }
        val ahead = (24L * 1024 * 1024 / pieceLen).toInt().coerceIn(3, 40)
        val file = File(o.dir, path)
        val buf = ByteArray(128 * 1024)
        var pos = from
        var primed = -1
        var raf: RandomAccessFile? = null
        try {
            while (pos <= to) {
                val piece = ((offset + pos) / pieceLen).toInt()
                if (piece != primed) {
                    primed = piece
                    for (k in 0..ahead) {
                        val n = piece + k
                        if (n <= lastPiece && !h.havePiece(n)) h.setPieceDeadline(n, k * 400)
                    }
                    // El índice de muchos vídeos está al final: se pide pronto.
                    if (from == 0L && piece == firstPiece && !h.havePiece(lastPiece)) h.setPieceDeadline(lastPiece, 3000)
                }
                if (!waitPiece(h, piece, Long.MAX_VALUE) { gen.get() == mine && (video == null || playing == key) }) return
                val pieceEnd = (piece + 1) * pieceLen - offset
                val end = minOf(to + 1, pieceEnd)
                val f = raf ?: RandomAccessFile(file, "r").also { raf = it }
                f.seek(pos)
                while (pos < end) {
                    val n = f.read(buf, 0, minOf(buf.size.toLong(), end - pos).toInt())
                    if (n < 0) return
                    out.write(buf, 0, n)
                    pos += n
                }
            }
            out.flush()
        } finally {
            runCatching { raf?.close() }
        }
    }

    private fun waitPiece(h: TorrentHandle, piece: Int, maxMs: Long, wanted: () -> Boolean): Boolean {
        val start = System.currentTimeMillis()
        while (true) {
            if (!h.isValid) return false
            if (h.havePiece(piece)) return true
            if (!wanted() || System.currentTimeMillis() - start > maxMs) return false
            Thread.sleep(80)
        }
    }

    /** Para las pruebas. */
    fun close() {
        timer.shutdownNow(); uploader.shutdownNow(); magnets.shutdownNow()
        runCatching { server?.close() }
        stopSession()
    }
}
