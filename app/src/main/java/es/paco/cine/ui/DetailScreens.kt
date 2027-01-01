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
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.window.Dialog
import es.paco.cine.data.Drive
import es.paco.cine.data.Episode
import es.paco.cine.data.Show
import es.paco.cine.data.tmdbImage

@Composable
fun MovieDetailScreen(vm: AppViewModel, path: String) {
    val ctx = LocalContext.current
    val lib by vm.library.collectAsState()
    val prog by vm.progress.collectAsState()
    val movie = lib.movies.firstOrNull { it.path == path }
    // Ya no está (se ha borrado): volver.
    if (movie == null) { LaunchedEffect(path) { vm.back() }; return }
    var confirm by remember { mutableStateOf(false) }
    if (confirm) ConfirmDialog(
        "¿Borrar esta película?", "«${movie.title}» se borrará para siempre del disco. No se puede deshacer.\n\nArchivo: ${movie.path.substringAfterLast('/')}", "Borrar",
        { vm.deleteFiles(listOf(movie.path), movie.title) },
    ) { confirm = false }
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
                    // El mismo botón en los dos casos: si fuera otro, al volver de ver la película el foco se perdería.
                    val half = p?.inProgress == true
                    TvButton(if (half) "▶ Reanudar (${formatTime(p!!.positionMs)})" else "▶ Reproducir", { playMovie(ctx, vm, movie, resume = half) }, Modifier.focusRequester(playFocus), primary = true)
                    if (half) TvButton("Desde el principio", { playMovie(ctx, vm, movie, resume = false) })
                    TvButton(if (p?.watched == true) "Marcar no vista" else "Marcar vista", { vm.setWatched(listOf(movie.path), p?.watched != true) })
                    TvButton("Corregir", { vm.navigate(Screen.FixMatch(false, movie.path, movie.fileTitle)) })
                }
                if (!Drive.isDrive(movie.path)) {
                    Gap(12.dp)
                    TvButton("Borrar del disco", { confirm = true })
                }
                Gap(14.dp)
                Text("Archivo: ${movie.path}", color = Color(0xFF777780), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    FocoInicial(playFocus)
}

@Composable
fun ShowDetailScreen(vm: AppViewModel, key: String) {
    val ctx = LocalContext.current
    val lib by vm.library.collectAsState()
    val prog by vm.progress.collectAsState()
    val show = lib.shows.firstOrNull { it.key == key }
    if (show == null) { LaunchedEffect(key) { vm.back() }; return }
    val next = remember(show, prog) { vm.nextEpisode(show) }
    var season by rememberSaveable(key) { mutableIntStateOf(next?.season ?: show.seasons.firstOrNull() ?: 1) }
    val playFocus = remember { FocusRequester() }
    // Al borrar una temporada entera se pasa a otra que quede.
    if (season !in show.seasons) season = show.seasons.first()
    val episodes = show.episodes.filter { it.season == season }
    var deleting by remember { mutableStateOf(false) }
    if (deleting) DeleteShowDialog(vm, show, season) { deleting = false }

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
                if (show.episodes.any { !Drive.isDrive(it.path) }) {
                    Gap(12.dp)
                    TvButton("Borrar…", { deleting = true })
                }
            }
            Gap(28.dp)
            Column(Modifier.fillMaxSize()) {
                // Al subir desde los capítulos se entra por la temporada que se está viendo, no por la que quede más cerca.
                val current = remember { FocusRequester() }
                @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
                Row(
                    Modifier.focusProperties { enter = { current } }.focusGroup().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp, horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    show.seasons.forEach { s ->
                        FocusBox(onClick = { season = s }, onFocused = { season = s }, modifier = if (s == season) Modifier.focusRequester(current) else Modifier, shape = RoundedCornerShape(50), focusedScale = 1.05f) { f ->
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
    FocoInicial(playFocus)
}

/** Qué borrar de una serie: un capítulo, la temporada que se está viendo o todo. Siempre pide confirmación. */
@Composable
private fun DeleteShowDialog(vm: AppViewModel, show: Show, season: Int, onDismiss: () -> Unit) {
    // Lo que viene de Google Drive no se puede borrar desde aquí.
    val all = remember(show) { show.episodes.filter { !Drive.isDrive(it.path) } }
    val inSeason = all.filter { it.season == season }
    var choosing by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<Pair<String, List<Episode>>?>(null) }
    fun name(e: Episode) = "T${e.season} E${e.episode}" + if (e.title.isNotBlank()) " · ${e.title}" else ""
    fun count(l: List<Episode>) = if (l.size == 1) "1 capítulo" else "${l.size} capítulos"

    ask?.let { (what, list) ->
        ConfirmDialog(
            "¿Borrar para siempre?",
            "${show.title}\n$what" + (if (list.size > 1) " (${count(list)})" else "") + "\n\nSe borrará del disco y no se puede deshacer.",
            "Borrar", { vm.deleteFiles(list.map { it.path }, "${show.title}, $what") }, onDismiss = onDismiss,
        )
        return
    }
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = { if (choosing) choosing = false else onDismiss() }) {
        CineTheme {
            Column(
                Modifier.width(560.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF1E1E22)).padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(if (choosing) "¿Qué capítulo?" else "¿Qué quieres borrar?", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                if (choosing) {
                    LazyColumn(Modifier.height(320.dp), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(6.dp)) {
                        items(inSeason, key = { it.path }) { e ->
                            Pill(name(e), onClick = { ask = name(e) to listOf(e) }, focusRequester = if (e == inSeason.first()) first else null)
                        }
                    }
                } else {
                    if (inSeason.isNotEmpty()) {
                        Pill("Un capítulo de la temporada $season", onClick = { choosing = true }, focusRequester = first)
                        if (all.size > inSeason.size) Pill("La temporada $season (${count(inSeason)})", onClick = { ask = "Temporada $season" to inSeason })
                    }
                    Pill("La serie entera (${count(all)})", onClick = { ask = "Serie entera" to all }, focusRequester = if (inSeason.isEmpty()) first else null)
                }
                Pill("Cancelar", onClick = onDismiss)
            }
            LaunchedEffect(choosing) { first.pedir() }
        }
    }
}
