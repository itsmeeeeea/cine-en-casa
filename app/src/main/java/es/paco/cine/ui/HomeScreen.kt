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
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
fun HomeScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    val lib by vm.library.collectAsState()
    val prog by vm.progress.collectAsState()
    val busy by vm.busy.collectAsState()
    val continueItems = remember(lib, prog) { vm.continueWatching() }
    var hero by remember { mutableStateOf<Hero?>(null) }
    val firstFocus = remember { FocusRequester() }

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

    @Composable
    fun ItemCard(item: Any, focusRequester: FocusRequester? = null) {
        val mod = if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier
        when (item) {
            is Movie -> PosterCard(
                title = item.title, poster = tmdbImage(item.poster, "w342"),
                onClick = { vm.navigate(Screen.MovieDetail(item.path)) },
                onFocused = { hero = item.hero() },
                progress = prog[item.path]?.takeIf { it.inProgress }?.fraction,
                watched = prog[item.path]?.watched == true,
                badge = if (item.is4k) "4K" else null,
                modifier = mod,
            )
            is Show -> PosterCard(
                title = item.title, poster = tmdbImage(item.poster, "w342"),
                onClick = { vm.navigate(Screen.ShowDetail(item.key)) },
                onFocused = { hero = item.hero() },
                watched = item.episodes.isNotEmpty() && item.episodes.all { prog[it.path]?.watched == true },
                modifier = mod,
            )
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Backdrop(hero?.backdrop, Modifier.fillMaxWidth().height(380.dp))
        Column(Modifier.fillMaxSize()) {
            // Banner text
            Column(Modifier.padding(start = 48.dp, top = 28.dp, end = 400.dp).height(190.dp)) {
                val h = hero
                if (h == null) {
                    Text("Cine en casa", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (lib.movies.isEmpty() && lib.shows.isEmpty()) {
                            if (busy) "Preparando tu biblioteca…" else "La biblioteca está vacía. Pulsa Actualizar o revisa Ajustes."
                        } else "${lib.movies.size} películas · ${lib.shows.size} series",
                        color = TextDim, fontSize = 16.sp,
                    )
                } else {
                    Text(h.title, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(h.info, color = TextDim, fontSize = 14.sp, modifier = Modifier.padding(vertical = 6.dp))
                    Text(h.overview, color = Color(0xFFE6E6E6), fontSize = 14.sp, maxLines = 5, overflow = TextOverflow.Ellipsis, lineHeight = 19.sp)
                }
            }

            LazyColumn(
                contentPadding = PaddingValues(bottom = 60.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item("menu") {
                    Row(Modifier.padding(start = 48.dp, top = 4.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvButton("Buscar", { vm.navigate(Screen.Search) }, Modifier.focusRequester(if (continueItems.isEmpty() && recent.isEmpty()) firstFocus else FocusRequester()))
                        TvButton(if (busy) "Actualizando…" else "Actualizar biblioteca", { vm.rescan() })
                        TvButton("Ajustes", { vm.navigate(Screen.Settings) })
                    }
                }
                if (continueItems.isNotEmpty()) {
                    item("continue") {
                        Column {
                            SectionTitle("Seguir viendo")
                            LazyRow(contentPadding = PaddingValues(horizontal = 48.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                items(continueItems, key = { it.movie?.path ?: it.episode!!.path }) { ci ->
                                    val index = continueItems.indexOf(ci)
                                    val mod = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier
                                    if (ci.movie != null) {
                                        val m = ci.movie
                                        WideCard(
                                            title = m.title, subtitle = ci.progress?.let { "Quedan ${formatTime(it.durationMs - it.positionMs)}" } ?: "",
                                            image = tmdbImage(m.backdrop, "w780") ?: tmdbImage(m.poster, "w342"),
                                            onClick = { playMovie(ctx, vm, m, resume = true) },
                                            onFocused = { hero = m.hero() },
                                            progress = ci.progress?.fraction, modifier = mod,
                                        )
                                    } else {
                                        val s = ci.show!!
                                        val e = ci.episode!!
                                        WideCard(
                                            title = s.title, subtitle = episodeLabel(e),
                                            image = tmdbImage(e.still, "w780") ?: tmdbImage(s.backdrop, "w780"),
                                            onClick = { playEpisode(ctx, vm, s, e, resume = true) },
                                            onFocused = { hero = s.hero().copy(info = episodeLabel(e), overview = e.overview.ifBlank { s.overview }) },
                                            progress = ci.progress?.takeIf { it.inProgress }?.fraction, modifier = mod,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                fun row(key: String, title: String, list: List<Any>, focusFirst: Boolean = false) {
                    if (list.isEmpty()) return
                    item(key) {
                        Column {
                            SectionTitle(title)
                            LazyRow(contentPadding = PaddingValues(horizontal = 48.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                items(list.size) { i ->
                                    ItemCard(list[i], if (focusFirst && i == 0) firstFocus else null)
                                }
                            }
                        }
                    }
                }
                row("recent", "Añadidas recientemente", recent, focusFirst = continueItems.isEmpty())
                row("movies", "Películas", lib.movies)
                row("shows", "Series", lib.shows)
                genres.forEach { (g, list) -> row("g_$g", g, list) }
            }
        }
    }

    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }
}

@Composable
fun Width(w: Int) = androidx.compose.foundation.layout.Spacer(Modifier.width(w.dp))
