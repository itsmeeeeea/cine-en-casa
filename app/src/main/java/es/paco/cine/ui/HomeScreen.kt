package es.paco.cine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import es.paco.cine.data.Movie
import es.paco.cine.data.Show
import es.paco.cine.data.tmdbImage

/** What the big banner at the top shows: the last focused item. */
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

@Composable
private fun HeroBanner(heroState: State<Hero?>, libSummary: String) {
    // Espera un instante antes de cambiar el fondo para no cargar imágenes al pasar rápido por las carátulas.
    val hero by produceState<Hero?>(initialValue = heroState.value, heroState.value) {
        delay(220)
        value = heroState.value
    }
    Box(Modifier.fillMaxWidth().height(218.dp)) {
        Column(Modifier.padding(start = 48.dp, top = 28.dp, end = 440.dp).height(190.dp)) {
            val h = hero
            if (h == null) {
                Text("Cine en casa", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                Text(libSummary, color = TextDim, fontSize = 16.sp)
            } else {
                Text(h.title, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(h.info, color = TextDim, fontSize = 14.sp, modifier = Modifier.padding(vertical = 6.dp))
                Text(h.overview, color = Color(0xFFE6E6E6), fontSize = 14.sp, maxLines = 5, overflow = TextOverflow.Ellipsis, lineHeight = 19.sp)
            }
        }
    }
}

@Composable
fun HomeScreen(vm: AppViewModel, listState: LazyListState) {
    val ctx = LocalContext.current
    val lib by vm.library.collectAsState()
    val prog by vm.progress.collectAsState()
    val busy by vm.busy.collectAsState()
    val continueItems = remember(lib, prog) { vm.continueWatching() }
    val heroState = remember { mutableStateOf<Hero?>(null) }

    val recent = remember(lib) {
        (lib.movies.map { it.addedAt to (it as Any) } + lib.shows.map { it.addedAt to (it as Any) })
            .sortedByDescending { it.first }.take(20).map { it.second }
    }
    val genres = remember(lib) {
        val map = linkedMapOf<String, MutableList<Any>>()
        lib.movies.forEach { m -> m.genres.forEach { g -> map.getOrPut(g) { mutableListOf() } += m } }
        lib.shows.forEach { s -> s.genres.forEach { g -> map.getOrPut(g) { mutableListOf() } += s } }
        map.entries.filter { it.value.size >= 3 }.sortedByDescending { it.value.size }.map { it.key to it.value.toList() }
    }
    val summary = when {
        lib.movies.isNotEmpty() || lib.shows.isNotEmpty() -> "${lib.movies.size} películas · ${lib.shows.size} series"
        busy -> "Preparando tu biblioteca…"
        else -> "La biblioteca está vacía. Pulsa Actualizar o revisa Ajustes."
    }

    /** Remembers which card had the focus and gives it back when returning to this screen. */
    @Composable
    fun rememberRestoringFocus(key: String, isDefault: Boolean): Modifier {
        val fr = remember { FocusRequester() }
        val target = vm.lastHomeFocus ?: if (isDefault) key else null
        if (target == key) {
            LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
        }
        return Modifier.focusRequester(fr)
    }

    fun itemKey(item: Any) = when (item) {
        is Movie -> "m:" + item.path
        is Show -> "s:" + item.key
        else -> item.hashCode().toString()
    }

    @Composable
    fun ItemCard(row: String, item: Any, isDefault: Boolean) {
        val key = "$row|${itemKey(item)}"
        val mod = rememberRestoringFocus(key, isDefault)
        when (item) {
            is Movie -> PosterCard(
                title = item.title, poster = tmdbImage(item.poster, "w342"),
                onClick = { vm.navigate(Screen.MovieDetail(item.path)) },
                onFocused = { vm.lastHomeFocus = key; heroState.value = item.hero() },
                progress = prog[item.path]?.takeIf { it.inProgress }?.fraction,
                watched = prog[item.path]?.watched == true,
                badge = if (item.is4k) "4K" else null,
                modifier = mod,
            )
            is Show -> PosterCard(
                title = item.title, poster = tmdbImage(item.poster, "w342"),
                onClick = { vm.navigate(Screen.ShowDetail(item.key)) },
                onFocused = { vm.lastHomeFocus = key; heroState.value = item.hero() },
                watched = item.episodes.isNotEmpty() && item.episodes.all { prog[it.path]?.watched == true },
                modifier = mod,
            )
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HeroBanner(heroState, summary)
        CornerInfo(vm, Modifier.align(Alignment.TopEnd).padding(top = 18.dp, end = 28.dp))
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = 60.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize().padding(top = 218.dp),
        ) {
            item("menu") {
                Row(Modifier.padding(start = 48.dp, top = 4.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val noRows = continueItems.isEmpty() && recent.isEmpty()
                    TvButton("Buscar", { vm.lastHomeFocus = "menu|search"; vm.navigate(Screen.Search) }, rememberRestoringFocus("menu|search", noRows))
                    TvButton("TV en directo", { vm.lastHomeFocus = "menu|tv"; vm.navigate(Screen.Live) }, rememberRestoringFocus("menu|tv", false))
                    TvButton("Cámaras", { vm.lastHomeFocus = "menu|cams"; vm.navigate(Screen.Cameras) }, rememberRestoringFocus("menu|cams", false))
                    TvButton(if (busy) "Actualizando…" else "Actualizar biblioteca", { vm.rescan() }, rememberRestoringFocus("menu|scan", false))
                    TvButton("Ajustes", { vm.lastHomeFocus = "menu|settings"; vm.navigate(Screen.Settings) }, rememberRestoringFocus("menu|settings", false))
                }
            }
            if (continueItems.isNotEmpty()) {
                item("continue") {
                    Column {
                        SectionTitle("Seguir viendo")
                        LazyRow(contentPadding = PaddingValues(horizontal = 48.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            itemsIndexed(continueItems, key = { _, ci -> ci.movie?.path ?: ci.episode!!.path }) { index, ci ->
                                val key = "continue|" + (ci.movie?.path ?: ci.episode!!.path)
                                val mod = rememberRestoringFocus(key, index == 0)
                                if (ci.movie != null) {
                                    val m = ci.movie
                                    WideCard(
                                        title = m.title, subtitle = ci.progress?.let { "Quedan ${formatTime(it.durationMs - it.positionMs)}" } ?: "",
                                        image = tmdbImage(m.backdrop, "w780") ?: tmdbImage(m.poster, "w342"),
                                        onClick = { playMovie(ctx, vm, m, resume = true) },
                                        onFocused = { vm.lastHomeFocus = key; heroState.value = m.hero() },
                                        progress = ci.progress?.fraction, modifier = mod,
                                    )
                                } else {
                                    val s = ci.show!!
                                    val e = ci.episode!!
                                    WideCard(
                                        title = s.title, subtitle = episodeLabel(e),
                                        image = tmdbImage(e.still, "w780") ?: tmdbImage(s.backdrop, "w780"),
                                        onClick = { playEpisode(ctx, vm, s, e, resume = true) },
                                        onFocused = { vm.lastHomeFocus = key; heroState.value = s.hero().copy(info = episodeLabel(e), overview = e.overview.ifBlank { s.overview }) },
                                        progress = ci.progress?.takeIf { it.inProgress }?.fraction, modifier = mod,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            fun row(key: String, title: String, list: List<Any>, defaultFirst: Boolean = false) {
                if (list.isEmpty()) return
                item(key) {
                    Column {
                        SectionTitle(title)
                        LazyRow(contentPadding = PaddingValues(horizontal = 48.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            itemsIndexed(list, key = { _, it -> itemKey(it) }) { i, it ->
                                ItemCard(key, it, defaultFirst && i == 0)
                            }
                        }
                    }
                }
            }
            row("recent", "Añadidas recientemente", recent, defaultFirst = continueItems.isEmpty())
            row("movies", "Películas", lib.movies)
            row("shows", "Series", lib.shows)
            genres.forEach { (g, list) -> row("g_$g", g, list) }
        }
    }
}

@Composable
fun Width(w: Int) = androidx.compose.foundation.layout.Spacer(Modifier.width(w.dp))
