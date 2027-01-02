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
import org.libtorrent4j.swig.address
import org.libtorrent4j.swig.ip_filter
import org.libtorrent4j.swig.settings_pack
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
    /** «Título (Año)» para guardarlo, si se conoce (catálogo). Vacío: se deduce del archivo. */
    val saveAs: String = "",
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
data class TorrentJob(val id: String, val path: String, val done: Boolean = false, val paused: Boolean = false,
    /** Va directamente al disco, a trozos, sin guardarse antes en el Fire Stick. */
    val direct: Boolean = false,
    /** Archivo «.parte» del disco (solo en las directas). */
    val part: String = "",
) {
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
    /** Torrents que se ponen a descargar solos en cuanto se sepa qué traen y a qué carpeta van. */
    val auto: Set<String> = emptySet(),
    /** Lo ya recogido del buzón de Drive (aunque luego se quite de la lista). */
    val collected: Set<String> = emptySet(),
    /**
     * Torrents limpiados de la lista cuyo .torrent sigue en la carpeta del disco («ruta|fecha»), para que no
     * vuelvan a salir. Vacío: aún no se sabe si tienen archivo en el disco.
     */
    val hidden: Map<String, String> = emptyMap(),
) {
    /** Lo ya descargado del todo: todos sus vídeos están guardados y no queda nada en marcha. */
    val finished: List<TorrentItem> get() = items.filter { t ->
        !t.pending && t.videos.isNotEmpty() && jobs.none { it.id == t.id } && t.videos.all { TorrentManager.key(t.id, it.path) in saved }
    }
}

class FileEntry(val path: String, val size: Long, val offset: Long, val pad: Boolean)

/** Datos de un torrent copiados a Kotlin. */
class Layout(val hash: String, val name: String, val pieceLen: Long, val pieces: Int, val files: List<FileEntry>) {
    fun index(path: String) = files.indexOfFirst { it.path == path }.also { check(it >= 0) { "El vídeo ya no está en el torrent" } }
}

/** Estado en vivo de una descarga, para pintarlo en la tele. */
data class TorrentLive(val text: String, val fraction: Float = 0f, val error: Boolean = false,
    /** Ha dejado paso a las demás porque nadie la comparte ahora. */
    val skipped: Boolean = false)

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
    /** Descargar directamente al disco (Ajustes). */
    private val directOn: () -> Boolean = { false },
    private val store: DirectStore? = null,
    private val free: (File, Long, Long) -> Boolean = Punch::free,
) {
    companion object {
        const val PREFIX = "torrent/"
        private const val RESERVE = 400L * 1024 * 1024
        private const val KEEP_MS = 10 * 60_000L
        private const val RETRY_MS = 10 * 60_000L
        /** Si en este tiempo no llega casi nada, se pasa a la siguiente descarga. */
        @Volatile var stallMs = 2 * 60_000L
        private const val STALL_BYTES = 1_000_000L

        /** El gestor en uso (para que el reproductor encuentre la dirección local). */
        @Volatile var current: TorrentManager? = null

        fun isTorrent(path: String) = path.startsWith(PREFIX)
        fun key(id: String, path: String) = "$PREFIX$id/$path"
        /** Motivo de un fallo del disco, en claro. */
        fun reason(e: Throwable): String = when {
            e.message?.contains("denied", true) == true -> "el disco no deja escribir a KITTV"
            e is java.io.IOException -> "el disco no responde (${e.message})"
            else -> e.message ?: e.javaClass.simpleName
        }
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
    /** Lo deducido de cada torrent: leer los nombres de una serie entera es lento en el Fire Stick. */
    private val guesses = java.util.concurrent.ConcurrentHashMap<String, Pair<TorrentItem, String?>>()

    private val lock = Any()
    private var session: SessionManager? = null
    private val handles = ConcurrentHashMap<String, Open>()
    /** Vídeo que se está viendo ahora. */
    @Volatile private var playing: String? = null
    private val lastPlayed = ConcurrentHashMap<String, Long>()
    private val retryAt = ConcurrentHashMap<String, Long>()
    /** Descargas que se pararon (sin usuarios o con error) y cuándo: van detrás de las demás. */
    private val stalledAt = ConcurrentHashMap<String, Long>()
    /** Vigila la descarga en marcha: cuál es, cuánto llevaba recibido y desde cuándo. */
    private var watchKey: String? = null
    private var watchBytes = 0L
    private var watchSince = 0L
    private val fetching = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var uploading: String? = null
    /** Último error al abrir un vídeo, para el reproductor. */
    @Volatile var lastError: String? = null

    private fun daemon(name: String) = java.util.concurrent.ThreadFactory { r -> Thread({ suave { r.run() } }, name).apply { isDaemon = true } }
    private val timer = Executors.newSingleThreadScheduledExecutor(daemon("torrent-pump"))
    private val uploader = Executors.newSingleThreadExecutor(daemon("torrent-save"))
    private val magnets = Executors.newFixedThreadPool(2, daemon("torrent-magnet"))

    init {
        current = this
        timer.execute {
            // Lo que quedó de otra vez y no se va a guardar, fuera.
            if (!saveOn()) edit { it.copy(jobs = emptyList()) }
            val keep = _state.value.jobs.filter { !it.direct }.map { it.id }.toSet()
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
        if (_live.value[key] == l) return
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
    fun destOf(item: TorrentItem): String = knownDest(item) ?: "movies"

    /** Lo elegido o lo que se deduce del nombre; null si hay que preguntar antes de guardar. */
    fun knownDest(item: TorrentItem): String? =
        _state.value.dest[item.id] ?: guesses[item.id]?.takeIf { it.first === item }?.second
            ?: NameParser.guessRole(item.name, item.videos.map { it.path }).also { guesses[item.id] = item to it }

    /** Nombre con el que se guardará en Películas. */
    fun setSaveAs(id: String, name: String) = edit { s -> s.copy(items = s.items.map { if (it.id == id) it.copy(saveAs = name) else it }) }

    fun setDest(id: String, role: String) {
        edit { it.copy(dest = it.dest + (id to role)) }
        startAuto(id)
    }

    /**
     * Añade un .torrent o un enlace magnet (en texto) y, con [down], lo pone a descargar solo.
     * Devuelve lo que ha pasado, para enseñárselo a quien lo ha mandado.
     */
    fun receive(data: ByteArray, role: String?, down: Boolean): Received {
        val t = if (String(data, 0, minOf(8, data.size), Charsets.ISO_8859_1).startsWith("magnet:", true)) addMagnet(String(data, Charsets.UTF_8), role) else addFile(data, role)
        val name = NameParser.printable(t.name)
        if (!t.pending && t.videos.isEmpty()) return Received(t.id, "$name: añadido, pero no trae ningún vídeo.")
        if (!down) return Received(t.id, "Añadido: $name" + if (t.pending) ". La tele está buscando su contenido." else " (${t.videos.size} ${if (t.videos.size == 1) "vídeo" else "vídeos"})")
        if (!saveOn()) return Received(t.id, "Añadido: $name. No se descarga solo porque falta el disco o en Ajustes está «No guardar».")
        edit { it.copy(auto = it.auto + t.id) }
        startAuto(t.id)
        return Received(t.id, when {
            t.id !in _state.value.auto -> "Descargando: $name"
            t.pending -> "Añadido: $name. Se descargará en cuanto la tele encuentre su contenido."
            else -> "Añadido: $name. Di en la tele si es película o serie y empezará a descargarse."
        })
    }

    /** Lo que ha pasado con un torrent recibido, para contarlo a quien lo mandó. */
    class Received(val id: String, val text: String)

    /** Vuelve a buscar el contenido de los enlaces que se quedaron a medias (Fire Stick apagado, nadie compartiendo). */
    fun resumeAuto() = _state.value.items.filter { it.pending && it.id in _state.value.auto }.forEach { resolve(it.id) }

    fun collected(key: String) = key in _state.value.collected
    fun collect(key: String) = edit { it.copy(collected = it.collected + key) }
    /** Hay enlaces marcados para descargar cuyo contenido se está buscando. */
    val resolving get() = fetching.any { it in _state.value.auto }

    /** Está marcado para descargarse y falta saber si es película o serie. */
    fun asks(id: String): Boolean = id in _state.value.auto && item(id)?.let { !it.pending && it.videos.isNotEmpty() && knownDest(it) == null } == true

    /** Pone en la lista de descargas un torrent marcado para ello, si ya se sabe todo lo necesario. */
    private fun startAuto(id: String) {
        val t = item(id) ?: return
        if (id !in _state.value.auto || t.pending || knownDest(t) == null) return
        edit { it.copy(auto = it.auto - id) }
        if (saveOn()) t.videos.map { key(id, it.path) }.filter { it !in _state.value.saved }.forEach { enqueue(it) }
    }

    /** No descargarlo solo (se ha cerrado la pregunta de película o serie). */
    fun noAuto(id: String) = edit { it.copy(auto = it.auto - id) }

    // ---------- Añadir y quitar ----------

    private fun load(bytes: ByteArray): add_torrent_params {
        val ec = error_code()
        val p = add_torrent_params.load_torrent_buffer(byte_vector(bytes), ec)
        require(ec.value() == 0) { "No es un archivo .torrent válido" }
        return p
    }

    /**
     * Copia lo que hace falta del torrent. Los objetos de libtorrent apuntan a memoria que se libera
     * con [p] (y cerraban la app de golpe si se usaban después), así que no se guarda ninguno.
     */
    private fun layout(p: add_torrent_params): Layout {
        val ti = checkNotNull(AddTorrentParams(p).torrentInfo) { "No es un archivo .torrent válido" }
        val fs = ti.files()
        val l = Layout(
            ti.infoHash().toHex(), ti.name(), ti.pieceLength().toLong(), ti.numPieces(),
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
            saveAs = prev?.saveAs.orEmpty(),
            magnet = magnet.ifBlank { prev?.magnet.orEmpty() },
            addedAt = if (diskModified > 0) diskModified else prev?.addedAt ?: parsed.addedAt,
        )
        File(torrentDir, "${item.id}.torrent").writeBytes(bytes)
        edit { s ->
            s.copy(
                items = (s.items.filter { it.id != item.id } + item).sortedByDescending { it.addedAt },
                dest = if (role != null) s.dest + (item.id to role) else s.dest,
                hidden = s.hidden - item.id,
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
                    if (added.id != id) edit { s ->
                        s.copy(
                            items = s.items.filter { it.id != id }, auto = if (id in s.auto) s.auto - id + added.id else s.auto,
                            dest = s.dest[id]?.let { d -> s.dest - id + (added.id to d) } ?: s.dest,
                        )
                    }
                    startAuto(added.id)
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
            val stamp = "${f.path}|${f.modified}"
            if (stamp in _state.value.hidden.values) continue
            runCatching {
                val bytes = read(f.path)
                val id = if (_state.value.hidden.containsValue("")) layout(load(bytes)).hash else ""
                if (_state.value.hidden[id] == "") edit { it.copy(hidden = it.hidden + (id to stamp)) }
                else addFile(bytes, diskPath = f.path, diskModified = f.modified)
            }
        }
        val paths = files.map { it.path }.toSet()
        // Si el archivo se quita (y quizá se vuelve a poner más tarde), deja de estar escondido.
        edit { s -> s.copy(hidden = s.hidden.filterValues { it.substringBeforeLast('|', "") in paths }) }
        _state.value.items.filter { it.diskPath.isNotBlank() && it.diskPath !in paths }.forEach { remove(it.id) }
    }

    /** Quita un torrent de la lista y borra lo descargado en el Fire Stick (lo guardado en el disco no se toca). */
    fun remove(id: String) {
        val parts = _state.value.jobs.filter { it.id == id && it.direct }
        edit { s ->
            s.copy(items = s.items.filter { it.id != id }, jobs = s.jobs.filter { it.id != id }, dest = s.dest - id, auto = s.auto - id, saved = s.saved.filterKeys { !it.startsWith("$PREFIX$id/") })
        }
        val gone = parts
        timer.execute { gone.forEach { dropDirect(it) } }
        wipe(File(torrentDir, "$id.torrent"))
        _live.value.keys.filter { it == id || it.startsWith("$PREFIX$id/") }.forEach { show(it, null) }
        timer.execute { closeHandle(id) }
    }

    /** Quita de la lista lo ya descargado. No borra ningún archivo del disco, ni los vídeos ni los .torrent. */
    fun clearFinished(): Int {
        val done = _state.value.finished
        for (t in done) {
            remove(t.id)
            edit { it.copy(hidden = it.hidden + (t.id to if (t.diskPath.isBlank()) "" else "${t.diskPath}|${t.diskModified}")) }
        }
        return done.size
    }

    /** Cancela la descarga de un vídeo y borra lo que hubiera en el Fire Stick. */
    fun cancel(key: String) {
        val job = _state.value.jobs.firstOrNull { it.key == key }
        edit { s -> s.copy(jobs = s.jobs.filter { it.key != key }) }
        stalledAt.remove(key)
        show(key, null)
        timer.execute { if (job?.direct == true) dropDirect(job) else dropData(key) }
    }

    // ---------- Lista de descargas ----------

    /** Pone un vídeo al final de la lista. */
    fun enqueue(key: String) {
        val (item, video) = find(key) ?: return
        retryAt.remove(key)
        edit { s -> if (s.jobs.any { it.key == key }) s else s.copy(jobs = s.jobs + TorrentJob(item.id, video.path, direct = canDirect())) }
    }

    fun setPaused(key: String, paused: Boolean) {
        retryAt.remove(key)
        stalledAt.remove(key)
        show(key, TorrentLive(if (paused) "En pausa" else "En espera", _live.value[key]?.fraction ?: 0f))
        edit { s -> s.copy(jobs = s.jobs.map { if (it.key == key) it.copy(paused = paused) else it }) }
    }

    /** Para, o pone otra vez en marcha, todo lo que quede por bajar. De una vez: con series enteras son cientos. */
    fun pauseAll(paused: Boolean) {
        val todo = _state.value.jobs.filter { !it.done && it.paused != paused }.mapTo(HashSet()) { it.key }
        retryAt.keys.removeAll(todo)
        stalledAt.keys.removeAll(todo)
        synchronized(this) {
            _live.value = _live.value + todo.associateWith { TorrentLive(if (paused) "En pausa" else "En espera", _live.value[it]?.fraction ?: 0f) }
        }
        edit { s -> s.copy(jobs = s.jobs.map { if (it.key in todo) it.copy(paused = paused) else it }) }
    }

    /** Pasa una descarga al primer puesto. */
    fun moveFirst(key: String) { stalledAt.remove(key); first(key) }
    private fun first(key: String) = edit { s -> s.copy(jobs = s.jobs.sortedBy { if (it.key == key) 0 else 1 }) }

    /** Vuelve a intentar ya una descarga o un guardado que ha fallado. */
    fun retry(key: String) { retryAt.remove(key); stalledAt.remove(key); show(key, null) }

    /** El archivo guardado ya no está en el disco. */
    fun forgetSaved(key: String) = edit { it.copy(saved = it.saved - key) }

    /** Archivos borrados del disco: sus torrents ya no los tienen guardados. */
    fun forgetFiles(paths: Set<String>) = edit { s -> s.copy(saved = s.saved.filterValues { it !in paths }) }

    // ---------- Sesión de torrent ----------

    private fun startSession(): SessionManager = synchronized(lock) {
        session?.let { return it }
        val sp = SettingsPack()
            .connectionsLimit(60)
            .maxQueuedDiskBytes(4 * 1024 * 1024)
            .activeDownloads(2)
            .uploadRateLimit(256 * 1024)
            .alertQueueSize(500)
            // No soltar a los demás en los ratos en que no se les pide nada (tardaría un minuto en volver).
            .setBoolean(settings_pack.bool_types.close_redundant_connections.swigValue(), false)
            // Al reanudar tras una pausa, volver pronto con los mismos usuarios (de serie, un minuto).
            .setInteger(settings_pack.int_types.min_reconnect_time.swigValue(), 5)
            // Aquí libtorrent no ve los certificados del sistema y rechazaría todo lo que va por https
            // (Internet Archive). Los datos se comprueban igual, trozo a trozo, con su huella.
            .setBoolean(settings_pack.bool_types.validate_https_trackers.swigValue(), false)
        val s = SessionManager(false)
        // Lectura y escritura normales: el modo por defecto (mmap) cambia el control de errores de
        // memoria del sistema y puede cerrar la app de golpe.
        suave { s.start(SessionParams(sp).apply { setPosixDiskIO() }) }
        session = s
        s
    }

    // ---------- Descarga directa al disco ----------

    /** Sesión aparte que no comparte: lo que llega se libera enseguida y no se podría volver a leer. */
    private var directSession: SessionManager? = null
    @Volatile private var direct: DirectDownload? = null
    @Volatile private var directKey: String? = null
    private val directLock = Any()

    private fun canDirect() = saveOn() && directOn() && store != null

    /** Pasa a descarga directa un vídeo que no cabe entero en el Fire Stick. En el hilo de [timer]. */
    private fun toDirect(key: String): Boolean {
        if (!saveOn() || store == null) return false
        edit { s -> s.copy(jobs = s.jobs.map { if (it.key == key) it.copy(direct = true, done = false, part = "") else it }) }
        dropData(key)
        retryAt.remove(key)
        return true
    }

    private fun directSession(): SessionManager = synchronized(lock) {
        directSession?.let { return it }
        val sp = SettingsPack()
            .connectionsLimit(60)
            .maxQueuedDiskBytes(4 * 1024 * 1024)
            .alertQueueSize(500)
            // No soltar a los demás en los ratos en que no se les pide nada (tardaría un minuto en volver).
            .setBoolean(settings_pack.bool_types.close_redundant_connections.swigValue(), false)
            // Aquí libtorrent no ve los certificados del sistema y rechazaría todo lo que va por https
            // (Internet Archive). Los datos se comprueban igual, trozo a trozo, con su huella.
            .setBoolean(settings_pack.bool_types.validate_https_trackers.swigValue(), false)
            .setInteger(settings_pack.int_types.unchoke_slots_limit.swigValue(), 0)
            .setInteger(settings_pack.int_types.allowed_fast_set_size.swigValue(), 0)
            // Al reabrir el torrent (por tandas), volver pronto con los mismos usuarios.
            .setInteger(settings_pack.int_types.min_reconnect_time.swigValue(), 5)
        SessionManager(false).also {
            suave { it.start(SessionParams(sp).apply { setPosixDiskIO() }) }
            // libtorrent se salta el límite de envíos con la red de casa: quitar ese trato aparte.
            it.swig().set_peer_class_filter(ip_filter().apply {
                val err = error_code()
                // 1 = solo la clase general, la que sí respeta el límite.
                add_rule(address.from_string("0.0.0.0", err), address.from_string("255.255.255.255", err), 1)
                add_rule(address.from_string("::", err), address.from_string("ffff:ffff:ffff:ffff:ffff:ffff:ffff:ffff", err), 1)
            })
            directSession = it
        }
    }

    private fun haveFile(job: TorrentJob) = File(torrentDir, job.key.hashCode().toUInt().toString() + "-${job.id}.trozos")
    private fun subsDir(job: TorrentJob) = File(haveFile(job).path + ".subs")
    private fun directDir(id: String) = File(tmpDir, "directo-$id")

    /** Abre (o devuelve) la descarga directa de un vídeo. Solo hay una a la vez. */
    private fun openDirect(job: TorrentJob): DirectDownload = synchronized(directLock) {
        direct?.takeIf { directKey == job.key && it.error == null }?.let { return it }
        closeDirect()
        val (item, video) = find(job.key) ?: error("Ese vídeo ya no está en la lista")
        val space = DirectDownload.missing(tmpDir.usableSpace)
        check(space <= 0) { "Libera ${size(space)} en el Fire Stick para poder descargar" }
        val raw = load(File(torrentDir, "${item.id}.torrent").readBytes())
        val l = layout(raw)
        val p = { AddTorrentParams(raw).also { addMagnetPeers(it, item) } }
        val disk = store!!.open(item, video, destOf(item), job.part)
        if (disk.part != job.part) edit { s -> s.copy(jobs = s.jobs.map { if (it.key == job.key) it.copy(part = disk.part) else it }) }
        // Carpeta nueva cada vez: lo que no llegó al disco se vuelve a pedir.
        val d = DirectDownload(directSession(), p, l, video, File(directDir(item.id), System.nanoTime().toString()), haveFile(job), disk, free)
        direct = d
        directKey = job.key
        watchKey = null
        d.start()
        d
    }

    private fun closeDirect() = synchronized(directLock) {
        direct?.close()
        directKey?.let { k -> wipe(directDir(k.removePrefix(PREFIX).substringBefore('/'))) }
        direct = null
        directKey = null
    }

    /** Quita los restos de una descarga directa; si no llegó a guardarse, también el archivo a medias. */
    private fun dropDirect(job: TorrentJob) {
        if (directKey == job.key) closeDirect()
        wipe(haveFile(job))
        wipe(subsDir(job))
        if (job.part.isNotBlank() && job.key !in _state.value.saved) runCatching { store?.discard(job.part) }
    }

    private fun driveDirect(job: TorrentJob, watching: Boolean) {
        val d = openDirect(job)
        if (!watching) d.head = -1
        d.error?.let { why ->
            closeDirect()
            retryAt[job.key] = System.currentTimeMillis() + 60_000
            stalledAt[job.key] = System.currentTimeMillis()
            show(job.key, TorrentLive("Descarga parada: $why", d.fraction, error = true))
            return
        }
        if (d.done) {
            // Apartar los subtítulos: su carpeta se vacía al empezar otra descarga.
            d.subs.forEach { (f, path) -> runCatching { f.copyTo(File(subsDir(job), path), overwrite = true) } }
            edit { s -> s.copy(jobs = s.jobs.map { if (it.key == job.key) it.copy(done = true) else it }) }
            show(job.key, TorrentLive("Descargado", 1f))
        } else {
            show(job.key, TorrentLive(d.text, d.fraction))
            if (!watching) checkStall(job, d.moved, d.fraction)
        }
    }

    /** Si la descarga [job] lleva un rato sin recibir casi nada y hay otras esperando, les deja el sitio. */
    private fun checkStall(job: TorrentJob, bytes: Long, fraction: Float) {
        val now = System.currentTimeMillis()
        if (watchKey != job.key || bytes < watchBytes) { watchKey = job.key; watchBytes = bytes; watchSince = now; return }
        if (bytes - watchBytes >= STALL_BYTES) { watchBytes = bytes; watchSince = now; stalledAt.remove(job.key); return }
        if (now - watchSince < stallMs) return
        watchKey = null
        if (_state.value.jobs.none { it.key != job.key && !it.done && !it.paused && (retryAt[it.key] ?: 0) < now }) return
        stalledAt[job.key] = now
        show(job.key, TorrentLive("", fraction, skipped = true))
    }

    /** Da su nombre definitivo a una descarga directa completa. */
    private fun finishDirect(job: TorrentJob) {
        val (_, video) = find(job.key) ?: return
        uploading = job.key
        uploader.execute {
            runCatching {
                val subs = video.subs.map { File(subsDir(job), it) to it }.filter { it.first.exists() }
                store!!.finish(job.part, subs)
            }.onSuccess { path ->
                edit { it.copy(saved = it.saved + (job.key to path)) }
                show(job.key, null)
                runCatching { onSaved(job.key, path) }
            }.onFailure {
                retryAt[job.key] = System.currentTimeMillis() + 60_000
                show(job.key, TorrentLive("No se ha podido guardar ${video.path.substringAfterLast('/')}: ${reason(it)}", 1f, error = true))
            }
            uploading = null
        }
    }

    private fun addMagnetPeers(p: AddTorrentParams, item: TorrentItem) {
        if (item.magnet.isNotBlank()) runCatching {
            val m = AddTorrentParams.parseMagnetUri(item.magnet)
            p.trackers = (p.trackers + m.trackers).distinct()
            p.setTrackerTiers(p.trackers.map { 0 })
            p.peers(p.peers() + m.peers())
        }
    }

    private fun stopSession() = synchronized(lock) {
        directSession?.let { s -> runCatching { s.stop() } }
        directSession = null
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
        addMagnetPeers(p, item)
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
            // Las que se pararon, detrás: primero la que lleva más tiempo sin probarse.
            else -> jobs.filter { !it.done && !it.paused && (retryAt[it.key] ?: 0) < now }.minByOrNull { stalledAt[it.key] ?: 0 }
        }
        if (current == null || current == watching) watchKey = null
        if (current != null) runCatching {
            if (current.direct) driveDirect(current, current == watching) else drive(current, current == watching)
        }.onFailure {
            retryAt[current.key] = now + 60_000
            stalledAt[current.key] = now
            show(current.key, TorrentLive(it.message ?: "Error en la descarga", error = true))
        }
        // Al acabar se queda abierta hasta guardar, por los subtítulos.
        if (direct != null && directKey != current?.key && jobs.none { it.key == directKey && it.done }) closeDirect()
        for ((id, h) in handles) if (id != current?.id || current.direct) runCatching { h.h.pause() }
        for (j in jobs) if (!j.done && j != current && _live.value[j.key]?.error != true) {
            val f = _live.value[j.key]?.fraction ?: 0f
            val skipped = !j.paused && stalledAt.containsKey(j.key)
            show(j.key, TorrentLive(if (j.paused) "En pausa" else if (skipped) "${(f * 100).toInt()} % · Nadie lo comparte ahora. Se probará otra vez después de las demás." else "En espera", f, skipped = skipped))
        }

        if (saveOn() && uploading == null) {
            jobs.firstOrNull { it.direct && it.done && it.key != play && it.key !in _state.value.saved && (retryAt[it.key] ?: 0) < now }?.let { finishDirect(it) }
            if (uploading == null) jobs.firstOrNull { !it.direct && it.done && !it.paused && it.key !in _state.value.saved && (retryAt[it.key] ?: 0) < now }?.let { startUpload(it) }
        }
        val busy = current != null || uploading != null
        if (busy != wasBusy) { wasBusy = busy; onBusy(busy) }
        if ((session != null || directSession != null) && jobs.isEmpty() && play == null && fetching.isEmpty()) stopSession()
    }

    /** Hace avanzar una descarga y actualiza su estado. */
    private fun drive(job: TorrentJob, watching: Boolean) {
        val (item, video) = find(job.key) ?: run { cancel(job.key); return }
        val fresh = handles[item.id]?.isValid != true
        val o = openHandle(item)
        val h = o.h
        if (!watching && !fresh && missingSpace(job.key, video.size) > 0) {
            if (toDirect(job.key)) { show(job.key, TorrentLive("Conectando…")); return }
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
        // Mientras comprueba lo que ya tenía no recibe nada, pero no está parada.
        if (st.state().name.startsWith("CHECKING")) watchKey = null
        else if (!watching) checkStall(job, st.totalPayloadDownload(), f)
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
                show(job.key, TorrentLive("No se ha podido guardar: " + reason(it), 1f, error = true))
            }
            uploading = null
        }
    }

    // ---------- Reproducción ----------

    /** Comprueba que el vídeo cabe y lo pone en marcha. Devuelve el motivo si no se puede. */
    fun prepare(key: String): String? {
        val (item, video) = find(key) ?: return "Ese vídeo ya no está en la lista"
        val now = _state.value.jobs.firstOrNull { it.key == key }
        if (now?.direct ?: canDirect()) return runCatching {
            retryAt.remove(key)
            stalledAt.remove(key)
            lastPlayed[key] = System.currentTimeMillis()
            enqueue(key)
            edit { s -> s.copy(jobs = s.jobs.map { if (it.key == key) it.copy(paused = false) else it }) }
            val space = DirectDownload.missing(tmpDir.usableSpace)
            if (space > 0) "Libera ${size(space)} en el Fire Stick para poder verlo" else null
        }.getOrElse { it.message ?: "No se puede abrir el torrent" }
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
            if (lack > 0 && saveOn() && store != null) {
                enqueue(key)
                timer.submit { toDirect(key) }.get(20, TimeUnit.SECONDS)
                return prepare(key)
            }
            if (lack > 0) return "Este vídeo ocupa ${size(video.size)} y no cabe en el Fire Stick: faltan ${size(lack)} libres."
            retryAt.remove(key)
            stalledAt.remove(key)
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
        val job = _state.value.jobs.firstOrNull { it.key == key || (video == null && it.direct && it.id == id) }
        if (job?.direct == true) {
            if (video == null) {
                val end = System.currentTimeMillis() + 15_000
                var f = direct?.sub(path)
                while (f == null && System.currentTimeMillis() < end) { Thread.sleep(200); f = direct?.sub(path) }
                val b = f?.readBytes() ?: return fail("404 Not Found")
                out.write("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray())
                out.write(b)
                return
            }
            serveDirect(job, video, head, method, out)
            return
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

    /** Como [serve], pero leyendo del disco lo que la descarga directa ya ha escrito. */
    private fun serveDirect(job: TorrentJob, video: TorrentVideo, head: String, method: String, out: java.io.OutputStream) {
        val key = job.key
        val size = video.size
        val range = Regex("(?im)^range:\\s*bytes=(\\d*)-(\\d*)").find(head)
        val from = range?.groupValues?.get(1)?.toLongOrNull() ?: 0
        val to = (range?.groupValues?.get(2)?.toLongOrNull() ?: (size - 1)).coerceAtMost(size - 1)
        if (from >= size) {
            out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$size\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); return
        }
        val l = layout(load(File(torrentDir, "${job.id}.torrent").readBytes()))
        val offset = l.files[l.index(video.path)].offset
        fun job() = _state.value.jobs.firstOrNull { it.key == key }
        if (!job.done) try { openDirect(job()!!) } catch (e: Exception) {
            lastError = reason(e).replaceFirstChar { it.uppercase() }
            out.write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); return
        }
        val status = if (range != null) "206 Partial Content\r\nContent-Range: bytes $from-$to/$size" else "200 OK"
        out.write("HTTP/1.1 $status\r\nAccept-Ranges: bytes\r\nContent-Type: application/octet-stream\r\nContent-Length: ${to - from + 1}\r\nConnection: close\r\n\r\n".toByteArray())
        if (method == "HEAD") return
        val gen = generation.getOrPut(key) { AtomicInteger() }
        val mine = gen.incrementAndGet()
        val buf = ByteArray(128 * 1024)
        var pos = from
        var r: DirectReader? = null
        try {
            while (pos <= to) {
                val piece = ((offset + pos) / l.pieceLen).toInt()
                while (true) {
                    if (gen.get() != mine || playing != key) return
                    val j = job() ?: return
                    if (j.done) break
                    val d = direct?.takeIf { directKey == key }
                    if (d != null) { d.head = piece; if (d.has(piece)) break }
                    Thread.sleep(60)
                }
                val end = minOf(to + 1, (piece + 1) * l.pieceLen - offset)
                val f = r ?: store!!.reader(job()!!.part).also { r = it }
                while (pos < end) {
                    val n = f.read(pos, buf, minOf(buf.size.toLong(), end - pos).toInt())
                    if (n <= 0) return
                    out.write(buf, 0, n)
                    pos += n
                }
            }
            out.flush()
        } finally {
            runCatching { r?.close() }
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
        closeDirect()
        stopSession()
    }
}

/**
 * Hace algo con menos prioridad que la pantalla, para que las descargas no dejen sin respuesta al mando.
 * Los hilos que se crean dentro (los de libtorrent) la heredan. Fuera de Android no hace nada.
 */
internal fun <T> suave(f: () -> T): T {
    val before = runCatching { android.os.Process.getThreadPriority(0) }.getOrNull()
    runCatching { android.os.Process.setThreadPriority(5) }
    try { return f() } finally { if (before != null) runCatching { android.os.Process.setThreadPriority(before) } }
}
