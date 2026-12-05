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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import es.paco.cine.data.tmdbImage

@Composable
fun MovieDetailScreen(vm: AppViewModel, path: String) {
    val ctx = LocalContext.current
    val lib by vm.library.collectAsState()
    val prog by vm.progress.collectAsState()
    val movie = lib.movies.firstOrNull { it.path == path } ?: return
    val p = prog[movie.path]
    val playFocus = remember { FocusRequester() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Backdrop(tmdbImage(movie.backdrop, "w1280"), Modifier.fillMaxSize())
        Row(Modifier.fillMaxSize().padding(start = 56.dp, top = 48.dp, end = 56.dp)) {
            if (movie.poster != null) {
                AsyncImage(
                    model = tmdbImage(movie.poster, "w500"), contentDescription = movie.title, contentScale = ContentScale.Crop,
                    modifier = Modifier.width(220.dp).height(330.dp).background(Surface1, RoundedCornerShape(8.dp)),
                )
                Gap(36.dp)
            }
            Column(Modifier.fillMaxWidth(0.75f)) {
                Text(movie.title, color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                Text(movie.hero().info, color = TextDim, fontSize = 15.sp, modifier = Modifier.padding(vertical = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (movie.is4k) Tag("4K", color = Accent)
                    if (movie.subtitles.isNotEmpty()) Tag("Subtítulos")
                    if (p?.watched == true) Tag("✓ Vista")
                }
                Gap(10.dp)
                Text(
                    movie.overview.ifBlank { "Sin sinopsis. Si la película no es la correcta, usa \"Corregir\"." },
                    color = Color(0xFFE6E6E6), fontSize = 16.sp, lineHeight = 22.sp, maxLines = 7, overflow = TextOverflow.Ellipsis,
                )
                Gap(10.dp)
                if (movie.director != null) Text("Dirección: ${movie.director}", color = TextDim, fontSize = 14.sp)
                if (movie.cast.isNotEmpty()) Text("Reparto: ${movie.cast.take(6).joinToString(", ")}", color = TextDim, fontSize = 14.sp, maxLines = 2)
                if (movie.is4k) Text("Este Fire Stick muestra hasta 1080p: los archivos 4K pueden ir a tirones.", color = Color(0xFFFFB74D), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                Gap(22.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (p?.inProgress == true) {
                        TvButton("▶ Reanudar (${formatTime(p.positionMs)})", { playMovie(ctx, vm, movie, resume = true) }, Modifier.focusRequester(playFocus), primary = true)
                        TvButton("Desde el principio", { playMovie(ctx, vm, movie, resume = false) })
                    } else {
                        TvButton("▶ Reproducir", { playMovie(ctx, vm, movie, resume = false) }, Modifier.focusRequester(playFocus), primary = true)
                    }
                    TvButton(if (p?.watched == true) "Marcar no vista" else "Marcar vista", { vm.setWatched(listOf(movie.path), p?.watched != true) })
                    TvButton("Corregir", { vm.navigate(Screen.FixMatch(false, movie.path, movie.fileTitle)) })
                }
                Gap(14.dp)
                Text("Archivo: ${movie.path}", color = Color(0xFF777780), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    LaunchedEffect(movie.path) { runCatching { playFocus.requestFocus() } }
}

@Composable
fun ShowDetailScreen(vm: AppViewModel, key: String) {
    val ctx = LocalContext.current
    val lib by vm.library.collectAsState()
    val prog by vm.progress.collectAsState()
    val show = lib.shows.firstOrNull { it.key == key } ?: return
    val next = remember(show, prog) { vm.nextEpisode(show) }
    var season by rememberSaveable(key) { mutableIntStateOf(next?.season ?: show.seasons.firstOrNull() ?: 1) }
    val playFocus = remember { FocusRequester() }
    val episodes = show.episodes.filter { it.season == season }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Backdrop(tmdbImage(show.backdrop, "w1280"), Modifier.fillMaxSize())
        Row(Modifier.fillMaxSize().padding(start = 56.dp, top = 40.dp, end = 32.dp)) {
            Column(Modifier.fillMaxWidth(0.42f).fillMaxHeight()) {
                Text(show.title, color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                Text(show.hero().info, color = TextDim, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp))
                Text(show.overview.ifBlank { "Sin sinopsis." }, color = Color(0xFFE6E6E6), fontSize = 15.sp, lineHeight = 21.sp, maxLines = 8, overflow = TextOverflow.Ellipsis)
                Gap(8.dp)
                if (show.cast.isNotEmpty()) Text("Reparto: ${show.cast.take(5).joinToString(", ")}", color = TextDim, fontSize = 13.sp, maxLines = 2)
                Gap(20.dp)
                if (next != null) {
                    val np = prog[next.path]
                    TvButton(
                        (if (np?.inProgress == true) "▶ Reanudar " else "▶ Reproducir ") + "T${next.season} E${next.episode}",
                        { playEpisode(ctx, vm, show, next, resume = true) },
                        Modifier.focusRequester(playFocus), primary = true,
                    )
                }
                Gap(12.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val allWatched = show.episodes.all { prog[it.path]?.watched == true }
                    TvButton(if (allWatched) "Marcar no vista" else "Marcar serie vista", { vm.setWatched(show.episodes.map { it.path }, !allWatched) })
                    TvButton("Corregir", { vm.navigate(Screen.FixMatch(true, show.key, show.title)) })
                }
            }
            Gap(28.dp)
            Column(Modifier.fillMaxSize()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp)) {
                    items(show.seasons) { s ->
                        FocusBox(onClick = { season = s }, onFocused = { season = s }, shape = RoundedCornerShape(50), focusedScale = 1.05f) { f ->
                            Text(
                                "Temporada $s", fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                                color = if (f) Color.Black else Color.White,
                                modifier = Modifier.background(if (f) Color.White else if (s == season) Accent else Color(0x33FFFFFF)).padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp)) {
                    items(episodes, key = { it.path }) { e ->
                        val ep = prog[e.path]
                        FocusBox(onClick = { playEpisode(ctx, vm, show, e, resume = true) }, focusedScale = 1.02f, modifier = Modifier.fillMaxWidth()) { f ->
                            Row(Modifier.fillMaxWidth().background(if (f) Color(0x55FFFFFF) else Color(0x22FFFFFF)).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(160.dp).height(90.dp).background(Surface1, RoundedCornerShape(6.dp))) {
                                    if (e.still != null) AsyncImage(model = tmdbImage(e.still, "w300"), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    if (ep?.inProgress == true) ProgressLine(ep.fraction, Modifier.align(Alignment.BottomCenter))
                                    if (ep?.watched == true) Tag("✓", Modifier.align(Alignment.TopEnd).padding(4.dp))
                                }
                                Gap(14.dp)
                                Column {
                                    Text("${e.episode}. ${e.title.ifBlank { "Episodio ${e.episode}" }}", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        listOfNotNull(formatRuntime(e.runtime).ifBlank { null }, if (e.is4k) "4K" else null, if (e.subtitles.isNotEmpty()) "Subtítulos" else null).joinToString(" · "),
                                        color = TextDim, fontSize = 12.sp,
                                    )
                                    Text(e.overview, color = Color(0xFFD0D0D0), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(show.key) { runCatching { playFocus.requestFocus() } }
}
