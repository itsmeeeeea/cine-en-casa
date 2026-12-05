package es.paco.cine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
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
import es.paco.cine.data.Show
import es.paco.cine.data.SmbImage
import es.paco.cine.data.tmdbImage
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Pastilla de la barra superior (pestañas y datos de la derecha). */
@Composable
fun Pill(
    text: String,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    trailingDim: String? = null,
) {
    val content: @Composable (Boolean) -> Unit = { focused ->
        Row(
            Modifier
                .height(40.dp)
                .background(if (selected) Color.White else PillBg, RoundedCornerShape(50))
                .border(1.dp, if (focused) Celeste else if (selected) Color.White else PillBorder, RoundedCornerShape(50))
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            leading?.invoke()
            Text(text, color = if (selected) Color.Black else Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            if (trailingDim != null) Text(trailingDim, color = TextDim, fontSize = 17.sp, maxLines = 1)
        }
    }
    if (onClick != null) {
        FocusBox(onClick = onClick, shape = RoundedCornerShape(50), focusedScale = 1.05f, modifier = modifier) { f -> content(f) }
    } else {
        Box(modifier) { content(false) }
    }
}

@Composable
fun TopBar(vm: AppViewModel, tabFocus: FocusRequester) {
    val tab by vm.tab.collectAsState()
    val extras by vm.extras.collectAsState()
    val now by produceState(LocalDateTime.now()) {
        while (true) { value = LocalDateTime.now(); delay(10_000) }
    }
    Row(Modifier.fillMaxWidth().padding(start = 64.dp, end = 64.dp, top = 36.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val tabs = listOf(AppViewModel.Tab.MiTv to "Mi TV", AppViewModel.Tab.Directo to "Directo", AppViewModel.Tab.Radio to "Radio", AppViewModel.Tab.Camaras to "Cámaras")
            tabs.forEach { (t, label) ->
                Pill(label, selected = tab == t, onClick = { vm.tab.value = t }, modifier = if (tab == t) Modifier.focusRequester(tabFocus) else Modifier)
            }
        }
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val w = extras.weather
            val warn = extras.warnings.firstOrNull()
            if (w != null) {
                Pill(
                    "${w.temp} °C", leading = { WeatherIcon(w.code) },
                    trailingDim = if (warn != null) "⚠ ${warn.text}" else extras.place.ifBlank { null },
                )
            }
            Pill(now.format(DateTimeFormatter.ofPattern("HH:mm")))
            Pill("Sin avisos", leading = { BellIcon() })
            FocusBox(onClick = { vm.navigate(Screen.Settings) }, shape = CircleShape, focusedScale = 1.08f) { f ->
                Box(
                    Modifier.size(40.dp).background(PillBg, CircleShape).border(1.dp, if (f) Celeste else PillBorder, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { GearIcon() }
            }
        }
    }
}

@Composable
fun SubTabs(vm: AppViewModel) {
    val sub by vm.subTab.collectAsState()
    Row(Modifier.padding(start = 64.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(26.dp), verticalAlignment = Alignment.Top) {
        listOf(AppViewModel.SubTab.Inicio to "Inicio", AppViewModel.SubTab.Series to "Series", AppViewModel.SubTab.Peliculas to "Películas", AppViewModel.SubTab.Album to "Álbum").forEach { (t, label) ->
            FocusBox(onClick = { vm.subTab.value = t }, shape = RoundedCornerShape(4.dp), focusedScale = 1.05f) { f ->
                Column(Modifier.padding(horizontal = 2.dp, vertical = 2.dp)) {
                    Text(label, color = if (sub == t || f) Color.White else TextDim, fontSize = 17.sp, fontWeight = if (sub == t) FontWeight.SemiBold else FontWeight.Normal)
                    Box(Modifier.padding(top = 4.dp).width(if (sub == t) 40.dp else 0.dp).height(2.dp).background(Celeste))
                }
            }
        }
        FocusBox(onClick = { vm.navigate(Screen.Search) }, shape = RoundedCornerShape(4.dp), focusedScale = 1.05f) { f ->
            Text("Buscar", color = if (f) Color.White else TextDim, fontSize = 17.sp, modifier = Modifier.padding(2.dp))
        }
    }
}

@Composable
fun HomeScreen(vm: AppViewModel, listState: LazyListState) {
    val tab by vm.tab.collectAsState()
    val sub by vm.subTab.collectAsState()
    val tabFocus = remember { FocusRequester() }
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        TopBar(vm, tabFocus)
        when (tab) {
            AppViewModel.Tab.MiTv -> {
                SubTabs(vm)
                when (sub) {
                    AppViewModel.SubTab.Inicio -> InicioContent(vm, listState)
                    AppViewModel.SubTab.Series -> PosterGrid(vm, shows = true)
                    AppViewModel.SubTab.Peliculas -> PosterGrid(vm, shows = false)
                    AppViewModel.SubTab.Album -> AlbumGrid(vm)
                }
            }
            AppViewModel.Tab.Directo -> LiveContent(vm)
            AppViewModel.Tab.Radio -> RadioContent(vm)
            AppViewModel.Tab.Camaras -> CamerasContent(vm)
        }
    }
    LaunchedEffect(Unit) { if (vm.lastHomeFocus == null) runCatching { tabFocus.requestFocus() } }
}

@Composable
fun SectionHeader(text: String) {
    Text(text, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 64.dp, top = 8.dp, bottom = 10.dp))
}

@Composable
private fun InicioContent(vm: AppViewModel, listState: LazyListState) {
    val ctx = LocalContext.current
    val lib by vm.library.collectAsState()
    val prog by vm.progress.collectAsState()
    val extras by vm.extras.collectAsState()
    val busy by vm.busy.collectAsState()
    val continueItems = remember(lib, prog) { vm.continueWatching() }
    val recent = remember(lib) {
        (lib.movies.map { it.addedAt to (it as Any) } + lib.shows.map { it.addedAt to (it as Any) })
            .sortedByDescending { it.first }.take(20).map { it.second }
    }

    @Composable
    fun restoring(key: String): Modifier {
        val fr = remember { FocusRequester() }
        if (vm.lastHomeFocus == key) LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
        return Modifier.focusRequester(fr)
    }

    LazyColumn(state = listState, contentPadding = PaddingValues(top = 18.dp, bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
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
                            FocusBox(onClick = { vm.lastHomeFocus = key; vm.navigate(Screen.PhotoView(i)) }, onFocused = { vm.lastHomeFocus = key }, modifier = restoring(key).width(220.dp).height(124.dp)) {
                                Box(Modifier.fillMaxSize().background(Surface1)) {
                                    AsyncImage(SmbImage(p.path), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                }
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
                if (image != null) AsyncImage(image, title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                if (progress > 0f) ProgressLine(progress, Modifier.align(Alignment.BottomCenter))
            }
        }
        Text(title, color = Color(0xFFE6E6E6), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        Text(subtitle, color = TextDim, fontSize = 12.sp, maxLines = 1)
    }
}

/** Carátula vertical con el título abajo, como en la maqueta. */
@Composable
fun ItemPoster(vm: AppViewModel, item: Any, modifier: Modifier = Modifier, onFocused: () -> Unit = {}) {
    val prog by vm.progress.collectAsState()
    val (title, poster, onClick) = when (item) {
        is Movie -> Triple(item.title, tmdbImage(item.poster, "w342"), { vm.navigate(Screen.MovieDetail(item.path)) })
        is Show -> Triple(item.title, tmdbImage(item.poster, "w342"), { vm.navigate(Screen.ShowDetail(item.key)) })
        else -> return
    }
    val progress = (item as? Movie)?.let { prog[it.path]?.takeIf { p -> p.inProgress }?.fraction }
    FocusBox(onClick = onClick, onFocused = onFocused, modifier = modifier.width(120.dp).height(180.dp), focusedScale = 1.06f) {
        Box(Modifier.fillMaxSize().background(Surface1)) {
            if (poster != null) AsyncImage(poster, title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else {
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))))
                Text(title, color = Color.White, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.BottomStart).padding(10.dp))
            }
            if (item is Movie && item.is4k) Tag("4K", Modifier.align(Alignment.TopStart).padding(4.dp), Accent)
            if (item is Movie && prog[item.path]?.watched == true) Tag("✓", Modifier.align(Alignment.TopEnd).padding(4.dp))
            if (progress != null) ProgressLine(progress, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun PosterGrid(vm: AppViewModel, shows: Boolean) {
    val lib by vm.library.collectAsState()
    val items: List<Any> = if (shows) lib.shows else lib.movies
    val first = remember { FocusRequester() }
    if (items.isEmpty()) {
        Text(if (shows) "No hay series en el disco." else "No hay películas en el disco.", color = TextDim, modifier = Modifier.padding(start = 64.dp, top = 24.dp))
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(120.dp),
        contentPadding = PaddingValues(start = 64.dp, end = 64.dp, top = 22.dp, bottom = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        itemsIndexed(items, key = { _, it -> if (it is Movie) "m:" + it.path else "s:" + (it as Show).key }) { _, it ->
            ItemPoster(vm, it)
        }
    }
}

@Composable
private fun AlbumGrid(vm: AppViewModel) {
    val lib by vm.library.collectAsState()
    if (lib.photos.isEmpty()) {
        Text(
            "No hay fotos. Crea en el disco una carpeta llamada \"Álbum\" o \"Fotos\" con tus fotos y pulsa Actualizar biblioteca en Ajustes.",
            color = TextDim, fontSize = 15.sp, modifier = Modifier.padding(start = 64.dp, top = 24.dp, end = 64.dp),
        )
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(220.dp),
        contentPadding = PaddingValues(start = 64.dp, end = 64.dp, top = 22.dp, bottom = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        itemsIndexed(lib.photos, key = { _, p -> p.path }) { i, p ->
            FocusBox(onClick = { vm.navigate(Screen.PhotoView(i)) }, modifier = Modifier.height(124.dp)) {
                Box(Modifier.fillMaxSize().background(Surface1)) {
                    AsyncImage(SmbImage(p.path), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
            }
        }
    }
}

private fun eventDay(t: LocalDateTime, allDay: Boolean): String {
    val today = java.time.LocalDate.now()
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
