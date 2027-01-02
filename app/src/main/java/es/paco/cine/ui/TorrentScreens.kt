package es.paco.cine.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import es.paco.cine.data.NameParser
import es.paco.cine.data.TorrentItem
import es.paco.cine.data.TorrentManager
import es.paco.cine.data.TorrentVideo
import kotlinx.coroutines.delay

/** Pregunta antes de algo que no se puede deshacer. El foco empieza en Cancelar. */
@Composable
fun ConfirmDialog(title: String, text: String, action: String, onConfirm: () -> Unit, no: String = "Cancelar", onDismiss: () -> Unit) {
    val cancel = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        // Un diálogo es otra ventana: hay que volver a poner la escala de la app.
        CineTheme {
            Column(
                Modifier.width(520.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF1E1E22)).padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Text(text, color = TextDim, fontSize = 16.sp, lineHeight = 22.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Pill(no, onClick = onDismiss, focusRequester = cancel)
                    Pill(action, onClick = { onDismiss(); onConfirm() })
                }
            }
            LaunchedEffect(Unit) { runCatching { cancel.requestFocus() } }
        }
    }
}

/** ¿Película o serie? Solo cuando el nombre no lo deja claro. Atrás = no hacer nada. */
@Composable
private fun DestDialog(name: String, dirs: Map<String, String>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        CineTheme {
            Column(
                Modifier.width(520.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF1E1E22)).padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("¿Es una película o una serie?", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Text(NameParser.printable(name) + "\n\nPor el nombre no está claro. Se guardará en la carpeta que elijas.", color = TextDim, fontSize = 16.sp, lineHeight = 22.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Pill("Película", onClick = { onPick("movies"); onDismiss() }, focusRequester = first)
                    Pill("Serie", onClick = { onPick("series"); onDismiss() })
                    Pill("Cancelar", onClick = onDismiss)
                }
                if (dirs.size == 2) Text("Películas: ${dirs["movies"]}   ·   Series: ${dirs["series"]}", color = Color(0xFF8A8A92), fontSize = 13.sp)
            }
            LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        }
    }
}

private class Ask(val title: String, val text: String, val action: String, val no: String = "Cancelar", val run: () -> Unit)

/** Cada cambio en la lista se escribe en disco; con una serie entera son muchos, y no deben parar el mando. */
private fun fondo(f: () -> Unit) { kotlin.concurrent.thread { runCatching(f) } }

/** Aparte, para que mover el mando no rehaga la pantalla entera. */
@Composable
private fun Atras(sitio: EstadoTorrents) =
    BackHandler(enabled = sitio.panel.foco && sitio.panel.zona != EstadoAjustes.Zona.Menu) { sitio.atras() }

/** KITTV → Torrents. La lista está en TorrentsPanel.kt; aquí, lo que necesita de la app y las preguntas. */
@Composable
fun TorrentsContent(vm: AppViewModel) {
    val ctx = LocalContext.current
    val state by vm.torrents.state.collectAsState()
    // Con varias descargas cambia muchas veces por segundo; basta con pintarlo un par de veces.
    val live by produceState(vm.torrents.live.value) { vm.torrents.live.collect { value = it; delay(500) } }
    val prog by vm.progress.collectAsState()
    val cfg by vm.config.collectAsState()
    val saves = cfg.torrentSave && cfg.host.isNotBlank()
    var dirs by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(cfg.host, cfg.shares, cfg.movieDirs, cfg.seriesDirs, cfg.torrentDirs) { dirs = vm.saveDirs() }
    val phoneUrl = remember { vm.phoneServer.address()?.let { "$it/torrent" } }
    var ask by remember { mutableStateOf<Ask?>(null) }
    DisposableEffect(Unit) {
        vm.phoneServer.start()
        vm.refreshTorrents()
        onDispose { vm.phoneServer.stop() }
    }
    val sitio = vm.torrentsSitio
    Atras(sitio)

    var unsure by remember { mutableStateOf<Pair<TorrentItem, () -> Unit>?>(null) }
    // Antes de guardar nada tiene que estar claro si va a Películas o a Series.
    fun decided(t: TorrentItem, run: () -> Unit) { if (!saves || vm.torrents.knownDest(t) != null) run() else unsure = t to run }
    unsure?.let { (t, run) -> DestDialog(t.name, dirs, { vm.torrents.setDest(t.id, it); run() }) { unsure = null } }
    // Lo que se ha mandado para descargar y no se sabe qué es: preguntarlo aquí. Atrás = no descargarlo.
    if (unsure == null) state.items.firstOrNull { it.id in state.auto && !it.pending && it.videos.isNotEmpty() && vm.torrents.knownDest(it) == null }?.let { t ->
        DestDialog(t.name, dirs, { vm.torrents.setDest(t.id, it) }) { vm.torrents.noAuto(t.id) }
    }
    ask?.let { a -> ConfirmDialog(a.title, a.text, a.action, a.run, a.no) { ask = null } }

    val acciones = object : TorrentsAcciones {
        override fun ver(t: TorrentItem, v: TorrentVideo) {
            if (TorrentManager.key(t.id, v.path) in state.saved) vm.playTorrent(ctx, t, v) else decided(t) { vm.playTorrent(ctx, t, v) }
        }
        override fun descargar(t: TorrentItem, keys: List<String>) = decided(t) { fondo { keys.forEach { vm.torrents.enqueue(it) } } }
        override fun pausar(keys: List<String>, pausa: Boolean) = fondo { keys.forEach { vm.torrents.setPaused(it, pausa) } }
        override fun pausarTodas(pausa: Boolean) = fondo { vm.torrents.pauseAll(pausa) }
        override fun reintentar(keys: List<String>) = fondo { keys.forEach { vm.torrents.retry(it) } }
        override fun primero(keys: List<String>) = fondo { keys.reversed().forEach { vm.torrents.moveFirst(it) } }
        override fun cancelar(t: TorrentItem, key: String) {
            ask = Ask("¿Cancelar la descarga?", NameParser.printable(key.substringAfterLast('/')) + "\n\nSe perderá lo que ya se haya bajado.", "Cancelar la descarga", "Volver") { vm.torrents.cancel(key) }
        }
        override fun destino(t: TorrentItem) = vm.torrents.setDest(t.id, if (vm.torrents.knownDest(t) == "movies") "series" else "movies")
        override fun buscar(t: TorrentItem) = vm.torrents.resolve(t.id)
        override fun quitar(t: TorrentItem) {
            ask = Ask(
                "¿Quitar de la lista?",
                NameParser.printable(t.name) + "\n\n" +
                    (if (state.jobs.any { it.id == t.id }) "Se cancelará su descarga y se perderá lo que esté a medias. " else "") +
                    (if (t.diskPath.isNotBlank()) "Se borrará el archivo .torrent del disco. " else "") +
                    "Los vídeos que ya estén guardados no se tocan.",
                "Quitar",
            ) { vm.removeTorrent(t) }
        }
        override fun borrar(t: TorrentItem, v: TorrentVideo) {
            val key = TorrentManager.key(t.id, v.path)
            ask = Ask("¿Borrar del disco?", "Se borrará para siempre este archivo:\n${NameParser.printable(state.saved[key].orEmpty())}", "Borrar") { vm.deleteTorrentVideo(key) }
        }
        override fun limpiar() {
            val n = state.finished.size
            ask = Ask(
                "¿Limpiar las completadas?",
                (if (n == 1) "Se quitará de esta lista 1 descarga completada." else "Se quitarán de esta lista $n descargas completadas.") +
                    " No se borra ningún archivo: los vídeos siguen en Películas y Series.",
                "Limpiar",
            ) { vm.clearFinishedTorrents() }
        }
    }
    val fuentes = remember(cfg) { es.paco.cine.data.TorrentSearch.sources(cfg).size }
    val anadir = Apartado("anadir", "Añadir", listOf(
        Ajuste("Catálogo", detail = "Cine y series de dominio público, con carátulas", onClick = { vm.navigate(Screen.Catalog) }),
        Ajuste("Buscar torrents", onClick = { vm.navigate(Screen.TorrentSearch) }),
        Ajuste("Fuentes del buscador", if (fuentes == 1) "1 activa" else "$fuentes activas", onClick = { vm.navigate(Screen.TorrentSources) }),
    ), bottom = {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                if (phoneUrl != null) QrCode(phoneUrl, 130)
                Text(
                    if (phoneUrl != null) "Desde el móvil o el ordenador: escanea el código o abre $phoneUrl (misma wifi), con esta pantalla abierta. Ahí pegas enlaces o subes archivos .torrent."
                    else "Conecta el Fire Stick a la wifi para añadir desde el móvil.",
                    color = TextDim, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.width(500.dp),
                )
            }
            Text("Mientras se descarga, tu IP es visible para quienes comparten el archivo.", color = Color(0xFF8A8A92), fontSize = 13.sp)
        }
    })
    TorrentsPanel(
        sitio, Celeste, state, live, { k -> prog[k]?.takeIf { it.inProgress }?.fraction }, saves,
        { state.dest[it.id] ?: vm.torrents.knownDest(it) }, dirs, acciones, anadir,
    )
}
