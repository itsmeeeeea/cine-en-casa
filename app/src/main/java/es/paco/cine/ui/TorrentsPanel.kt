package es.paco.cine.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import es.paco.cine.data.NameParser
import es.paco.cine.data.TorrentItem
import es.paco.cine.data.TorrentLive
import es.paco.cine.data.TorrentManager
import es.paco.cine.data.TorrentState
import es.paco.cine.data.TorrentVideo

/** Lo que se puede hacer desde la lista. Las preguntas (borrar, quitar, ¿película o serie?) las pone quien la usa. */
interface TorrentsAcciones {
    fun ver(t: TorrentItem, v: TorrentVideo)
    fun descargar(t: TorrentItem, keys: List<String>)
    fun pausar(keys: List<String>, pausa: Boolean)
    fun pausarTodas(pausa: Boolean)
    fun reintentar(keys: List<String>)
    fun primero(keys: List<String>)
    fun cancelar(t: TorrentItem, key: String)
    fun destino(t: TorrentItem)
    fun buscar(t: TorrentItem)
    fun quitar(t: TorrentItem)
    fun borrar(t: TorrentItem, v: TorrentVideo)
    fun limpiar()
}

/** Dónde está el mando en Torrents. [dentro]: «lista» (los vídeos del torrent) o la clave de un vídeo. */
class EstadoTorrents {
    val panel = EstadoAjustes()
    var dentro by mutableStateOf("")
    /** Posición en la lista de vídeos, para volver a ella. */
    var antes = 0

    fun entrar(donde: String) { if (dentro == "lista") antes = panel.opcion; dentro = donde; panel.opcion = 0 }

    /** Atrás: sube un nivel. False si ya no queda ninguno. */
    fun atras(): Boolean = when {
        panel.zona == EstadoAjustes.Zona.Opciones && dentro.startsWith(TorrentManager.PREFIX) -> { dentro = "lista"; panel.opcion = antes; true }
        panel.zona == EstadoAjustes.Zona.Opciones && dentro.isNotEmpty() -> { dentro = ""; panel.opcion = 0; true }
        panel.zona == EstadoAjustes.Zona.Menu -> false
        else -> panel.atras()
    }
}

/** Lo que no cambia de un torrent, ya preparado. */
private class Textos(val t: TorrentItem) {
    val nombre = NameParser.printable(t.name)
    val keys = t.videos.map { TorrentManager.key(t.id, it.path) }
    val peso = TorrentManager.size(t.videos.sumOf { it.size })
    /** Los capítulos suelen empezar todos igual: se enseña solo lo que los distingue, que es lo que cabe. */
    val nombres by lazy {
        val todos = t.videos.map { NameParser.printable(NameParser.baseNameIfVideo(it.path.substringAfterLast('/'))) }
        val comun = if (todos.size < 2) 0 else todos.reduce { x, y -> x.commonPrefixWith(y) }.indexOfLast { it in " ._-" } + 1
        todos.map { n -> n.drop(comun).ifBlank { n } }
    }
}

/**
 * KITTV → Torrents, con las piezas de Ajustes: una sola lista con lo que se descarga, lo pendiente y, al
 * final, lo ya completado hasta que se limpia. No usa nada de Android, para poder probarlo con Compose Desktop.
 */
@Composable
fun TorrentsPanel(
    estado: EstadoTorrents, acento: Color, state: TorrentState, live: Map<String, TorrentLive>, vistos: (String) -> Float?,
    saves: Boolean, dest: (TorrentItem) -> String?, dirs: Map<String, String>, acciones: TorrentsAcciones, anadir: Apartado,
) {
    // Al cerrar el panel o cambiar de fila se vuelve al primer nivel.
    LaunchedEffect(estado) { snapshotFlow { estado.panel.zona }.collect { if (it != EstadoAjustes.Zona.Opciones) estado.dentro = "" } }

    // Esto se repite con cada avance de las descargas. Lo que cuesta (leer los nombres, buscar lo guardado)
    // se guarda, y las opciones se preparan solo al abrir una fila: en el Fire Stick se notaba en el mando.
    val textos = remember { HashMap<String, Textos>() }
    fun de(t: TorrentItem) = textos[t.id]?.takeIf { it.t === t } ?: Textos(t).also { textos[t.id] = it }
    val porId = remember(state) { state.jobs.groupBy { it.id } }
    val cuantos = remember(state) { state.items.associate { t -> t.id to de(t).keys.count { it in state.saved } } }
    val hechos = remember(state) { state.finished }
    val orden = porId.keys.withIndex().associate { it.value to it.index }
    // Lo que se está bajando o en cola, por su orden; luego lo que no se ha puesto a descargar.
    val vivos = remember(state) { val fuera = hechos.mapTo(HashSet()) { it.id }; state.items.filter { it.id !in fuera }.sortedBy { orden[it.id] ?: Int.MAX_VALUE } }

    fun fila(t: TorrentItem): Ajuste {
        val jobs = porId[t.id].orEmpty()
        val guardados = cuantos[t.id] ?: 0
        val varios = t.videos.size > 1
        // El vídeo que se mueve ahora; si no hay, el que tiene algo que contar.
        val activo = jobs.firstOrNull { j -> !j.paused && live[j.key].let { it != null && !it.skipped && !it.error && it.text != "En espera" } }
            ?: jobs.firstOrNull { live[it.key]?.error == true } ?: jobs.firstOrNull { live[it.key]?.skipped == true } ?: jobs.firstOrNull()
        val l = activo?.let { live[it.key] }
        val cuenta = if (varios && saves) "$guardados de ${t.videos.size} guardados" else ""
        val texto = when {
            t.pending -> live[t.id]?.text ?: "Aún no se sabe qué contiene"
            t.videos.isEmpty() -> "No contiene vídeos"
            activo != null -> l?.text ?: if (activo.paused) "En pausa" else if (activo.done) "Descargado" else "En espera"
            guardados == t.videos.size -> "Completada"
            else -> "Sin descargar"
        }
        val detalle = listOf(texto, cuenta, if (activo == null && !t.pending && t.videos.isNotEmpty()) de(t).peso else "").filter { it.isNotBlank() }.joinToString(" · ")
        fun nombreDe(v: TorrentVideo) = de(t).nombres[t.videos.indexOf(v)]
        fun abierto() = t.videos.indices.firstOrNull { de(t).keys[it] == estado.dentro }?.let { t.videos[it] }

        fun opciones(): List<Opcion> {
            val jobKeys = jobs.map { it.key }
            val faltan = if (saves) de(t).keys.filter { it !in state.saved && it !in jobKeys } else emptyList()
            /** Lo que se puede hacer con un vídeo suelto. */
            fun deVideo(v: TorrentVideo): List<Opcion> {
                val k = TorrentManager.key(t.id, v.path)
                val j = jobs.firstOrNull { it.key == k }
                return buildList {
                    add(Opcion("Ver", false) { acciones.ver(t, v) })
                    if (j != null) {
                        add(Opcion(if (j.paused) "Seguir con la descarga" else "Pausar", false) { acciones.pausar(listOf(k), !j.paused) })
                        if (state.jobs.first().key != k) add(Opcion("Descargar antes que las demás", false) { acciones.primero(listOf(k)) })
                        if (live[k]?.let { it.error || it.skipped } == true) add(Opcion("Reintentar ahora", false) { acciones.reintentar(listOf(k)) })
                        add(Opcion("Cancelar la descarga", false) { acciones.cancelar(t, k) })
                    } else if (k in faltan) add(Opcion("Descargar", false) { acciones.descargar(t, listOf(k)) })
                    if (k in state.saved) add(Opcion("Borrar del disco", false) { acciones.borrar(t, v) })
                }
            }

            val abierto = abierto()
            return when {
                abierto != null -> deVideo(abierto)
                estado.dentro == "lista" -> t.videos.map { v ->
                    val k = TorrentManager.key(t.id, v.path)
                    val visto = vistos(state.saved[k] ?: k)?.let { " · visto ${(it * 100).toInt()} %" }.orEmpty()
                    Opcion(nombreDe(v), k in state.saved, detail = (live[k]?.text ?: if (k in state.saved) "Guardado" else if (k in jobKeys) "En espera" else TorrentManager.size(v.size)) + visto, sigue = true) { estado.entrar(k) }
                }
                else -> buildList {
                    if (t.pending && live[t.id]?.error != false) add(Opcion("Buscar otra vez", false) { acciones.buscar(t) })
                    if (varios) {
                        add(Opcion("Ver los ${t.videos.size} vídeos…", false, sigue = true) { estado.entrar("lista") })
                        if (jobs.isNotEmpty()) {
                            val parada = jobs.all { it.paused }
                            add(Opcion(if (parada) "Seguir con la descarga" else "Pausar", false) { acciones.pausar(jobKeys, !parada) })
                        }
                        if (faltan.isNotEmpty()) add(Opcion(if (faltan.size == t.videos.size) "Descargar todo" else "Descargar lo que falta", false) { acciones.descargar(t, faltan) })
                        if (jobs.isNotEmpty() && state.jobs.first().id != t.id) add(Opcion("Descargar antes que las demás", false) { acciones.primero(jobKeys) })
                        jobKeys.filter { k -> live[k]?.let { it.error || it.skipped } == true }.let { p -> if (p.isNotEmpty()) add(Opcion("Reintentar ahora", false) { acciones.reintentar(p) }) }
                    } else t.videos.forEach { addAll(deVideo(it)) }
                    // Lo que ya ha empezado a escribirse en una carpeta se queda en ella.
                    if (saves && !t.pending && t.videos.isNotEmpty() && guardados < t.videos.size && jobs.none { it.part.isNotBlank() }) {
                        val d = dest(t)
                        add(Opcion(
                            "Guardar en " + when (d) { "series" -> "Series"; "movies" -> "Películas"; else -> "¿Películas o Series?" }, false,
                            detail = if (d == null) "Pulsa para elegir" else "Pulsa para cambiar" + dirs[d]?.let { " · $it" }.orEmpty(), sigue = true,
                        ) { acciones.destino(t) })
                    }
                    add(Opcion("Quitar de la lista", false) { acciones.quitar(t) })
                }
            }
        }
        return Ajuste(
            de(t).nombre, detail = detalle, key = t.id, alAbrir = { opciones() },
            progreso = if (activo != null && !activo.done) l?.fraction ?: 0f else null,
            alerta = (if (t.pending) live[t.id] else l)?.error == true,
            panel = { abierto()?.let { nombreDe(it) } ?: de(t).nombre },
        )
    }

    val porBajar = state.jobs.filter { !it.done }
    val descargas = Apartado("descargas", "Descargas", buildList {
        // Con una sola basta su propio «Pausar».
        if (porBajar.size > 1) {
            // Un solo botón, que cambia al pulsarlo (Paco). Mientras quede alguna en marcha, pausa.
            val activas = porBajar.count { !it.paused }
            add(
                if (activas > 0) Ajuste("Pausar todas", "$activas", key = "pausar", onClick = { acciones.pausarTodas(true) })
                else Ajuste("Reanudar todas", "${porBajar.size}", "Siguen por donde iban", key = "pausar", onClick = { acciones.pausarTodas(false) }),
            )
        }
        vivos.forEach { add(fila(it)) }
        if (hechos.isNotEmpty()) {
            add(Ajuste(
                "Limpiar las completadas", if (hechos.size == 1) "1" else "${hechos.size}", "Los vídeos siguen en el disco.",
                key = "limpiar", onClick = { acciones.limpiar() },
            ))
            hechos.forEach { add(fila(it)) }
        }
        if (isEmpty()) add(Ajuste("No hay ninguna descarga", detail = "En «Añadir» puedes buscar en el catálogo o mandar torrents desde el móvil."))
    })

    AjustesPanel(estado.panel, listOf(descargas, anadir), acento, "", titulo = "", salida = true, ancho = 760)
}
