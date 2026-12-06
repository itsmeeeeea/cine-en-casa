package es.paco.cine.data

import es.paco.cine.BuildConfig
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Subtítulos de OpenSubtitles.com. Busca por la ficha de TMDB (película, o serie +
 * temporada + episodio) y, si no hay, por título. Español = España ("es"), nunca el latino.
 */
class Subtitles(private val cacheDir: File, private val user: String, private val pass: String) {
    private val base = "https://api.opensubtitles.com/api/v1"
    private val key = BuildConfig.OPENSUBTITLES_KEY

    val enabled get() = key.isNotBlank()

    private fun conn(url: String, method: String = "GET", token: String? = null): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        c.setRequestProperty("Api-Key", key)
        c.setRequestProperty("User-Agent", "CineEnCasa v1")
        c.setRequestProperty("Accept", "application/json")
        if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
        return c
    }

    private fun post(url: String, body: JSONObject, token: String? = null): JSONObject? {
        val c = conn(url, "POST", token)
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        return try {
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (c.responseCode !in 200..299) null else JSONObject(c.inputStream.bufferedReader().readText())
        } catch (e: Exception) { null } finally { c.disconnect() }
    }

    private fun login(): String? {
        if (user.isBlank() || pass.isBlank()) return null
        return post("$base/login", JSONObject().put("username", user).put("password", pass))?.optString("token")?.ifBlank { null }
    }

    /** Descarga el mejor subtítulo en ese idioma y devuelve el archivo local, o null. */
    fun fetch(item: Playable, lang: String): File? {
        if (!enabled) return null
        val out = File(cacheDir, "subs/${item.path.hashCode().toUInt()}.$lang.srt")
        if (out.exists() && out.length() > 0) return out
        val params = linkedMapOf("languages" to lang, "order_by" to "download_count")
        when {
            item.parentTmdbId != null && item.season != null && item.episode != null -> {
                params["parent_tmdb_id"] = item.parentTmdbId.toString()
                params["season_number"] = item.season.toString()
                params["episode_number"] = item.episode.toString()
            }
            item.tmdbId != null -> params["tmdb_id"] = item.tmdbId.toString()
            else -> {
                params["query"] = item.title
                item.year?.let { params["year"] = it.toString() }
            }
        }
        val q = params.entries.sortedBy { it.key }.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        val c = conn("$base/subtitles?$q")
        val res = try {
            if (c.responseCode !in 200..299) return null
            JSONObject(c.inputStream.bufferedReader().readText())
        } catch (e: Exception) { return null } finally { c.disconnect() }
        val data = res.optJSONArray("data") ?: return null
        var fileId: Int? = null
        for (i in 0 until data.length()) {
            val attr = data.getJSONObject(i).optJSONObject("attributes") ?: continue
            if (attr.optString("language") != lang) continue // "es" = España; el latino es otro código
            val files = attr.optJSONArray("files") ?: continue
            if (files.length() > 0) { fileId = files.getJSONObject(0).optInt("file_id"); break }
        }
        val id = fileId ?: return null
        val token = runCatching { login() }.getOrNull()
        val link = post("$base/download", JSONObject().put("file_id", id).put("sub_format", "srt"), token)?.optString("link")?.ifBlank { null } ?: return null
        val dl = URL(link).openConnection() as HttpURLConnection
        return try {
            dl.connectTimeout = 10_000
            dl.readTimeout = 20_000
            if (dl.responseCode !in 200..299) return null
            out.parentFile?.mkdirs()
            dl.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
            out
        } catch (e: Exception) { null } finally { dl.disconnect() }
    }

    companion object {
        val names = mapOf("es" to "Español", "en" to "Inglés", "de" to "Alemán", "fr" to "Francés")
    }
}
