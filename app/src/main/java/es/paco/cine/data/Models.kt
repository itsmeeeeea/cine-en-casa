package es.paco.cine.data

import kotlinx.serialization.Serializable

@Serializable
data class Movie(
    val path: String,
    val fileTitle: String,
    val title: String,
    val year: Int? = null,
    val tmdbId: Int? = null,
    val overview: String = "",
    val poster: String? = null,
    val backdrop: String? = null,
    val genres: List<String> = emptyList(),
    val runtime: Int? = null,
    val rating: Double? = null,
    val cast: List<String> = emptyList(),
    val director: String? = null,
    val addedAt: Long = 0,
    val subtitles: List<String> = emptyList(),
    val is4k: Boolean = false,
    val manualMatch: Boolean = false,
)

@Serializable
data class Episode(
    val path: String,
    val season: Int,
    val episode: Int,
    val title: String = "",
    val overview: String = "",
    val still: String? = null,
    val runtime: Int? = null,
    val addedAt: Long = 0,
    val subtitles: List<String> = emptyList(),
    val is4k: Boolean = false,
)

@Serializable
data class Show(
    val key: String,
    val title: String,
    val year: Int? = null,
    val tmdbId: Int? = null,
    val overview: String = "",
    val poster: String? = null,
    val backdrop: String? = null,
    val genres: List<String> = emptyList(),
    val rating: Double? = null,
    val cast: List<String> = emptyList(),
    val episodes: List<Episode> = emptyList(),
    val manualMatch: Boolean = false,
) {
    val seasons: List<Int> get() = episodes.map { it.season }.distinct().sorted()
    val addedAt: Long get() = episodes.maxOfOrNull { it.addedAt } ?: 0
}

@Serializable
data class Library(
    val movies: List<Movie> = emptyList(),
    val shows: List<Show> = emptyList(),
    val scannedAt: Long = 0,
)

@Serializable
data class Progress(
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val watched: Boolean = false,
    val updatedAt: Long = 0,
) {
    val fraction: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val inProgress: Boolean get() = !watched && positionMs > 60_000
}

@Serializable
data class ServerConfig(
    val host: String = "",
    val shares: List<String> = emptyList(),
    val availableShares: List<String> = emptyList(),
    val user: String = "",
    val password: String = "",
    val tmdbKey: String = "",
)

/** Something that can be played: a movie or an episode. */
@Serializable
data class Playable(
    val path: String,
    val title: String,
    val subtitle: String,
    val subtitles: List<String>,
)

fun tmdbImage(path: String?, size: String): String? =
    path?.let { "https://image.tmdb.org/t/p/$size$it" }

/** Shares to read by default: only "Family" when the disk has it (LaCie CloudBox). */
fun defaultShares(all: List<String>): List<String> =
    all.filter { it.contains("family", ignoreCase = true) }.ifEmpty { all }
