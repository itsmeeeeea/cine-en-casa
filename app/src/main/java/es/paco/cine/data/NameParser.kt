package es.paco.cine.data

import java.text.Normalizer

object NameParser {
    val VIDEO_EXT = setOf(
        "mkv", "mp4", "m4v", "avi", "mov", "wmv", "mpg", "mpeg", "ts", "m2ts", "mts",
        "webm", "flv", "vob", "iso", "divx", "ogm", "3gp",
    )
    val SUB_EXT = setOf("srt", "ass", "ssa", "sub", "vtt", "smi")
    val IMG_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
    private val albumFolder = Regex("""(?i)^(album|álbum|albumes|álbumes|fotos|photos|imagenes|imágenes|fotografias|fotografías)""")

    private val episodeRegexes = listOf(
        Regex("""(?i)\bS(\d{1,2})[ ._-]*E(\d{1,3})"""),
        Regex("""(?i)\b(\d{1,2})x(\d{1,3})\b"""),
        Regex("""(?i)\bCap(?:itulo|ítulo)?[ ._-]*(\d)(\d{2})\b"""),
    )
    private val seasonFolder = Regex("""(?i)^(temporada|season|temp|t|s)[ ._-]*(\d{1,2})$""")
    private val yearRegex = Regex("""(?<![0-9])(19[2-9]\d|20[0-4]\d)(?![0-9])""")
    private val junk = Regex(
        """(?i)\b(2160p|1080p|720p|480p|4k|uhd|hdr10?|dv|bluray|blu-ray|bdrip|brrip|bdremux|remux|web-?dl|webrip|hdtv|dvdrip|dvd|x264|x265|h\.?264|h\.?265|hevc|avc|aac|ac3|dts|dd5|5\.1|7\.1|atmos|truehd|castellano|español|espanol|spanish|latino|vose|dual|multi|subs?|proper|repack|extended|microhd|hdrip|xvid|10bit)\b.*$"""
    )

    fun ext(name: String) = name.substringAfterLast('.', "").lowercase()
    fun baseName(name: String) = name.substringBeforeLast('.')
    fun isVideo(name: String) = ext(name) in VIDEO_EXT && !name.startsWith(".")
    fun isSub(name: String) = ext(name) in SUB_EXT
    fun isImage(name: String) = ext(name) in IMG_EXT && !name.startsWith(".")
    /** Fotos del Álbum: imágenes dentro de una carpeta llamada Álbum, Fotos… (no las carátulas de las películas). */
    fun isAlbumPhoto(path: String) = isImage(path) && path.split('/').dropLast(1).any { albumFolder.containsMatchIn(it.trim()) }
    fun is4k(path: String) = Regex("""(?i)(2160p|\b4k\b|\buhd\b)""").containsMatchIn(path)

    data class EpisodeInfo(val show: String, val season: Int, val episode: Int)
    data class MovieInfo(val title: String, val year: Int?)

    /** segments: path segments relative to the share, last one is the file name. */
    fun parseEpisode(segments: List<String>): EpisodeInfo? {
        val file = baseName(segments.last())
        for (r in episodeRegexes) {
            val m = r.find(file) ?: continue
            val season = m.groupValues[1].toInt()
            val episode = m.groupValues[2].toInt()
            var show = clean(file.substring(0, m.range.first))
            if (show.isBlank()) show = showFromFolders(segments)
            if (show.isBlank()) continue
            return EpisodeInfo(show, season, episode)
        }
        // Inside a "Series" folder with "Temporada N" folder and numeric file name.
        val seriesIdx = segments.indexOfFirst { it.equals("series", true) || it.equals("series tv", true) }
        if (seriesIdx >= 0 && segments.size >= seriesIdx + 3) {
            val seasonSeg = segments.dropLast(1).lastOrNull { seasonFolder.matches(it.trim()) }
            val num = Regex("""(\d{1,3})""").find(file)?.groupValues?.get(1)?.toInt()
            if (seasonSeg != null && num != null) {
                val season = seasonFolder.find(seasonSeg.trim())!!.groupValues[2].toInt()
                return EpisodeInfo(clean(segments[seriesIdx + 1]), season, num)
            }
        }
        return null
    }

    private fun showFromFolders(segments: List<String>): String {
        val folders = segments.dropLast(1).reversed()
        for (f in folders) {
            if (seasonFolder.matches(f.trim())) continue
            val c = clean(f)
            if (c.isNotBlank()) return c
        }
        return ""
    }

    fun isInSeriesFolder(segments: List<String>) =
        segments.dropLast(1).any { it.equals("series", true) || it.equals("series tv", true) }

    fun parseMovie(segments: List<String>): MovieInfo {
        val file = baseName(segments.last())
        val parent = segments.dropLast(1).lastOrNull()
        val fromFile = parseTitleYear(file)
        if (parent != null && !isGenericFolder(parent)) {
            val fromParent = parseTitleYear(parent)
            if (fromParent.year != null && fromFile.year == null) return fromParent
            if (fromParent.year != null && fromParent.year == fromFile.year) return fromParent
        }
        return fromFile
    }

    private fun isGenericFolder(name: String) = name.lowercase() in setOf(
        "peliculas", "películas", "movies", "pelis", "cine", "videos", "vídeos", "descargas", "downloads",
    )

    fun parseTitleYear(raw: String): MovieInfo {
        var s = raw.replace(Regex("""\[[^\]]*]"""), " ")
            .replace('.', ' ').replace('_', ' ')
        val yearMatch = yearRegex.findAll(s).lastOrNull { it.range.first > 0 } ?: yearRegex.find(s)
        val year = yearMatch?.value?.toInt()
        if (yearMatch != null && yearMatch.range.first > 0) s = s.substring(0, yearMatch.range.first)
        return MovieInfo(clean(s), year)
    }

    fun clean(raw: String): String {
        var s = raw.replace(Regex("""\[[^\]]*]"""), " ")
            .replace('.', ' ').replace('_', ' ')
        s = junk.replace(s, "")
        s = s.replace(Regex("""\(\s*\)"""), " ").replace(Regex("""[(\[{]\s*$"""), "")
        s = s.replace(Regex("""\s+-\s*$"""), "").replace(Regex("""\s+"""), " ").trim().trim('-', ' ')
        return s
    }

    fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("""\p{Mn}+"""), "")
            .replace(Regex("""[^a-z0-9 ]"""), " ")
            .replace(Regex("""\s+"""), " ").trim()
}
