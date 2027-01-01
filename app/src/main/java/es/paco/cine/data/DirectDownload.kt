package es.paco.cine.data

import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.swig.bitfield
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.util.BitSet

/** Libera el espacio de un tramo de un archivo (cpp/punch.c). */
object Punch {
    private val loaded = runCatching { System.loadLibrary("kittvpunch") }.isSuccess
    private external fun punch(path: String, offset: Long, length: Long): Int
    fun free(f: File, offset: Long, length: Long): Boolean =
        loaded && runCatching { punch(f.path, offset, length) == 0 }.getOrDefault(false)
}

/** El disco, para la descarga directa: el vídeo se escribe a trozos en un archivo «.parte». */
interface DirectStore {
    /** Abre el archivo a medias [part], o crea uno nuevo si está vacío o ya no existe. */
    fun open(item: TorrentItem, video: TorrentVideo, role: String, part: String): DirectFile
    fun reader(part: String): DirectReader
    /** Le pone su nombre definitivo y copia los subtítulos. Devuelve la ruta. */
    fun finish(part: String, subs: List<Pair<File, String>>): String
    /** Borra un archivo a medias (solo «.parte»). */
    fun discard(part: String)
}

interface DirectFile : Closeable {
    val part: String
    /** Es nuevo: no vale nada de lo que se creyera escrito. */
    val fresh: Boolean
    fun write(pos: Long, buf: ByteArray, len: Int)
}

interface DirectReader : Closeable {
    fun read(pos: Long, buf: ByteArray, len: Int): Int
}

/**
 * Descarga un vídeo de un torrent directamente al disco, sin que tenga que caber en el Fire Stick.
 *
 * Se piden pocos trozos cada vez. Cada uno llega al Fire Stick, se comprueba, se escribe en su sitio
 * del archivo del disco y se libera aquí. Como lo descargado no se queda, no se puede compartir
 * con otros: la sesión que se le pasa no debe subir nada.
 *
 * Si el Fire Stick no sabe liberar un tramo de un archivo ([free] falla), lo ya copiado se acumula
 * hasta un tope; entonces se cierra el torrent, se vacía el archivo local y se sigue (por tandas).
 */
class DirectDownload(
    private val session: SessionManager,
    /** Datos para abrir el torrent; se piden de nuevo cada vez que se reabre. */
    private val newParams: () -> AddTorrentParams,
    private val layout: Layout,
    private val video: TorrentVideo,
    private val dir: File,
    /** Qué trozos están ya en el disco, para seguir otro día. */
    private val haveFile: File,
    private val disk: DirectFile,
    private val free: (File, Long, Long) -> Boolean,
) {
    companion object {
        const val WINDOW = 64L * 1024 * 1024
        /** Con menos sitio libre que esto en el Fire Stick no se empieza. */
        private const val MIN_FREE = 150_000_000L
        /** Lo más que se acumula en el Fire Stick si no sabe liberar trozo a trozo. */
        @Volatile var maxPile = 400_000_000L
        /** Lo que falta por liberar en el Fire Stick para poder descargar (0 o menos: hay sitio). */
        fun missing(usable: Long) = MIN_FREE - usable
    }

    private val entry = layout.files[layout.index(video.path)]
    private val pieceLen = layout.pieceLen
    val first = (entry.offset / pieceLen).toInt()
    val last = ((entry.offset + entry.size - 1) / pieceLen).toInt()
    private val total = last - first + 1
    private val written: BitSet =
        if (disk.fresh) BitSet() else runCatching { BitSet.valueOf(haveFile.readBytes()) }.getOrDefault(BitSet())
    private val asked = LinkedHashSet<Int>()
    private val local = File(dir, video.path)

    /** Trozo por el que va el reproductor, o -1 si no se está viendo. */
    @Volatile var head = -1
    @Volatile var error: String? = null; private set
    @Volatile var done = false; private set
    @Volatile var text = "Conectando…"; private set
    @Volatile private var closed = false
    /** Máximo que ha llegado a ocupar en el Fire Stick (para las pruebas). */
    @Volatile var maxLocal = 0L; private set
    /** Veces que se ha vaciado el archivo local (para las pruebas). */
    @Volatile var rounds = 0; private set
    /** Copiado al disco pero aún ocupando sitio aquí. */
    private var stuck = 0L
    /** Lo que se va recibiendo y copiando: si no crece, la descarga está parada. */
    @Volatile var moved = 0L; private set
    private var handle: TorrentHandle? = null

    val fraction: Float get() = synchronized(written) { written.cardinality() }.toFloat() / total
    fun has(piece: Int) = synchronized(written) { written.get(piece) }

    private val thread = Thread({ runCatching { suave { run() } }.onFailure { if (!closed) error = TorrentManager.reason(it) }; finish() }, "torrent-direct").apply { isDaemon = true }
    fun start() = thread.start()

    /** Para y espera a que termine de escribir lo que tenga entre manos. */
    fun close() {
        closed = true
        thread.join(15_000)
    }

    private fun closeTorrent() {
        handle?.let { h ->
            runCatching { session.remove(h) }
            for (i in 0 until 40) { if (runCatching { !h.isValid }.getOrDefault(true)) break; Thread.sleep(50) }
        }
        handle = null
    }

    private fun finish() {
        closeTorrent()
        runCatching { disk.close() }
    }

    private fun run() {
        if (synchronized(written) { written.cardinality() } == total) { done = true; return }
        haveFile.parentFile?.mkdirs()
        local.parentFile?.mkdirs()
        while (!closed && !done) round()
    }

    /** Abre el torrent y descarga hasta acabar o hasta que haya que vaciar el archivo local. */
    private fun round() {
        val params = newParams()
        // Al volver a abrirlo, vaciar el archivo suelta todo lo que ocupaba.
        if (local.exists()) RandomAccessFile(local, "rw").use { it.setLength(0) }
        stuck = 0
        asked.clear()

        val pieces = layout.pieces
        val prios = Array(pieces) { Priority.IGNORE }
        for (s in video.subs) {
            val e = layout.files[layout.index(s)]
            for (i in (e.offset / pieceLen).toInt()..((e.offset + e.size - 1) / pieceLen).toInt()) prios[i] = Priority.TOP_PRIORITY
        }
        for (i in first..last) if (has(i)) prios[i] = Priority.IGNORE
        // Pedir ya los primeros: si al conectar no se pide nada, los demás usuarios creen que está
        // todo descargado y cortan (y no dejan volver hasta pasado un minuto).
        val usable = dir.usableSpace
        val room = if (usable > 400_000_000L) WINDOW else WINDOW / 4
        val window = (room / pieceLen).toInt().coerceAtLeast(4)
        for (i in order(head)) {
            if (asked.size >= window) break
            if (!has(i) && asked.add(i)) prios[i] = Priority.DEFAULT
        }
        params.savePath = dir.path
        params.filePriorities(Array(layout.files.size) { i ->
            when (layout.files[i].path) { video.path -> Priority.DEFAULT; in video.subs -> Priority.TOP_PRIORITY; else -> Priority.IGNORE }
        })
        // Solo se dan por hechos los trozos que son enteros del vídeo; los de los bordes llevan
        // también un pedazo de otro archivo que aquí no está.
        val have = bitfield(pieces, false)
        for (i in first..last) if (has(i) && i * pieceLen >= entry.offset && (i + 1) * pieceLen <= entry.offset + entry.size) have.set_bit(i)
        if (!have.none_set()) {
            params.swig().set_have_pieces(have)
            // Archivo hueco del tamaño final: no ocupa, y libtorrent acepta lo que ya está en el disco.
            // (Solo entonces: si existe y no se tiene nada, lo comprobaría entero antes de empezar.)
            RandomAccessFile(local, "rw").use { it.setLength(entry.size) }
        }
        params.setFlags(TorrentFlags.UPDATE_SUBSCRIBE.or_(TorrentFlags.PAUSED))
        val hash = Sha1Hash.parseHex(layout.hash)
        session.swig().async_add_torrent(params.swig())
        var h: TorrentHandle? = null
        for (i in 0 until 100) { h = session.find(hash); if (h != null && h.isValid) break; Thread.sleep(50) }
        val t = h?.takeIf { it.isValid } ?: error("No se ha podido abrir el torrent")
        handle = t
        t.prioritizePieces(prios)
        // No arrancar hasta que las prioridades estén puestas, o empezaría a bajar todo.
        for (i in 0 until 100) { if (t.piecePriorities().contentEquals(prios)) break; Thread.sleep(50) }
        t.resume()

        val buf = ByteArray(pieceLen.toInt())
        val maxStuck = (usable - 2 * room - 50_000_000L).coerceIn(room, maxOf(room, maxPile))
        var drainUntil = 0L
        var lastHead = -2
        var shownAt = 0L
        var received = 0L
        while (!closed) {
            val st = t.status(TorrentHandle.QUERY_PIECES)
            st.totalPayloadDownload().let { if (it > received) moved += it - received; received = it }
            val bits = st.pieces()
            val have1 = if (bits.size() > 0) (first..last).filter { bits.getBit(it) && !has(it) } else emptyList()
            maxLocal = maxOf(maxLocal, have1.size * pieceLen + stuck)
            // De uno en uno, y primero el que espera el reproductor; entre medias se van pidiendo más.
            val from = head
            have1.minByOrNull { if (from in 0..it) it - from else it + pieces }?.let { i ->
                move(i, buf)
                asked.remove(i)
            }
            if (synchronized(written) { written.cardinality() } == total) {
                // Los subtítulos son pequeños: darles un momento si faltan.
                val end = System.currentTimeMillis() + 20_000
                while (!closed && System.currentTimeMillis() < end && readySubs(t).size < video.subs.size) Thread.sleep(200)
                subs = readySubs(t)
                done = true
                return
            }
            if (stuck > maxStuck) {
                // Vaciar: antes, un momento para que lleguen los trozos que ya vienen de camino.
                val now = System.currentTimeMillis()
                if (drainUntil == 0L) drainUntil = now + 8_000
                if (have1.isEmpty() && (asked.isEmpty() || now > drainUntil)) {
                    closeTorrent()
                    rounds++
                    // Que los demás vean cerrada la conexión antes de volver, o rechazarían la nueva.
                    Thread.sleep(1500)
                    return
                }
                text = "${(fraction * 100).toInt()} % · copiando al disco y haciendo sitio…"
                if (have1.isEmpty()) Thread.sleep(80)
                continue
            }
            val hd = head
            val jumped = hd != lastHead && hd >= 0 && (lastHead < 0 || hd < lastHead || hd > lastHead + 2)
            lastHead = hd
            // Si ha saltado a otro punto, lo pedido para otro sitio se suelta (después de pedir lo nuevo).
            val old = if (jumped) asked.filter { it !in hd..hd + window && it != last } else emptyList()
            asked.removeAll(old.toSet())
            var n = 0
            if (jumped) for (i in (hd..minOf(hd + 12, last)) + last) if (i in asked) { t.piecePriority(i, Priority.SIX); t.setPieceDeadline(i, 300 * n++) }
            for (i in order(hd)) {
                if (asked.size >= window) break
                if (has(i) || !asked.add(i)) continue
                t.piecePriority(i, if (hd >= 0) Priority.SIX else Priority.DEFAULT)
                if (hd >= 0 && (i in hd..hd + 12 || i == last)) t.setPieceDeadline(i, 300 * n++)
            }
            old.filter { it !in asked }.forEach { t.resetPieceDeadline(it); t.piecePriority(it, Priority.IGNORE) }
            val now = System.currentTimeMillis()
            if (now - shownAt > 900) {
                shownAt = now
                val pct = "${(fraction * 100).toInt()} % · "
                val users = st.numPeers()
                text = pct + if (users == 0) "buscando usuarios que lo compartan…"
                else String.format(java.util.Locale("es"), "%.1f MB/s", st.downloadPayloadRate() / 1e6) + " · $users usuarios"
            }
            if (have1.isEmpty()) Thread.sleep(80)
        }
    }

    /** Orden de descarga: desde donde va el vídeo hasta el final y luego lo que falte del principio. */
    private fun order(hd: Int): Sequence<Int> = sequence {
        val start = if (hd in first..last) hd else first
        yield(start)
        // El índice de muchos vídeos está al final.
        yield(last)
        yieldAll(start..last)
        yieldAll(first until start)
    }

    /** Pasa un trozo del Fire Stick al disco y libera su sitio. */
    private fun move(i: Int, buf: ByteArray) {
        val a = maxOf(0L, i * pieceLen - entry.offset)
        val b = minOf(entry.size, (i + 1) * pieceLen - entry.offset)
        val len = (b - a).toInt()
        RandomAccessFile(local, "r").use { it.seek(a); it.readFully(buf, 0, len) }
        disk.write(a, buf, len)
        moved += len
        val bytes = synchronized(written) { written.set(i); written.toByteArray() }
        val tmp = File(haveFile.path + ".tmp")
        tmp.writeBytes(bytes)
        tmp.renameTo(haveFile)
        if (!free(local, a, len.toLong())) stuck += len
    }

    /** Subtítulos que han llegado enteros: archivo → ruta en el torrent. */
    @Volatile var subs: List<Pair<File, String>> = emptyList(); private set
    private fun readySubs(t: TorrentHandle): List<Pair<File, String>> {
        val got = t.fileProgress()
        return video.subs.filter { got[layout.index(it)] >= layout.files[layout.index(it)].size }.map { File(dir, it) to it }
    }

    /** Un subtítulo del torrent, si ya ha llegado entero. */
    fun sub(path: String): File? = runCatching {
        (if (done) subs else handle?.let { readySubs(it) }.orEmpty()).firstOrNull { it.second == path }?.first
    }.getOrNull()
}
