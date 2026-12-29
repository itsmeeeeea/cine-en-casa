package es.paco.cine.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class Tmdb(private val key: String) {
    private val lang = "es-ES"

    val enabled get() = key.isNotBlank()

    private fun get(path: String, params: Map<String, String> = emptyMap(), attempt: Int = 0): JSONObject? {
        if (!enabled) return null
        val all = params.toMutableMap()
        all.putIfAbsent("language", lang)
        val bearer = key.length > 40
        if (!bearer) all["api_key"] = key
        val query = all.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        val conn = URL("https://api.themoviedb.org/3/$path?$query").openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 15_000
        if (bearer) conn.setRequestProperty("Authorization", "Bearer $key")
        conn.setRequestProperty("Accept", "application/json")
        return try {
            if (conn.responseCode == 429 && attempt < 3) {
                Thread.sleep(1500L * (attempt + 1))
                return get(path, params, attempt + 1)
            }
            if (conn.responseCode !in 200..299) return null
            JSONObject(conn.inputStream.bufferedReader().readText())
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    fun checkKey(): Boolean = get("configuration") != null

    data class SearchResult(val id: Int, val title: String, val year: Int?, val poster: String?, val overview: String, val original: String = "", val backdrop: String? = null, val genres: List<String> = emptyList())

    fun searchMovies(query: String, year: Int? = null): List<SearchResult> {
        val params = mutableMapOf("query" to query, "include_adult" to "false")
        if (year != null) params["year"] = year.toString()
        val json = get("search/movie", params) ?: return emptyList()
        return json.optJSONArray("results").objects().map {
            SearchResult(it.getInt("id"), it.optString("title"), it.optString("release_date").take(4).toIntOrNull(), it.optStr("poster_path"), it.optString("overview"), it.optString("original_title"), it.optStr("backdrop_path"),
                it.optJSONArray("genre_ids")?.let { a -> (0 until a.length()).mapNotNull { i -> MOVIE_GENRES[a.optInt(i)] } }.orEmpty())
        }
    }

    fun searchShows(query: String, year: Int? = null): List<SearchResult> {
        val params = mutableMapOf("query" to query)
        if (year != null) params["first_air_date_year"] = year.toString()
        val json = get("search/tv", params) ?: return emptyList()
        return json.optJSONArray("results").objects().map {
            SearchResult(it.getInt("id"), it.optString("name"), it.optString("first_air_date").take(4).toIntOrNull(), it.optStr("poster_path"), it.optString("overview"), it.optString("original_name"), it.optStr("backdrop_path"))
        }
    }

    /** Ficha de una película solo si es claramente la misma: mismo título y año (con uno de margen). */
    fun sameMovie(title: String, year: Int?): SearchResult? {
        val k = TorrentSearch.titleKey(title)
        fun ok(r: SearchResult) = (TorrentSearch.titleKey(r.original) == k || TorrentSearch.titleKey(r.title) == k) &&
            r.year != null && (if (year != null) kotlin.math.abs(r.year - year) <= 1 else r.year < 1978)
        val q = TorrentSearch.cleanTitle(title)
        return searchMovies(q, year).firstOrNull(::ok) ?: searchMovies(q).firstOrNull(::ok)
    }

    /** Hay una película con ese título exacto y todas son de 1978 en adelante: no es cine antiguo. */
    fun onlyRecent(title: String): Boolean {
        val k = TorrentSearch.titleKey(title)
        val same = searchMovies(TorrentSearch.cleanTitle(title)).filter { it.year != null && (TorrentSearch.titleKey(it.original) == k || TorrentSearch.titleKey(it.title) == k) }
        return same.isNotEmpty() && same.all { it.year!! >= 1978 }
    }

    fun findMovie(title: String, year: Int?): Int? {
        if (title.isBlank()) return null
        val r = searchMovies(title, year).ifEmpty { if (year != null) searchMovies(title) else emptyList() }
        return r.firstOrNull()?.id
    }

    fun findShow(title: String, year: Int?): Int? {
        if (title.isBlank()) return null
        val r = searchShows(title, year).ifEmpty { if (year != null) searchShows(title) else emptyList() }
        return r.firstOrNull()?.id
    }

    fun movieDetails(movie: Movie, id: Int): Movie {
        val j = get("movie/$id", mapOf("append_to_response" to "credits")) ?: return movie
        var overview = j.optString("overview")
        if (overview.isBlank()) overview = get("movie/$id", mapOf("language" to "en-US"))?.optString("overview").orEmpty()
        val credits = j.optJSONObject("credits")
        return movie.copy(
            tmdbId = id,
            title = j.optString("title").ifBlank { movie.title },
            year = j.optString("release_date").take(4).toIntOrNull() ?: movie.year,
            overview = overview,
            poster = j.optStr("poster_path"),
            backdrop = j.optStr("backdrop_path"),
            genres = j.optJSONArray("genres").objects().map { it.optString("name") },
            runtime = j.optInt("runtime").takeIf { it > 0 },
            rating = j.optDouble("vote_average").takeIf { !it.isNaN() && it > 0 },
            cast = credits?.optJSONArray("cast").objects().take(8).map { it.optString("name") },
            director = credits?.optJSONArray("crew").objects().firstOrNull { it.optString("job") == "Director" }?.optString("name"),
        )
    }

    fun showDetails(show: Show, id: Int): Show {
        val j = get("tv/$id", mapOf("append_to_response" to "credits")) ?: return show
        val seasonData = mutableMapOf<Int, Map<Int, JSONObject>>()
        // Solo temporadas razonables (un número raro en el nombre no debe lanzar cientos de consultas).
        for (s in show.seasons.filter { it in 0..60 }.take(40)) {
            val sj = get("tv/$id/season/$s") ?: continue
            seasonData[s] = sj.optJSONArray("episodes").objects().associateBy { it.optInt("episode_number") }
        }
        val episodes = show.episodes.map { ep ->
            val e = seasonData[ep.season]?.get(ep.episode) ?: return@map ep
            ep.copy(
                title = e.optString("name"),
                overview = e.optString("overview"),
                still = e.optStr("still_path"),
                runtime = e.optInt("runtime").takeIf { it > 0 },
            )
        }
        return show.copy(
            tmdbId = id,
            title = j.optString("name").ifBlank { show.title },
            year = j.optString("first_air_date").take(4).toIntOrNull() ?: show.year,
            overview = j.optString("overview"),
            poster = j.optStr("poster_path"),
            backdrop = j.optStr("backdrop_path"),
            genres = j.optJSONArray("genres").objects().map { it.optString("name") },
            rating = j.optDouble("vote_average").takeIf { !it.isNaN() && it > 0 },
            cast = j.optJSONObject("credits")?.optJSONArray("cast").objects().take(8).map { it.optString("name") },
            episodes = episodes,
        )
    }
}

/** Géneros de cine de TMDB en español: la búsqueda solo da los números. */
private val MOVIE_GENRES = mapOf(
    28 to "Acción", 12 to "Aventura", 16 to "Animación", 35 to "Comedia", 80 to "Crimen", 99 to "Documental", 18 to "Drama",
    10751 to "Familia", 14 to "Fantasía", 36 to "Historia", 27 to "Terror", 10402 to "Música", 9648 to "Misterio", 10749 to "Romance",
    878 to "Ciencia ficción", 10770 to "Película de TV", 53 to "Suspense", 10752 to "Bélica", 37 to "Western",
)

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

private fun JSONObject.optStr(name: String): String? =
    if (isNull(name)) null else optString(name).takeIf { it.isNotBlank() }
