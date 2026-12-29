package es.paco.cine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import es.paco.cine.data.TorrentSearch
import kotlinx.coroutines.launch

@Composable
private fun PhoneColumn(vm: AppViewModel, text: String) {
    val url = remember { vm.phoneServer.address()?.let { "$it/torrent" } }
    Column(Modifier.width(210.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (url != null) {
            QrCode(url, 150)
            Text(text, color = TextDim, fontSize = 13.sp, lineHeight = 18.sp)
        } else Text("Conecta el Fire Stick a la wifi para escribir desde el móvil.", color = TextDim, fontSize = 13.sp)
    }
}

/** Torrents → Buscar: busca a la vez en todas las fuentes activas. */
@Composable
fun TorrentSearchScreen(vm: AppViewModel) {
    val s by vm.torrentSearch.collectAsState()
    var query by rememberSaveable { mutableStateOf(s.query) }
    val field = remember { FocusRequester() }
    DisposableEffect(Unit) {
        vm.phoneServer.start()
        onDispose { vm.phoneServer.stop() }
    }
    // Lo que se busca desde el móvil sale también aquí.
    LaunchedEffect(s.query) { if (s.query.isNotBlank()) query = s.query }
    LaunchedEffect(Unit) { runCatching { field.requestFocus() } }
    Row(Modifier.fillMaxSize().padding(start = 64.dp, top = 32.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        PhoneColumn(vm, "Escanéalo para escribir la búsqueda en el móvil (misma wifi), con esta pantalla abierta.")
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Buscar torrents", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvTextField("Título (el cine clásico, mejor en inglés)", query, { query = it }, Modifier.width(420.dp).focusRequester(field), onDone = { vm.searchTorrents(query) })
                Pill("Buscar", onClick = { vm.searchTorrents(query) })
                Pill("Fuentes", onClick = { vm.navigate(Screen.TorrentSources) })
            }
            val line = when {
                s.query.isBlank() -> ""
                s.pending.isNotEmpty() -> "Buscando en ${s.pending.joinToString(" y ")}…"
                s.results.isEmpty() && s.errors.isEmpty() -> "Sin resultados para «${s.query}»."
                else -> if (s.results.size == 1) "1 resultado" else "${s.results.size} resultados"
            }
            if (line.isNotBlank()) Text(line, color = TextDim, fontSize = 14.sp)
            s.errors.forEach { (name, why) -> Text("$name: $why", color = Color(0xFFFF8A80), fontSize = 14.sp, maxLines = 2) }
            LazyColumn(
                Modifier.weight(1f), contentPadding = PaddingValues(end = 56.dp, bottom = 48.dp, top = 4.dp, start = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(s.results, key = { it.source + "|" + it.link }) { r ->
                    val state = s.added[r.link]
                    FocusBox(onClick = { vm.addFound(r) }, focusedScale = 1.01f, modifier = Modifier.fillMaxWidth()) { f ->
                        Column(Modifier.fillMaxWidth().background(if (f) Color(0x40FFFFFF) else Surface1).padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Text(r.title, color = Color.White, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                state ?: listOf(r.source, r.detail).filter { it.isNotBlank() }.joinToString(" · "),
                                color = if (state != null) Color.White else TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Ajustes → Fuentes de torrents: activar las de serie y añadir las propias (tele o móvil). */
@Composable
fun TorrentSourcesScreen(vm: AppViewModel) {
    val cfg by vm.config.collectAsState()
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    DisposableEffect(Unit) {
        vm.phoneServer.start()
        onDispose { vm.phoneServer.stop() }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    fun add() {
        if (busy) return
        busy = true
        msg = "Comprobando la dirección…"
        scope.launch {
            val (ok, text) = vm.addTorrentSource(name, url)
            msg = text
            if (ok) { name = ""; url = "" }
            busy = false
        }
    }
    Row(Modifier.fillMaxSize().padding(start = 64.dp, top = 32.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        PhoneColumn(vm, "Escanéalo para pegar la dirección desde el móvil (misma wifi), con esta pantalla abierta.")
        LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(end = 56.dp, bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text("Fuentes de torrents", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold) }
            item { Text("De cine clásico y de dominio público", color = TextDim, fontSize = 15.sp) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TorrentSearch.builtIn.forEachIndexed { i, (k, label) ->
                        val on = k !in cfg.torrentOff
                        Pill((if (on) "✓ " else "") + label, selected = on, focusRequester = if (i == 0) first else null, onClick = {
                            vm.update { it.copy(torrentOff = if (on) it.torrentOff + k else it.torrentOff - k) }
                        })
                    }
                }
            }
            item { Text("Tus fuentes", color = TextDim, fontSize = 15.sp) }
            if (cfg.torrentSources.isEmpty()) item { Text("Todavía no has añadido ninguna.", color = Color.White, fontSize = 15.sp) }
            items(cfg.torrentSources, key = { "src:" + it.url }) { s ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Solo el servidor: la dirección puede llevar una clave.
                    val host = s.url.substringAfter("://").substringBefore('/').substringAfter('@')
                    Text(if (s.name == host) s.name else "${s.name} · $host", color = Color.White, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Pill("Quitar", onClick = { vm.update { c -> c.copy(torrentSources = c.torrentSources - s) } })
                }
            }
            item { Text("Añadir una", color = TextDim, fontSize = 15.sp) }
            item { TvTextField("Nombre (opcional)", name, { name = it }, Modifier.width(420.dp)) }
            item { TvTextField("Dirección del canal RSS o Torznab", url, { url = it }, Modifier.fillMaxWidth(), onDone = { add() }) }
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Pill(if (busy) "Comprobando…" else "Añadir", onClick = { add() })
                    Text(msg, color = Color.White, fontSize = 14.sp)
                }
            }
            item {
                Text(
                    "Vale un canal RSS de torrents, un servicio Torznab o una dirección con {buscar} donde va el título. Una página web normal no sirve. " +
                        "Lo que descargues de tus fuentes es responsabilidad tuya: usa contenido libre o del que tengas derechos.",
                    color = Color(0xFF8A8A92), fontSize = 13.sp, lineHeight = 18.sp,
                )
            }
        }
    }
}
