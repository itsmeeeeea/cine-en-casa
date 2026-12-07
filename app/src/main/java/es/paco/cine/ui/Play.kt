package es.paco.cine.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import es.paco.cine.data.Episode
import es.paco.cine.data.Movie
import es.paco.cine.data.NameParser
import es.paco.cine.data.Photo
import es.paco.cine.data.Playable
import es.paco.cine.data.Show
import es.paco.cine.data.SmbImage
import es.paco.cine.player.PlayerActivity

fun episodeLabel(e: Episode): String =
    "T${e.season} · E${e.episode}" + if (e.title.isNotBlank()) " · ${e.title}" else ""

fun playMovie(ctx: Context, vm: AppViewModel, m: Movie, resume: Boolean) {
    val start = if (resume) vm.progress.value[m.path]?.takeIf { it.inProgress }?.positionMs ?: 0 else 0
    val item = Playable(
        m.path, m.title, listOfNotNull(m.year?.toString(), formatRuntime(m.runtime).ifBlank { null }).joinToString(" · "), m.subtitles,
        tmdbId = m.tmdbId, year = m.year,
    )
    PlayerActivity.start(ctx, listOf(item), start)
}

fun playEpisode(ctx: Context, vm: AppViewModel, s: Show, e: Episode, resume: Boolean) {
    val idx = s.episodes.indexOfFirst { it.path == e.path }.coerceAtLeast(0)
    val start = if (resume) vm.progress.value[e.path]?.takeIf { it.inProgress }?.positionMs ?: 0 else 0
    val list = s.episodes.drop(idx).map {
        Playable(it.path, s.title, episodeLabel(it), it.subtitles, parentTmdbId = s.tmdbId, season = it.season, episode = it.episode, year = s.year)
    }
    PlayerActivity.start(ctx, list, start)
}

/** Vídeo del Álbum (Recovery): se reproduce con el reproductor normal. */
fun playAlbumVideo(ctx: Context, p: Photo) {
    val name = NameParser.printable(p.path.substringAfterLast('/').substringBeforeLast('.')).ifBlank { "Vídeo" }
    PlayerActivity.start(ctx, listOf(Playable(p.path, name, "Álbum", emptyList(), homeVideo = true)), 0)
}

/** Miniatura de un elemento del Álbum: la foto, o un recuadro con ▶ si es un vídeo. */
@Composable
fun AlbumThumb(p: Photo) {
    Box(Modifier.fillMaxSize().background(Surface1), contentAlignment = Alignment.Center) {
        if (p.isVideo) {
            AsyncImage(es.paco.cine.data.SmbVideoThumb(p.path), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.background(Color(0x99000000), androidx.compose.foundation.shape.CircleShape).padding(horizontal = 14.dp, vertical = 8.dp)) {
                Text("▶", color = Color.White, fontSize = 26.sp)
            }
        } else AsyncImage(SmbImage(p.path), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}
