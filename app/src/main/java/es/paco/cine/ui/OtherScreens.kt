package es.paco.cine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import es.paco.cine.BuildConfig
import es.paco.cine.data.Movie
import es.paco.cine.data.NameParser
import es.paco.cine.data.Show
import es.paco.cine.data.Tmdb
import es.paco.cine.data.tmdbImage
import kotlinx.coroutines.launch

@Composable
fun TvTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    onDone: () -> Unit = {},
) {
    val focusManager = LocalFocusManager.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (password) KeyboardType.Password else KeyboardType.Text,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = {
            onDone()
            focusManager.moveFocus(FocusDirection.Down)
        }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
            focusedBorderColor = Color.White, unfocusedBorderColor = Color(0x66FFFFFF),
            focusedLabelColor = Color.White, unfocusedLabelColor = TextDim,
            cursorColor = Accent,
        ),
        modifier = modifier.onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (e.key) {
                Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
                Key.DirectionUp -> focusManager.moveFocus(FocusDirection.Up)
                else -> false
            }
        },
    )
}

@Composable
fun SearchScreen(vm: AppViewModel) {
    val lib by vm.library.collectAsState()
    val prog by vm.progress.collectAsState()
    var query by remember { mutableStateOf("") }
    val fieldFocus = remember { FocusRequester() }
    val index: List<Pair<Any, String>> = remember(lib) {
        lib.movies.map { m -> m to NameParser.normalize((listOf(m.title, m.fileTitle, m.director.orEmpty()) + m.cast + m.genres).joinToString(" | ")) } +
            lib.shows.map { s -> s to NameParser.normalize((listOf(s.title) + s.cast + s.genres).joinToString(" | ")) }
    }
    val results: List<Any> = remember(query, index) {
        val q = NameParser.normalize(query)
        if (q.isBlank()) emptyList() else index.filter { it.second.contains(q) }.map { it.first }.take(120)
    }
    Column(Modifier.fillMaxSize().padding(start = 48.dp, top = 32.dp, end = 48.dp)) {
        Text("Buscar", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Gap(10.dp)
        TvTextField("Título, actor, director o género", query, { query = it }, Modifier.width(600.dp).focusRequester(fieldFocus))
        Gap(16.dp)
        if (query.isNotBlank() && results.isEmpty()) Text("Sin resultados", color = TextDim)
        LazyVerticalGrid(
            columns = GridCells.Adaptive(130.dp),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(results, key = { if (it is Movie) "m:" + it.path else "s:" + (it as Show).key }) { item ->
                Column {
                when (item) {
                    is Movie -> PosterCard(item.title, tmdbImage(item.poster, "w342"), { vm.navigate(Screen.MovieDetail(item.path)) }, {},
                        progress = prog[item.path]?.takeIf { it.inProgress }?.fraction, watched = prog[item.path]?.watched == true)
                    is Show -> PosterCard(item.title, tmdbImage(item.poster, "w342"), { vm.navigate(Screen.ShowDetail(item.key)) }, {})
                }
                GenreLine((item as? Movie)?.genres ?: (item as Show).genres, 130.dp)
                }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { fieldFocus.requestFocus() } }
}

@Composable
internal fun SettingRow(label: String, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = TextDim, fontSize = 15.sp, modifier = Modifier.width(170.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

@Composable
private fun SettingsHeader(text: String) {
    Text(text, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
}

/**
 * Ajustes. Arriba, lo que se cambia con una pulsación (aspecto, salvapantallas, biblioteca);
 * abajo, lo que hay que escribir (cámaras, claves, disco, calendario), que se hace desde el móvil.
 */
@Composable
fun SettingsScreen(vm: AppViewModel) {
    val cfg by vm.config.collectAsState()
    val lib by vm.library.collectAsState()
    val busy by vm.busy.collectAsState()
    val tmdbOk by vm.tmdbOk.collectAsState()
    val calendar by vm.calendarState.collectAsState()
    val first = remember { FocusRequester() }
    val phoneUrl = remember { vm.phoneServer.address() }
    var sections by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    LaunchedEffect(cfg.host, cfg.shares, cfg.movieDirs, cfg.seriesDirs, cfg.albumDirs, cfg.torrentDirs) { sections = vm.sectionDirs() }
    DisposableEffect(Unit) {
        vm.phoneServer.start()
        vm.checkTmdb()
        onDispose { vm.phoneServer.stop() }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 64.dp, top = 36.dp, end = 64.dp, bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Text("Ajustes", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold) }
        item {
            SettingRow("Biblioteca") {
                Pill(if (busy) "Actualizando…" else "Actualizar biblioteca", onClick = { vm.rescan() }, focusRequester = first)
                Text("${lib.movies.size} películas · ${lib.shows.size} series · ${lib.photos.size} en el Álbum", color = TextDim, fontSize = 14.sp)
            }
        }
        item { SettingsHeader("Aspecto") }
        if (es.paco.cine.ui.skin.Skins.selectable.size > 1) {
            item {
                SettingRow("Skin") {
                    es.paco.cine.ui.skin.Skins.selectable.forEach { sk ->
                        Pill(sk.name, selected = cfg.skin == sk.key, onClick = { vm.update { it.copy(skin = sk.key) } })
                    }
                }
            }
        }
        if (es.paco.cine.ui.skin.Skins.isReloj) item { es.paco.cine.ui.skin.reloj.AjustesReloj(vm, phoneUrl) }
        if (!es.paco.cine.ui.skin.Skins.isReloj || cfg.clockSource == "kittv") item {
            SettingRow("Fondo") {
                Look.backgrounds.forEach { (k, v) -> Pill(v.first, selected = cfg.background == k, onClick = { vm.update { it.copy(background = k) } }) }
            }
        }
        item {
            SettingRow("Color de acento") {
                Look.accentList.forEach { (k, name, color) ->
                    Pill(name, selected = cfg.accent == k, onClick = { vm.update { it.copy(accent = k) } },
                        leading = { Box(Modifier.size(14.dp).clip(CircleShape).background(color)) })
                }
            }
        }
        item {
            SettingRow("Logo en el vídeo") {
                listOf("no" to "No", "arriba_izq" to "Arriba a la izquierda", "abajo_der" to "Abajo a la derecha").forEach { (k, l) ->
                    Pill(l, selected = cfg.bug == k, onClick = { vm.update { it.copy(bug = k) } })
                }
            }
        }
        item { SettingsHeader("Salvapantallas") }
        item {
            SettingRow("Mostrar") {
                listOf("fotos" to "Fotos", "camaras" to "Cámaras", "ambas" to "Ambas", "no" to "Desactivado").forEach { (k, l) ->
                    Pill(l, selected = cfg.screensaver == k, onClick = { vm.update { it.copy(screensaver = k) } })
                }
            }
        }
        item {
            SettingRow("Se activa a los") {
                listOf(2, 5, 10, 15, 30).forEach { m ->
                    Pill("$m min", selected = cfg.screensaverMin == m, onClick = { vm.update { it.copy(screensaverMin = m) } })
                }
            }
        }
        item { SettingsHeader("Ondas de la Radio") }
        item {
            SettingRow("Ondas") {
                listOf(3, 4, 5).forEach { n -> Pill("$n", selected = cfg.vizWaves == n, onClick = { vm.update { it.copy(vizWaves = n) } }) }
            }
        }
        items(listOf("Colores" to 0, "Mezclas" to 4), key = { "pal:" + it.second }) { (title, from) ->
            SettingRow(title) {
                es.paco.cine.player.WaveLook.palettes.drop(from).take(4).forEach { (k, label, cols) ->
                    Pill(label, selected = cfg.vizPalette == k, onClick = { vm.update { it.copy(vizPalette = k) } }, leading = {
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            cols.take(3).forEach { c -> Box(Modifier.size(10.dp).clip(CircleShape).background(Color(c))) }
                        }
                    })
                }
            }
        }
        item {
            SettingRow("Movimiento") {
                es.paco.cine.player.WaveLook.motions.forEach { (k, l) -> Pill(l, selected = cfg.vizMotion == k, onClick = { vm.update { it.copy(vizMotion = k) } }) }
            }
        }
        item {
            SettingRow("Desenfoque") {
                es.paco.cine.player.WaveLook.softs.forEach { (k, l) -> Pill(l, selected = cfg.vizSoft == k, onClick = { vm.update { it.copy(vizSoft = k) } }) }
            }
        }
        if (cfg.icalUrl.isNotBlank()) {
            item { SettingsHeader("Calendario") }
            item {
                SettingRow("Avisar 30 min antes") {
                    listOf("siempre" to "Siempre", "sin_video" to "No durante los vídeos", "campana" to "Solo en la campana").forEach { (k, l) ->
                        Pill(l, selected = cfg.calAlert == k, onClick = { vm.update { it.copy(calAlert = k) } })
                    }
                }
            }
        }
        item { SettingsHeader("Subtítulos") }
        item {
            SettingRow("Idiomas") {
                listOf("es" to "Español (España)", "en" to "Inglés", "de" to "Alemán", "fr" to "Francés").forEach { (k, l) ->
                    val on = k in cfg.subLangs
                    Pill((if (on) "✓ " else "") + l, selected = on, onClick = {
                        vm.update { c -> c.copy(subLangs = if (on) c.subLangs - k else (c.subLangs + k).distinct()) }
                    })
                }
            }
        }
        if (cfg.host.isNotBlank()) {
            item { SettingsHeader("Carpetas de la biblioteca") }
            item { Text("Solo se leen estas carpetas al actualizar la biblioteca.", color = TextDim, fontSize = 14.sp) }
            items(listOf("movies" to "Películas", "series" to "Series", "album" to "Álbum", "torrents" to "Torrents"), key = { "dir:" + it.first }) { (role, label) ->
                val chosen = when (role) { "movies" -> cfg.movieDirs; "series" -> cfg.seriesDirs; "torrents" -> cfg.torrentDirs; else -> cfg.albumDirs }
                val shown = chosen.ifEmpty { sections[role].orEmpty() }
                SettingRow(label) {
                    Pill("Cambiar", onClick = { vm.navigate(Screen.FolderPick(role)) })
                    Text(
                        (if (shown.isEmpty()) "ninguna" else shown.joinToString(", ")) + if (chosen.isEmpty()) "  (automática)" else "",
                        color = Color.White, fontSize = 15.sp,
                    )
                }
            }
        }
        if (cfg.host.isNotBlank()) {
            item {
                SettingRow("Guardar torrents") {
                    Pill("Directo al disco", selected = cfg.torrentSave && cfg.torrentDirect, onClick = { vm.update { it.copy(torrentSave = true, torrentDirect = true) } })
                    Pill("Primero en el Fire Stick", selected = cfg.torrentSave && !cfg.torrentDirect, onClick = { vm.update { it.copy(torrentSave = true, torrentDirect = false) } })
                    Pill("No guardar", selected = !cfg.torrentSave, onClick = { vm.update { it.copy(torrentSave = false) } })
                }
            }
        }
        item {
            SettingRow("Buscar torrents") {
                Pill("Fuentes de torrents", onClick = { vm.navigate(Screen.TorrentSources) })
                val n = es.paco.cine.data.TorrentSearch.sources(cfg).size
                Text(if (n == 1) "1 activa" else "$n activas", color = TextDim, fontSize = 14.sp)
            }
        }
        item {
            val drive by vm.driveBoxState.collectAsState()
            LaunchedEffect(cfg.driveBox, cfg.driveFolders, cfg.driveSaJson) { vm.checkDriveBox() }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SettingRow("Torrents por Google Drive") {
                    Pill("Comprobar ahora", onClick = { vm.checkDriveBox() })
                    Text(drive, color = TextDim, fontSize = 14.sp)
                }
                if (phoneUrl != null) Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    QrCode("$phoneUrl/torrent#fuera", 100)
                    Text("Para dejar torrents desde fuera de casa: escanéalo con el móvil (misma wifi) y pega el enlace de tu carpeta de Drive.", color = TextDim, fontSize = 14.sp, modifier = Modifier.width(460.dp))
                }
            }
        }
        if (cfg.availableShares.isNotEmpty()) {
            item {
                SettingRow("Carpetas del disco") {
                    cfg.availableShares.forEach { sh -> Pill((if (sh in cfg.shares) "✓ " else "") + sh, selected = sh in cfg.shares, onClick = { vm.toggleShare(sh) }) }
                }
            }
        }
        if (cfg.hiddenChannels.isNotEmpty()) {
            item {
                SettingRow("Canales ocultos") {
                    cfg.hiddenChannels.take(6).forEach { n -> Pill("$n  ✕", onClick = { vm.unhideChannel(n) }) }
                }
            }
        }
        item { SettingsHeader("Ajustes que se escriben (desde el móvil)") }
        item {
            Row(
                Modifier.clip(RoundedCornerShape(12.dp)).background(PillBg).padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                if (phoneUrl != null) QrCode(phoneUrl, 130)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (phoneUrl != null) "Escanea el código con el móvil (misma wifi) o abre $phoneUrl mientras esta pantalla esté abierta."
                        else "Conecta el Fire Stick a la wifi para poder configurarlo desde el móvil.",
                        color = Color.White, fontSize = 15.sp,
                    )
                    val line = Color(0xFFDDDDDD)
                    Text("Cámaras: " + if (cfg.cameras.isEmpty()) "ninguna" else "${cfg.cameras.size}", color = line, fontSize = 14.sp)
                    Text(
                        "Carátulas (TMDB): " + when {
                            vm.repo.tmdbKey.isBlank() -> "falta la clave"
                            tmdbOk == true -> "clave correcta"
                            tmdbOk == false -> "la clave no funciona"
                            else -> "comprobando…"
                        }, color = line, fontSize = 14.sp,
                    )
                    Text("Subtítulos (OpenSubtitles): " + if (cfg.osUser.isBlank()) "sin usuario (se usará sin cuenta, menos descargas)" else cfg.osUser, color = line, fontSize = 14.sp)
                    Text("Disco: " + cfg.host.ifBlank { "no encontrado" }, color = line, fontSize = 14.sp)
                    Text(
                        "Google Drive: " + (es.paco.cine.data.Drive.serviceEmail(cfg)?.let { "comparte tus carpetas con $it" } ?: "sin configurar"),
                        color = line, fontSize = 14.sp,
                    )
                    Text(
                        if (cfg.icalUrl.isBlank()) "Calendario: sin configurar" else calendar?.second ?: "Calendario: comprobando…",
                        color = if (cfg.icalUrl.isNotBlank() && calendar?.first == false) Color(0xFFFF8A80) else line, fontSize = 14.sp,
                    )
                    Text("Ciudad: " + cfg.city.ifBlank { "Manzanares" }, color = line, fontSize = 14.sp)
                }
            }
        }
        item { Pill("Buscar el disco otra vez", onClick = { vm.autoSetup() }) }
        item { Text("Versión ${BuildConfig.VERSION_NAME}  ·  Datos de películas: TMDB  ·  Subtítulos: OpenSubtitles  ·  Tiempo: Open-Meteo  ·  Avisos: AEMET", color = Color(0xFF8A8A92), fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp)) }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

/**
 * Corregir el nombre de una película o serie: se escribe el título (con el teclado del
 * Fire Stick o desde el móvil con el QR), se elige una ficha de TMDB o se guarda el
 * nombre tal cual aunque no haya ficha.
 */
@Composable
fun FixMatchScreen(vm: AppViewModel, isShow: Boolean, id: String, initialQuery: String) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(initialQuery) }
    var year by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Tmdb.SearchResult>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    val fieldFocus = remember { FocusRequester() }
    val phoneUrl = remember { vm.phoneServer.address() }
    val phoneFix by vm.phoneFix.collectAsState()
    fun search() {
        if (query.isBlank()) return
        searching = true
        scope.launch {
            results = vm.searchTmdb(query, isShow).let { r ->
                val y = year.toIntOrNull()
                if (y != null) r.sortedBy { if (it.year == y) 0 else 1 } else r
            }
            searching = false
        }
    }
    DisposableEffect(Unit) {
        vm.phoneServer.fixTarget = initialQuery
        vm.phoneServer.start()
        onDispose { vm.phoneServer.fixTarget = null; vm.phoneServer.stop() }
    }
    // Título enviado desde el móvil.
    LaunchedEffect(phoneFix) {
        val f = phoneFix ?: return@LaunchedEffect
        query = f.first
        year = f.second?.toString().orEmpty()
        vm.consumePhoneFix()
        search()
    }
    LaunchedEffect(Unit) {
        search()
        runCatching { fieldFocus.requestFocus() }
    }
    Column(Modifier.fillMaxSize().padding(start = 48.dp, top = 32.dp, end = 48.dp)) {
        Text(if (isShow) "Corregir serie" else "Corregir película", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Gap(10.dp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TvTextField("Título correcto", query, { query = it }, Modifier.width(460.dp).focusRequester(fieldFocus), onDone = { search() })
                TvTextField("Año (opcional)", year, { year = it.filter(Char::isDigit).take(4) }, Modifier.width(200.dp), onDone = { search() })
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Pill("Buscar ficha", onClick = { search() })
                    Pill("Guardar este nombre", onClick = { if (query.isNotBlank()) vm.renameManually(isShow, id, query.trim(), year.toIntOrNull()) })
                }
            }
            if (phoneUrl != null) {
                Row(
                    Modifier.clip(RoundedCornerShape(12.dp)).background(PillBg).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    QrCode(phoneUrl, 110)
                    Text("¿Sin teclado a mano?\nEscanea y escribe\nel nombre en el móvil.", color = TextDim, fontSize = 14.sp)
                }
            }
        }
        Gap(12.dp)
        if (searching) Text("Buscando…", color = TextDim)
        else if (results.isEmpty()) Text("Sin fichas. Puedes pulsar \"Guardar este nombre\" para dejarlo así.", color = TextDim)
        else Text("Elige la ficha correcta:", color = TextDim)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp)) {
            items(results, key = { it.id }) { r ->
                FocusBox(onClick = { vm.rematch(isShow, id, r.id) }, focusedScale = 1.02f, modifier = Modifier.fillMaxWidth(0.8f)) { f ->
                    Row(Modifier.fillMaxWidth().background(if (f) Color(0x55FFFFFF) else PillBg).padding(8.dp)) {
                        Box(Modifier.width(60.dp).height(90.dp).background(Surface1, RoundedCornerShape(4.dp))) {
                            if (r.poster != null) AsyncImage(tmdbImage(r.poster, "w185"), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                        Gap(12.dp)
                        Column {
                            Text(r.title + (r.year?.let { " ($it)" } ?: ""), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text(r.overview, color = TextDim, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}


/**
 * Elegir la carpeta del disco de una sección. OK entra en una carpeta; "Usar esta carpeta"
 * la guarda; Atrás sale sin cambiar nada.
 */
@Composable
fun FolderPickScreen(vm: AppViewModel, role: String) {
    val label = when (role) { "movies" -> "Películas"; "series" -> "Series"; "torrents" -> "Torrents"; else -> "Álbum" }
    var path by remember { mutableStateOf("") }
    var dirs by remember { mutableStateOf<List<String>?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(path) {
        dirs = null
        dirs = vm.listDirs(path)
    }
    Column(Modifier.fillMaxSize().padding(start = 64.dp, top = 36.dp, end = 64.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Carpeta de $label", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(if (path.isBlank()) "Disco" else "Disco / " + path.replace("/", " / "), color = TextDim, fontSize = 16.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (path.isNotBlank()) {
                Pill("✓ Usar esta carpeta", onClick = { vm.setSectionDir(role, path); vm.back() }, focusRequester = first)
                Pill("↑ Subir", onClick = { path = path.substringBeforeLast('/', "") })
            }
            Pill("Automática", onClick = { vm.setSectionDir(role, null); vm.back() }, focusRequester = if (path.isBlank()) first else null)
        }
        val list = dirs
        when {
            list == null -> Text("Leyendo…", color = TextDim, fontSize = 15.sp)
            list.isEmpty() -> Text("No hay subcarpetas.", color = TextDim, fontSize = 15.sp)
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(260.dp),
                contentPadding = PaddingValues(bottom = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(list, key = { it }) { d ->
                    Pill("📁  " + NameParser.printable(d), onClick = { path = if (path.isBlank()) d else "$path/$d" })
                }
            }
        }
    }
    LaunchedEffect(path, dirs != null) { runCatching { first.requestFocus() } }
}
