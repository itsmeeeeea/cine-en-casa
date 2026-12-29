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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import es.paco.cine.data.TorrentSearch
import es.paco.cine.data.tmdbImage

/** Torrents → Catálogo: cine y series de dominio público con carátula, por géneros. */
@Composable
fun CatalogScreen(vm: AppViewModel) {
    val s by vm.catalog.collectAsState()
    val films by vm.films.collectAsState()
    val pills = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (s.items.isEmpty() && !s.loading) vm.openGenre(s.genre)
        // Al volver de una ficha, a la misma carátula.
        val there = vm.catalogFocus != null && runCatching { back.requestFocus() }.isSuccess
        if (!there) runCatching { pills.requestFocus() }
    }
    Column(Modifier.fillMaxSize().padding(top = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.padding(start = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Catálogo", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text("Cine y series de dominio público · Internet Archive", color = TextDim, fontSize = 14.sp)
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 64.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(TorrentSearch.genres, key = { it.key }) { g ->
                Pill(g.label, selected = s.genre == g.key, onClick = { vm.openGenre(g.key) }, focusRequester = if (s.genre == g.key) pills else null)
            }
        }
        val line = when {
            s.error != null -> "Internet Archive: ${s.error}"
            s.items.isEmpty() && s.loading -> "Cargando…"
            s.items.isEmpty() -> "No hay nada en este género."
            else -> null
        }
        if (line != null) Row(Modifier.padding(start = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(line, color = TextDim, fontSize = 15.sp)
            if (s.error != null) Pill("Reintentar", onClick = { vm.moreCatalog() })
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(130.dp), state = vm.catalogGrid, modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 64.dp, end = 64.dp, top = 10.dp, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            itemsIndexed(s.items, key = { _, f -> f.id }) { i, f ->
                LaunchedEffect(f.id) { vm.loadFilm(f) }
                if (i >= s.items.size - 14) LaunchedEffect(s.page) { if (s.error == null) vm.moreCatalog() }
                val film = films[f.id]
                Column(Modifier.width(130.dp)) {
                    PosterCard(
                        film?.title ?: f.title, tmdbImage(film?.poster, "w342"),
                        onClick = { vm.navigate(Screen.CatalogDetail(f)) }, onFocused = { vm.catalogFocus = f.id },
                        modifier = if (f.id == vm.catalogFocus) Modifier.focusRequester(back) else Modifier,
                    )
                    Text(film?.title ?: f.title, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    val genres = film?.genres?.ifEmpty { null } ?: f.genres
                    Text((listOfNotNull((film?.year ?: f.year)?.toString()) + genres.take(2)).joinToString(" · "), color = TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Ficha de una película del catálogo: verla mientras se descarga o solo descargarla. */
@Composable
fun CatalogDetailScreen(vm: AppViewModel, f: es.paco.cine.data.FoundTorrent) {
    val ctx = LocalContext.current
    val films by vm.films.collectAsState()
    val texts by vm.filmTexts.collectAsState()
    val s by vm.catalog.collectAsState()
    val film = films[f.id]
    val state = s.added[f.id]
    val play = remember { FocusRequester() }
    LaunchedEffect(f.id) {
        vm.loadFilm(f)
        runCatching { play.requestFocus() }
    }
    // Sin sinopsis en español, la que da Internet Archive.
    LaunchedEffect(f.id, film) { if (f.id in films && film?.overview.isNullOrBlank()) vm.loadArchiveText(f) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Backdrop(tmdbImage(film?.backdrop, "w1280"), Modifier.fillMaxSize())
        Row(Modifier.fillMaxSize().padding(start = 56.dp, top = 48.dp, end = 56.dp)) {
            AsyncImage(
                model = tmdbImage(film?.poster, "w500") ?: "https://archive.org/services/img/${f.id}", contentDescription = f.title, contentScale = ContentScale.Crop,
                modifier = Modifier.width(220.dp).height(330.dp).background(Surface1, RoundedCornerShape(8.dp)),
            )
            Gap(36.dp)
            Column(Modifier.fillMaxWidth(0.8f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(film?.title ?: f.title, color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val original = film?.original?.takeIf { it.isNotBlank() && it != film.title }
                Text(listOfNotNull((film?.year ?: f.year)?.toString(), (film?.genres?.ifEmpty { null } ?: f.genres).take(3).joinToString(", ").ifBlank { null }, original, "Internet Archive").joinToString(" · "), color = TextDim, fontSize = 15.sp)
                Text(
                    film?.overview?.takeIf { it.isNotBlank() } ?: texts[f.id]?.ifBlank { "Sin sinopsis." } ?: "Buscando la sinopsis…",
                    color = Color(0xFFE6E6E6), fontSize = 16.sp, lineHeight = 22.sp, maxLines = 7, overflow = TextOverflow.Ellipsis,
                )
                Text("Suele estar en versión original, sin doblar.", color = TextDim, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton("▶ Ver", { vm.openCatalogItem(ctx, f, watch = true) }, Modifier.focusRequester(play), primary = true)
                    TvButton("Descargar", { vm.openCatalogItem(ctx, f, watch = false) })
                }
                if (state != null) Text(state, color = Color.White, fontSize = 15.sp)
            }
        }
    }
}
