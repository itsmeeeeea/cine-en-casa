package es.paco.cine.ui

import android.content.Context
import es.paco.cine.data.Episode
import es.paco.cine.data.Movie
import es.paco.cine.data.Playable
import es.paco.cine.data.Show
import es.paco.cine.player.PlayerActivity

fun episodeLabel(e: Episode): String =
    "T${e.season} · E${e.episode}" + if (e.title.isNotBlank()) " · ${e.title}" else ""

fun playMovie(ctx: Context, vm: AppViewModel, m: Movie, resume: Boolean) {
    val start = if (resume) vm.progress.value[m.path]?.takeIf { it.inProgress }?.positionMs ?: 0 else 0
    val item = Playable(m.path, m.title, listOfNotNull(m.year?.toString(), formatRuntime(m.runtime).ifBlank { null }).joinToString(" · "), m.subtitles)
    PlayerActivity.start(ctx, listOf(item), start)
}

fun playEpisode(ctx: Context, vm: AppViewModel, s: Show, e: Episode, resume: Boolean) {
    val idx = s.episodes.indexOfFirst { it.path == e.path }.coerceAtLeast(0)
    val start = if (resume) vm.progress.value[e.path]?.takeIf { it.inProgress }?.positionMs ?: 0 else 0
    val list = s.episodes.drop(idx).map { Playable(it.path, s.title, episodeLabel(it), it.subtitles) }
    PlayerActivity.start(ctx, list, start)
}
