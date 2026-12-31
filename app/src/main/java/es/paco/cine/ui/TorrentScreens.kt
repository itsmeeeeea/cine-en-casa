package es.paco.cine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import es.paco.cine.data.NameParser
import es.paco.cine.data.TorrentItem
import es.paco.cine.data.TorrentJob
import es.paco.cine.data.TorrentLive
import es.paco.cine.data.TorrentManager
import es.paco.cine.data.TorrentVideo

private val ErrorText = Color(0xFFFF8A80)

/** Pregunta antes de algo que no se puede deshacer. El foco empieza en Cancelar. */
@Composable
fun ConfirmDialog(title: String, text: String, action: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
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
                    Pill("Cancelar", onClick = onDismiss, focusRequester = cancel)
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

private class Ask(val title: String, val text: String, val action: String, val run: () -> Unit)

/** KITTV → Torrents: lista de descargas y vídeos de cada torrent. Sirve para todas las skins. */
@Composable
fun TorrentsContent(vm: AppViewModel) {
    val ctx = LocalContext.current
    val state by vm.torrents.state.collectAsState()
    val live by vm.torrents.live.collectAsState()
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
    var unsure by remember { mutableStateOf<Pair<TorrentItem, () -> Unit>?>(null) }
    // Antes de guardar nada tiene que estar claro si va a Películas o a Series.
    fun decided(t: TorrentItem, run: () -> Unit) { if (!saves || vm.torrents.knownDest(t) != null) run() else unsure = t to run }
    unsure?.let { (t, run) -> DestDialog(t.name, dirs, { vm.torrents.setDest(t.id, it); run() }) { unsure = null } }
    // Lo que se ha mandado para descargar y no se sabe qué es: preguntarlo aquí. Atrás = no descargarlo.
    if (unsure == null) state.items.firstOrNull { it.id in state.auto && !it.pending && vm.torrents.knownDest(it) == null }?.let { t ->
        DestDialog(t.name, dirs, { vm.torrents.setDest(t.id, it) }) { vm.torrents.noAuto(t.id) }
    }
    ask?.let { a -> ConfirmDialog(a.title, a.text, a.action, a.run) { ask = null } }

    Row(Modifier.fillMaxSize().padding(start = 64.dp, top = 16.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        Column(Modifier.width(210.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Catálogo", onClick = { vm.navigate(Screen.Catalog) })
            Pill("Buscar torrents", onClick = { vm.navigate(Screen.TorrentSearch) })
            Text("Añadir torrent", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            if (phoneUrl != null) {
                QrCode(phoneUrl, 150)
                Text("Escanéalo con el móvil (misma wifi) para pegar enlaces magnet o subir archivos .torrent, con esta pantalla abierta. En el ordenador: $phoneUrl", color = TextDim, fontSize = 13.sp, lineHeight = 18.sp)
            } else Text("Conecta el Fire Stick a la wifi para añadir desde el móvil.", color = TextDim, fontSize = 13.sp)
            if (cfg.host.isNotBlank()) Text("También salen los .torrent de la carpeta «Torrents» del disco. Los vídeos se guardan en Películas o Series.", color = TextDim, fontSize = 13.sp, lineHeight = 18.sp)
            Text("Mientras se descarga, tu IP es visible para quienes comparten el archivo.", color = Color(0xFF8A8A92), fontSize = 12.sp, lineHeight = 16.sp)
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxHeight(),
            contentPadding = PaddingValues(end = 56.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val finished = state.finished.size
            if (finished > 0) item("clean") {
                Pill("Limpiar lo ya descargado ($finished)", onClick = {
                    ask = Ask(
                        "¿Limpiar la lista?",
                        (if (finished == 1) "Se quitará de esta lista 1 torrent ya descargado." else "Se quitarán de esta lista $finished torrents ya descargados.") +
                            " No se borra ningún archivo: los vídeos siguen en Películas y Series.",
                        "Limpiar",
                    ) { vm.clearFinishedTorrents() }
                })
            }
            if (state.jobs.isNotEmpty()) {
                item("h:jobs") { Text("Descargas", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold) }
                itemsIndexed(state.jobs, key = { _, j -> "j:" + j.key }) { i, j -> JobRow(vm, j, i > 0, live[j.key]) }
            }
            if (state.items.isEmpty()) {
                item("empty") { Text("Todavía no hay ningún torrent.", color = TextDim, fontSize = 16.sp) }
            }
            state.items.forEach { t ->
                item("t:" + t.id) {
                    TorrentHeader(vm, t, saves, state.dest[t.id] ?: vm.torrents.knownDest(t), dirs, live[t.id]) {
                        ask = Ask(
                            "¿Quitar este torrent?",
                            NameParser.printable(t.name) + "\n\n" +
                                (if (t.diskPath.isNotBlank()) "Se borrará el archivo .torrent del disco. " else "") +
                                "Los vídeos que ya estén guardados en el disco no se tocan.",
                            "Quitar",
                        ) { vm.removeTorrent(t) }
                    }
                }
                items(t.videos, key = { "v:" + TorrentManager.key(t.id, it.path) }) { v ->
                    val key = TorrentManager.key(t.id, v.path)
                    val savedPath = state.saved[key]
                    VideoRow(
                        t, v, live[key], savedPath != null, prog[savedPath ?: key]?.takeIf { it.inProgress }?.fraction,
                        onPlay = { if (savedPath != null) vm.playTorrent(ctx, t, v) else decided(t) { vm.playTorrent(ctx, t, v) } },
                        onDownload = if (saves && savedPath == null && state.jobs.none { it.key == key }) ({ decided(t) { vm.torrents.enqueue(key) } }) else null,
                        onDelete = if (savedPath != null) ({
                            ask = Ask("¿Borrar del disco?", "Se borrará para siempre este archivo:\n${NameParser.printable(savedPath)}", "Borrar") { vm.deleteTorrentVideo(key) }
                        }) else null,
                    )
                }
            }
        }
    }
}

@Composable
private fun JobRow(vm: AppViewModel, j: TorrentJob, canMove: Boolean, live: TorrentLive?) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(PillBg).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(NameParser.printable(j.path.substringAfterLast('/')), color = Color.White, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        ProgressLine(live?.fraction ?: if (j.done) 1f else 0f)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                live?.text ?: if (j.done) "Descargado" else "En espera",
                color = if (live?.error == true) ErrorText else TextDim, fontSize = 14.sp, maxLines = 2, modifier = Modifier.weight(1f),
            )
            if (live?.error == true || live?.skipped == true) Pill("Reintentar", onClick = { vm.torrents.retry(j.key) })
            Pill(if (j.paused) "Seguir" else "Pausar", onClick = { vm.torrents.setPaused(j.key, !j.paused) })
            if (canMove) Pill("Primero", onClick = { vm.torrents.moveFirst(j.key) })
            Pill("Quitar", onClick = { vm.torrents.cancel(j.key) })
        }
    }
}

@Composable
private fun TorrentHeader(vm: AppViewModel, t: TorrentItem, saves: Boolean, dest: String?, dirs: Map<String, String>, live: TorrentLive?, onRemove: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(NameParser.printable(t.name), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val msg = when {
            t.pending -> live?.text ?: "Aún no se sabe qué contiene"
            t.videos.isEmpty() -> "Este torrent no tiene vídeos."
            else -> null
        }
        if (msg != null) Text(msg, color = if (live?.error == true) ErrorText else TextDim, fontSize = 14.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (t.pending && (live == null || live.error)) Pill("Buscar otra vez", onClick = { vm.torrents.resolve(t.id) })
            if (saves && !t.pending) {
                CycleChip("Guardar en", listOf("Películas", "Series"), when (dest) { "series" -> "Series"; "movies" -> "Películas"; else -> "¿?" }) {
                    vm.torrents.setDest(t.id, if (it == "Series") "series" else "movies")
                }
            }
            Pill("Quitar", onClick = onRemove)
            val dir = dirs[dest]
            if (saves && !t.pending && (dir != null || dest == null)) {
                Text(if (dir != null) "Irá a " + dir.replace("/", " / ") else "Te lo preguntará al descargar", color = TextDim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun VideoRow(
    t: TorrentItem, v: TorrentVideo, live: TorrentLive?, saved: Boolean, watched: Float?,
    onPlay: () -> Unit, onDownload: (() -> Unit)?, onDelete: (() -> Unit)?,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FocusBox(onClick = onPlay, focusedScale = 1.01f, modifier = Modifier.weight(1f)) { f ->
            Box(Modifier.fillMaxWidth().background(if (f) Color(0x40FFFFFF) else Surface1)) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text("▶  " + NameParser.printable(v.path.removePrefix(t.name + "/")), color = Color.White, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val extra = when { saved -> " · Guardado en el disco"; live != null -> " · " + live.text; else -> "" }
                    Text(TorrentManager.size(v.size) + extra, color = if (live?.error == true) ErrorText else TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (watched != null) ProgressLine(watched, Modifier.align(Alignment.BottomCenter))
            }
        }
        if (onDownload != null) Pill("Descargar", onClick = onDownload)
        if (onDelete != null) Pill("Borrar", onClick = onDelete)
    }
}
