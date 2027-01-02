package es.paco.cine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import es.paco.cine.data.Movie
import es.paco.cine.data.NameParser
import es.paco.cine.data.Show
import es.paco.cine.data.SmbImage
import es.paco.cine.data.tmdbImage
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Pastilla suelta (filtros, botones de Ajustes): chip gris translúcido; elegida = contorno blanco. */
@Composable
fun Pill(
    text: String,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    trailingDim: String? = null,
    focusRequester: FocusRequester? = null,
) {
    val content: @Composable (Boolean) -> Unit = { focused ->
        Row(
            Modifier
                .height(38.dp)
                .background(if (focused) Color(0x59FFFFFF) else ChipBg, RoundedCornerShape(50))
                .border(
                    0.75.dp,
                    when { focused -> Celeste; selected -> Color.White; else -> Color.Transparent },
                    RoundedCornerShape(50),
                )
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            leading?.invoke()
            Text(text, color = Color.White, fontSize = 16.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
            if (trailingDim != null) Text(trailingDim, color = TextDim, fontSize = 16.sp, maxLines = 1)
        }
    }
    if (onClick != null) {
        FocusBox(
            onClick = onClick, shape = RoundedCornerShape(50), focusedScale = 1.05f, focusBorder = false,
            modifier = if (focusRequester != null) modifier.focusRequester(focusRequester) else modifier,
        ) { f -> content(f) }
    } else {
        Box(modifier) { content(false) }
    }
}

/** Contenedor translúcido redondeado que agrupa varias pastillas (estilo de la referencia). */
@Composable
fun PillGroup(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(PillBg)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) { content() }
}

/** Pestaña dentro de un grupo: la elegida con contorno blanco fino y sin relleno; el resto, solo texto. */
@Composable
fun GroupTab(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    small: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
) {
    FocusBox(onClick = onClick, shape = RoundedCornerShape(50), focusedScale = 1.04f, focusBorder = false, modifier = modifier) { f ->
        Row(
            Modifier
                .height(if (small) 34.dp else 38.dp)
                .background(if (f) Color(0x26FFFFFF) else Color.Transparent, RoundedCornerShape(50))
                .border(
                    0.75.dp,
                    when { f -> Celeste; selected -> Color.White; else -> Color.Transparent },
                    RoundedCornerShape(50),
                )
                .padding(horizontal = if (small) 14.dp else 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            leading?.invoke()
            Text(
                text, color = if (selected || f) Color.White else TextDim, maxLines = 1,
                fontSize = if (small) 15.sp else 17.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            )
        }
    }
}

@Composable
fun TopBar(vm: AppViewModel, tabFocus: FocusRequester) {
    val tab by vm.tab.collectAsState()
    val extras by vm.extras.collectAsState()
    val now by produceState(LocalDateTime.now()) {
        while (true) { value = LocalDateTime.now(); delay(10_000) }
    }
    Row(Modifier.fillMaxWidth().padding(start = 56.dp, end = 56.dp, top = 30.dp), verticalAlignment = Alignment.CenterVertically) {
        // Pastilla 1: secciones y Ajustes.
        PillGroup {
            val tabs = listOf(AppViewModel.Tab.MiTv to "KITTV", AppViewModel.Tab.Directo to "Directo", AppViewModel.Tab.Radio to "Radio", AppViewModel.Tab.Camaras to "Cámaras")
            tabs.forEach { (t, label) ->
                GroupTab(
                    label, selected = tab == t, onClick = { vm.tab.value = t },
                    modifier = if (tab == t) Modifier.focusRequester(tabFocus) else Modifier,
                    leading = if (t == AppViewModel.Tab.MiTv) ({
                        androidx.compose.foundation.Image(
                            androidx.compose.ui.res.painterResource(es.paco.cine.R.drawable.kittv_logo), null,
                            Modifier.height(20.dp),
                        )
                    }) else null,
                )
            }
            GroupTab("Ajustes", selected = false, onClick = { vm.navigate(Screen.Settings) }, leading = { GearIcon() })
        }
        Spacer(Modifier.weight(1f))
        // Pastilla 2: tiempo, hora y avisos. Solo los avisos se pueden seleccionar, y solo si los hay.
        val w = extras.weather
        val bell = bellLines(extras, now)
        PillGroup {
            if (w != null) {
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WeatherIcon(w.code)
                    Text("${w.temp} °C", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                    if (extras.place.isNotBlank()) Text(extras.place, color = TextDim, fontSize = 17.sp, maxLines = 1)
                }
            }
            Text(now.format(DateTimeFormatter.ofPattern("HH:mm")), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 12.dp))
            if (bell.isNotEmpty()) {
                GroupTab(
                    if (bell.size == 1) "1 aviso" else "${bell.size} avisos", selected = false,
                    onClick = { vm.showStatus(bell.joinToString("\n")) },
                    leading = { BellIcon() },
                )
            } else {
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BellIcon()
                    Text("Sin avisos", color = TextDim, fontSize = 15.sp)
                }
            }
        }
    }
}

@Composable
fun SubTabs(vm: AppViewModel) {
    val sub by vm.subTab.collectAsState()
    PillGroup(Modifier.padding(start = 56.dp, top = 14.dp)) {
        listOf(AppViewModel.SubTab.Inicio to "Inicio", AppViewModel.SubTab.Series to "Series", AppViewModel.SubTab.Peliculas to "Películas", AppViewModel.SubTab.Album to "Álbum", AppViewModel.SubTab.Torrents to "Torrents").forEach { (t, label) ->
            GroupTab(label, selected = sub == t, onClick = { vm.subTab.value = t }, small = true)
        }
        GroupTab("Buscar", selected = false, onClick = { vm.navigate(Screen.Search) }, small = true)
    }
}

@Composable
fun HomeScreen(vm: AppViewModel, listState: LazyListState) {
    // Si lo que se abrió ya no está, que no atraiga el foco más tarde.
    LaunchedEffect(Unit) { delay(1500); vm.volverA = null }
    if (es.paco.cine.ui.skin.Skins.isReloj) { es.paco.cine.ui.skin.reloj.RelojHome(vm, listState); return }
    val tab by vm.tab.collectAsState()
    val sub by vm.subTab.collectAsState()
    val tabFocus = remember { FocusRequester() }
    Column(Modifier.fillMaxSize()) {
        TopBar(vm, tabFocus)
        when (tab) {
            AppViewModel.Tab.MiTv -> {
                SubTabs(vm)
                when (sub) {
                    AppViewModel.SubTab.Inicio -> InicioContent(vm, listState)
                    AppViewModel.SubTab.Series -> PosterGrid(vm, shows = true)
                    AppViewModel.SubTab.Peliculas -> PosterGrid(vm, shows = false)
                    AppViewModel.SubTab.Album -> AlbumGrid(vm)
                    AppViewModel.SubTab.Torrents -> TorrentsContent(vm)
                }
            }
            AppViewModel.Tab.Directo -> LiveContent(vm)
            AppViewModel.Tab.Radio -> RadioContent(vm)
            AppViewModel.Tab.Camaras -> CamerasContent(vm)
        }
    }
    // Torrents coge el foco él solo; las demás empiezan en las pestañas.
    val propio = tab == AppViewModel.Tab.MiTv && sub == AppViewModel.SubTab.Torrents
    FocoInicial(tabFocus, alEntrar = remember { vm.lastHomeFocus == null && vm.volverA == null && !propio })
}

@Composable
fun SectionHeader(text: String) {
    Text(text, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 64.dp, top = 8.dp, bottom = 10.dp))
}

@Composable
internal fun InicioContent(vm: AppViewModel, listState: LazyListState, header: (@Composable () -> Unit)? = null) {
    val ctx = LocalContext.current
    val lib by vm.library.collectAsState()
    val prog by vm.progress.collectAsState()
    val extras by vm.extras.collectAsState()
    val busy by vm.busy.collectAsState()
    val continueItems = remember(lib, prog) { vm.continueWatching() }
    val recent = remember(lib, prog) {
        (lib.movies.map { it.addedAt to (it as Any) } + lib.shows.map { it.addedAt to (it as Any) })
            .filter { !vm.isDone(it.second, prog) }.sortedByDescending { it.first }.take(20).map { it.second }
    }

    @Composable
    fun restoring(key: String): Modifier {
        val fr = remember { FocusRequester() }
        if (vm.lastHomeFocus == key) LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
        return Modifier.focusRequester(fr)
    }

    LazyColumn(state = listState, contentPadding = PaddingValues(top = if (header == null) 18.dp else 0.dp, bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        if (header != null) item("header") { header() }
        if (lib.movies.isEmpty() && lib.shows.isEmpty()) {
            item("empty") {
                Text(
                    if (busy) "Preparando tu biblioteca…" else "La biblioteca está vacía. Entra en Ajustes (la rueda) y pulsa Actualizar biblioteca.",
                    color = TextDim, fontSize = 16.sp, modifier = Modifier.padding(start = 64.dp),
                )
            }
        }
        if (extras.events.isNotEmpty()) {
            item("events") {
                Row(Modifier.padding(start = 64.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    extras.events.take(4).forEach { e ->
                        Pill(e.title, leading = { Text(eventDay(e.start, e.allDay), color = Celeste, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) })
                    }
                }
            }
        }
        if (continueItems.isNotEmpty()) {
            item("continue") {
                Column {
                    SectionHeader("Seguir viendo")
                    LazyRow(contentPadding = PaddingValues(horizontal = 64.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        itemsIndexed(continueItems, key = { _, ci -> ci.movie?.path ?: ci.episode!!.path }) { _, ci ->
                            val key = "continue|" + (ci.movie?.path ?: ci.episode!!.path)
                            if (ci.movie != null) {
                                val m = ci.movie
                                ContinueCard(
                                    m.title, ci.progress?.let { "Quedan ${formatRuntime(((it.durationMs - it.positionMs) / 60000).toInt().coerceAtLeast(1))}" } ?: "",
                                    tmdbImage(m.backdrop, "w780"), ci.progress?.fraction ?: 0f,
                                    { vm.lastHomeFocus = key; playMovie(ctx, vm, m, resume = true) }, restoring(key),
                                ) { vm.lastHomeFocus = key }
                            } else {
                                val s = ci.show!!
                                val e = ci.episode!!
                                val p = ci.progress
                                ContinueCard(
                                    s.title,
                                    "T${e.season} · E${e.episode} · " + if (p?.inProgress == true) "quedan ${formatRuntime(((p.durationMs - p.positionMs) / 60000).toInt().coerceAtLeast(1))}" else "siguiente capítulo",
                                    tmdbImage(e.still, "w780") ?: tmdbImage(s.backdrop, "w780"), p?.takeIf { it.inProgress }?.fraction ?: 0f,
                                    { vm.lastHomeFocus = key; playEpisode(ctx, vm, s, e, resume = true) }, restoring(key),
                                ) { vm.lastHomeFocus = key }
                            }
                        }
                    }
                }
            }
        }
        if (recent.isNotEmpty()) {
            item("recent") {
                Column {
                    SectionHeader("Añadida recientemente")
                    LazyRow(contentPadding = PaddingValues(horizontal = 64.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        itemsIndexed(recent, key = { _, it -> if (it is Movie) "m:" + it.path else "s:" + (it as Show).key }) { _, it ->
                            val key = "recent|" + if (it is Movie) it.path else (it as Show).key
                            ItemPoster(vm, it, restoring(key)) { vm.lastHomeFocus = key }
                        }
                    }
                }
            }
        }
        if (lib.photos.isNotEmpty()) {
            item("album") {
                Column {
                    SectionHeader("Álbum")
                    LazyRow(contentPadding = PaddingValues(horizontal = 64.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        itemsIndexed(lib.photos.take(30), key = { _, p -> p.path }) { i, p ->
                            val key = "album|" + p.path
                            FocusBox(onClick = { vm.lastHomeFocus = key; if (p.isVideo) playAlbumVideo(ctx, p) else vm.navigate(Screen.PhotoView(i)) }, onFocused = { vm.lastHomeFocus = key }, modifier = restoring(key).width(220.dp).height(124.dp)) {
                                AlbumThumb(p)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContinueCard(title: String, subtitle: String, image: String?, progress: Float, onClick: () -> Unit, modifier: Modifier, onFocused: () -> Unit) {
    Column(Modifier.width(272.dp)) {
        FocusBox(onClick = onClick, onFocused = onFocused, modifier = modifier.width(272.dp).height(144.dp), focusedScale = 1.04f) {
            Box(Modifier.fillMaxSize().background(Surface1)) {
                PosterImage(image, title)
                if (progress > 0f) ProgressLine(progress, Modifier.align(Alignment.BottomCenter))
            }
        }
        Text(title, color = Color(0xFFE6E6E6), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        Text(subtitle, color = TextDim, fontSize = 12.sp, maxLines = 1)
    }
}

/** Carátula vertical con el título abajo, como en la maqueta. */
@Composable
fun ItemPoster(vm: AppViewModel, item: Any, modifier: Modifier = Modifier, volver: String? = null, onFocused: () -> Unit = {}) {
    val prog by vm.progress.collectAsState()
    val (title, poster, onClick) = when (item) {
        is Movie -> Triple(item.title, tmdbImage(item.poster, "w342"), { vm.volverA = volver; vm.navigate(Screen.MovieDetail(item.path)) })
        is Show -> Triple(item.title, tmdbImage(item.poster, "w342"), { vm.volverA = volver; vm.navigate(Screen.ShowDetail(item.key)) })
        else -> return
    }
    val progress = (item as? Movie)?.let { prog[it.path]?.takeIf { p -> p.inProgress }?.fraction }
    Column(Modifier.width(120.dp)) {
        FocusBox(onClick = onClick, onFocused = onFocused, modifier = modifier.width(120.dp).height(180.dp), focusedScale = 1.06f) {
            Box(Modifier.fillMaxSize().background(Surface1)) {
                PosterImage(poster, title)
                if (item is Movie && item.is4k) Tag("4K", Modifier.align(Alignment.TopStart).padding(4.dp), Accent)
                if (vm.isDone(item, prog)) Tag("✓", Modifier.align(Alignment.TopEnd).padding(4.dp))
                if (progress != null) ProgressLine(progress, Modifier.align(Alignment.BottomCenter))
            }
        }
        GenreLine((item as? Movie)?.genres ?: (item as Show).genres, 120.dp)
    }
}

/** Chip que cambia de opción con cada pulsación (más cómodo con el mando que un desplegable). */
@Composable
fun CycleChip(label: String, options: List<String>, value: String, onChange: (String) -> Unit) {
    Pill("$label: $value", onClick = {
        val i = options.indexOf(value)
        onChange(options[(i + 1) % options.size])
    })
}

@Composable
internal fun PosterGrid(vm: AppViewModel, shows: Boolean) {
    val lib by vm.library.collectAsState()
    val prog by vm.progress.collectAsState()
    var estado by androidx.compose.runtime.saveable.rememberSaveable(shows) { androidx.compose.runtime.mutableStateOf("Por ver") }
    var genero by androidx.compose.runtime.saveable.rememberSaveable(shows) { androidx.compose.runtime.mutableStateOf("Todos") }
    var orden by androidx.compose.runtime.saveable.rememberSaveable(shows) { androidx.compose.runtime.mutableStateOf("Recientes") }
    val all: List<Any> = if (shows) lib.shows else lib.movies
    val genres = remember(all) {
        listOf("Todos") + all.flatMap { (it as? Movie)?.genres ?: (it as Show).genres }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
    }
    fun started(it: Any) = when (it) {
        is Movie -> prog[it.path]?.inProgress == true
        is Show -> !vm.isDone(it, prog) && it.episodes.any { e -> prog[e.path]?.let { p -> p.done || p.inProgress } == true }
        else -> false
    }
    val items = remember(all, prog, estado, genero, orden) {
        all.filter {
            when (estado) {
                "Por ver" -> !vm.isDone(it, prog)
                "Empezadas" -> started(it)
                "Vistas" -> vm.isDone(it, prog)
                else -> true
            }
        }
            .filter { genero == "Todos" || genero in ((it as? Movie)?.genres ?: (it as Show).genres) }
            .let { l ->
                when (orden) {
                    "Título" -> l.sortedBy { NameParser.naturalKey((it as? Movie)?.title ?: (it as Show).title) }
                    "Año" -> l.sortedByDescending { (it as? Movie)?.year ?: (it as Show).year ?: 0 }
                    "Valoración" -> l.sortedByDescending { (it as? Movie)?.rating ?: (it as Show).rating ?: 0.0 }
                    else -> l.sortedByDescending { (it as? Movie)?.addedAt ?: (it as Show).addedAt }
                }
            }
    }
    // Si la que se abrió ya no sale (se ha terminado o borrado), el foco va a la que ocupa su sitio.
    fun keyOf(it: Any) = if (it is Movie) "m:" + it.path else "s:" + (it as Show).key
    var abierta by androidx.compose.runtime.saveable.rememberSaveable(shows) { androidx.compose.runtime.mutableIntStateOf(0) }
    remember(shows) {
        if (vm.volverA != null && items.isNotEmpty() && items.none { keyOf(it) == vm.volverA }) vm.volverA = keyOf(items[abierta.coerceIn(items.indices)])
        true
    }
    Column {
        Row(Modifier.padding(start = 56.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // A la vista y con una sola pulsación, en vez de ir pasando de una opción a otra.
            PillGroup {
                listOf("Por ver", "Empezadas", "Vistas", "Todas").forEach { e -> GroupTab(e, selected = e == estado, onClick = { estado = e }, small = true) }
            }
            CycleChip("Género", genres, genero) { genero = it }
            CycleChip("Orden", listOf("Recientes", "Título", "Año", "Valoración"), orden) { orden = it }
        }
        if (items.isEmpty()) {
            Text(
                if (all.isEmpty()) (if (shows) "No hay series en el disco." else "No hay películas en la carpeta Películas.")
                else if (genero != "Todos") "Nada con estos filtros."
                else when (estado) {
                    "Por ver" -> if (shows) "Has visto todas las series. Están en «Vistas»." else "Has visto todas las películas. Están en «Vistas»."
                    "Empezadas" -> if (shows) "No hay ninguna serie a medias." else "No hay ninguna película a medias."
                    else -> if (shows) "Las series pasan aquí solas al terminar todos sus capítulos." else "Las películas pasan aquí solas al terminar de verlas."
                },
                color = TextDim, modifier = Modifier.padding(start = 64.dp, top = 24.dp),
            )
            return@Column
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(120.dp),
            contentPadding = PaddingValues(start = 64.dp, end = 64.dp, top = 18.dp, bottom = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            itemsIndexed(items, key = { _, it -> keyOf(it) }) { i, it ->
                val key = keyOf(it)
                ItemPoster(vm, it, Modifier.volver(vm, key), volver = key, onFocused = { abierta = i })
            }
        }
    }
}

@Composable
internal fun AlbumGrid(vm: AppViewModel) {
    val ctx = LocalContext.current
    val lib by vm.library.collectAsState()
    var tipo by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("Todo") }
    var anio by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("Todos") }
    fun yearOf(p: es.paco.cine.data.Photo) = if (p.addedAt > 0) java.time.Instant.ofEpochMilli(p.addedAt).atZone(java.time.ZoneId.systemDefault()).year.toString() else ""
    val years = remember(lib) { listOf("Todos") + lib.photos.map { yearOf(it) }.filter { it.isNotBlank() }.distinct().sortedDescending() }
    val shown = remember(lib, tipo, anio) {
        lib.photos.filter { tipo == "Todo" || (tipo == "Vídeos") == it.isVideo }.filter { anio == "Todos" || yearOf(it) == anio }
    }
    // Cada carpeta es un grupo, con su nombre como título.
    val groups = remember(shown) { shown.groupBy { it.path.substringBeforeLast('/') } }
    // Izquierda: qué mostrar y años, como en Directo (una pulsación filtra). Derecha: cuadrícula.
    Row(Modifier.fillMaxSize().padding(start = 56.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        androidx.compose.foundation.lazy.LazyColumn(
            Modifier.width(150.dp).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(top = 6.dp, bottom = 40.dp),
        ) {
            items(listOf("Todo", "Vídeos", "Fotos"), key = { "t:$it" }) { t ->
                GroupTab(t, selected = t == tipo, onClick = { tipo = t }, small = true)
            }
            item("anio-h") {
                Text("Año", color = TextDim, fontSize = 14.sp, modifier = Modifier.padding(start = 14.dp, top = 14.dp, bottom = 2.dp))
            }
            items(years, key = { "y:$it" }) { y ->
                GroupTab(y, selected = y == anio, onClick = { anio = y }, small = true)
            }
        }
        if (shown.isEmpty()) {
            Text(
                if (lib.photos.isEmpty()) "No hay fotos ni vídeos. El Álbum lee la carpeta \"Álbum\" del disco (se puede cambiar en Ajustes); pulsa Actualizar biblioteca en Ajustes." else "Nada con estos filtros.",
                color = TextDim, fontSize = 15.sp, modifier = Modifier.weight(1f).padding(top = 12.dp, end = 64.dp),
            )
            return@Row
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(220.dp),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(end = 56.dp, top = 6.dp, bottom = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            groups.forEach { (folder, list) ->
                item(key = "h:$folder", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                    Text(NameParser.printable(folder.substringAfterLast('/')), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
                itemsIndexed(list, key = { _, p -> p.path }) { _, p ->
                    val i = lib.photos.indexOf(p)
                    FocusBox(onClick = { if (p.isVideo) playAlbumVideo(ctx, p) else { vm.volverA = "a:" + p.path; vm.navigate(Screen.PhotoView(i)) } }, modifier = Modifier.volver(vm, "a:" + p.path).height(124.dp)) {
                        AlbumThumb(p)
                    }
                }
            }
        }
    }
}

/** Lo que cuenta la campana: los avisos del tiempo y lo que queda hoy en el calendario. */
internal fun bellLines(extras: Extras, now: LocalDateTime): List<String> =
    extras.warnings.map { "⚠ " + it.text } +
        extras.events.filter { it.isOn(now.toLocalDate()) && it.end.isAfter(now) }.map { "${eventDay(it.start, it.allDay)} · ${it.title}" }

private fun eventDay(t: LocalDateTime, allDay: Boolean): String {
    val today = java.time.LocalDate.now()
    // Ya ha empezado (un viaje de varios días, por ejemplo).
    if (t.toLocalDate().isBefore(today)) return "Hoy"
    val day = when (t.toLocalDate()) {
        today -> "Hoy"
        today.plusDays(1) -> "Mañana"
        else -> t.format(DateTimeFormatter.ofPattern("EEE d", java.util.Locale("es", "ES"))).replaceFirstChar { it.uppercase() }
    }
    return if (allDay) day else "$day ${t.format(DateTimeFormatter.ofPattern("HH:mm"))}"
}

/** Datos de cabecera de una ficha (título, año, duración…). */
data class Hero(val title: String, val info: String, val overview: String, val backdrop: String?)

fun Movie.hero() = Hero(
    title,
    listOfNotNull(year?.toString(), formatRuntime(runtime).ifBlank { null }, rating?.let { "★ %.1f".format(it) }, genres.take(3).joinToString(", ").ifBlank { null }).joinToString("  ·  "),
    overview,
    tmdbImage(backdrop, "w1280"),
)

fun Show.hero() = Hero(
    title,
    listOfNotNull(year?.toString(), "${seasons.size} temporada" + if (seasons.size != 1) "s" else "", rating?.let { "★ %.1f".format(it) }, genres.take(3).joinToString(", ").ifBlank { null }).joinToString("  ·  "),
    overview,
    tmdbImage(backdrop, "w1280"),
)
