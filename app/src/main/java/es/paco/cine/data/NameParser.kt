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
    /**
     * Película o serie a partir de los nombres de un torrent: "movies", "series" o null si hay duda
     * (regla de Paco: decidirlo solo y preguntar solo cuando no esté claro).
     */
    fun guessRole(torrentName: String, videos: List<String>): String? {
        if (videos.isEmpty()) return null
        val season = Regex("""(?i)(?<![\p{L}\p{N}])(temporadas?|seasons?|miniserie|s\d{1,2})(?![\p{L}\p{N}])""")
        val texts = videos + torrentName
        if (videos.any { parseEpisode(it.split('/')) != null } || texts.any { season.containsMatchIn(it) }) return "series"
        // La misma película en varios formatos (Internet Archive) y las muestras cuentan una vez.
        val titles = videos.map { v -> normalize(baseName(v.substringAfterLast('/')).replace(Regex("(?i)(_512kb|\\.ia|_edit|_archive)$"), "")) }
            .filterNot { Regex("""\b(sample|muestra|trailer)\b""").containsMatchIn(it) }.distinct()
        // Pistas de que es un capítulo suelto o numerado, sin decirlo del todo.
        val chapter = Regex("""(?i)(?<![\p{L}])(cap|capitulo|capítulo|episodio|episode|ep|chapter|parte?|e)[ ._-]*\d{1,3}(?![\p{L}\p{N}])""")
        if (titles.size <= 1) return if (videos.any { chapter.containsMatchIn(it.substringAfterLast('/')) }) null else "movies"
        // Varios vídeos: cada uno con su año es un lote de películas; si no, puede ser una serie.
        val years = videos.mapNotNull { parseTitleYear(baseName(it.substringAfterLast('/'))).year }
        return if (years.size == videos.size && years.distinct().size > 1) "movies" else null
    }

    fun baseNameIfVideo(name: String) = if (ext(name) in VIDEO_EXT) baseName(name) else name
    fun isVideo(name: String) = ext(name) in VIDEO_EXT && !name.startsWith(".")
    fun isSub(name: String) = ext(name) in SUB_EXT
    fun isImage(name: String) = ext(name) in IMG_EXT && !name.startsWith(".")
    /** Fotos del Álbum: imágenes dentro de una carpeta llamada Álbum, Fotos… (no las carátulas de las películas). */
    fun isAlbumPhoto(path: String) = isImage(path) && path.split('/').dropLast(1).any { albumFolder.containsMatchIn(it.trim()) }
    private fun top(segments: List<String>) = if (segments.size > 1) normalize(segments.first()) else ""
    /** Carpeta "Películas" (o Peliculas, Pelis, Movies) en la raíz de la carpeta compartida. */
    fun isInMoviesFolder(segments: List<String>) = top(segments) in setOf("peliculas", "pelis", "movies", "cine")
    /** Carpetas Álbum/Fotos: van al Álbum. */
    fun isInAlbumFolder(segments: List<String>) =
        segments.dropLast(1).any { albumFolder.containsMatchIn(it.trim()) }
    /** Quita caracteres que la tele no sabe pintar (salen como cuadraditos). */
    fun printable(s: String): String =
        s.replace(unprintable, " ").replace(spaces, " ").trim()
    private val unprintable = Regex("""[\p{C}\p{Co}\uFFFD\u25A1\u25AF]""")
    private val spaces = Regex("""\s+""")

    /**
     * Nombres escritos con números en vez de letras (R0S3W00D → ROSEWOOD): en palabras que
     * mezclan letras y números, 0→O, 1→I, 3→E, 4→A. No toca números sueltos (años, episodios).
     */
    fun unleet(s: String): String = Regex("""[\p{L}\d]+""").replace(s) { m ->
        val w = m.value
        if (w.any { it.isLetter() } && w.any { it in "0134" } && !Regex("""(?i)^(s\d+e\d+|\d+x\d+|\d+p|x26\d|h26\d|\d+k|\d+(st|nd|rd|th|º|ª))$""").matches(w)) {
            val upper = w.filter { it.isLetter() }.all { it.isUpperCase() }
            w.map { c ->
                when (c) {
                    '0' -> if (upper) 'O' else 'o'
                    '1' -> if (upper) 'I' else 'i'
                    '3' -> if (upper) 'E' else 'e'
                    '4' -> if (upper) 'A' else 'a'
                    else -> c
                }
            }.joinToString("")
        } else w
    }

    fun is4k(path: String) = Regex("""(?i)(2160p|\b4k\b|\buhd\b)""").containsMatchIn(path)

    data class EpisodeInfo(val show: String, val season: Int, val episode: Int)
    data class MovieInfo(val title: String, val year: Int?)

    /** Clave para orden "natural": 2 antes de 10. */
    fun naturalKey(s: String): String =
        Regex("""\d+""").replace(normalize(s)) { it.value.trimStart('0').padStart(6, '0') }

    /**
     * Temporada y episodio a partir del nombre del archivo: S01E01, 1x01, 101 / 0101,
     * "Episodio 3", "Cap 3", o un número suelto. episode = 0 si no hay ningún número.
     */
    fun seasonEpisode(fileName: String, folderSeason: Int?): Pair<Int, Int> {
        val f = fileName.replace(Regex("""(?i)\b(\d{3,4}p|[xh]\.?26[45]|hevc|4k|uhd)\b"""), " ")
        Regex("""(?i)s(\d{1,2})\s*[ex](\d{1,3})""").find(f)?.let { return it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        Regex("""(?i)(?<!\d)(\d{1,2})x(\d{1,3})(?!\d)""").find(f)?.let { return it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        Regex("""(?i)(?:episodio|cap[ií]tulo|cap|ep|e)\s*\.?\s*(\d{1,3})(?!\d)""").find(f)?.let { return (folderSeason ?: 1) to it.groupValues[1].toInt() }
        Regex("""(?<!\d)(\d{3,4})(?!\d)""").findAll(f).map { it.groupValues[1] }
            .firstOrNull { !(it.length == 4 && it.toInt() in 1900..2099) }?.let { n ->
                val v = n.toInt()
                val s = v / 100
                if (folderSeason == null || folderSeason == s) return s to v % 100
            }
        Regex("""(?<!\d)(\d{1,2})(?!\d)""").find(f)?.let { return (folderSeason ?: 1) to it.groupValues[1].toInt() }
        return (folderSeason ?: 1) to 0
    }

    /** segments: path segments relative to the share, last one is the file name. */
    fun parseEpisode(segments: List<String>): EpisodeInfo? {
        val file = baseName(segments.last())
        // Regla de Paco: dentro de Series, todo lo que esté en una carpeta es de esa serie
        // y se llama como la carpeta, aunque los archivos tengan otros nombres.
        val sIdx = segments.indexOfFirst { it.equals("series", true) || it.equals("series tv", true) }
        if (sIdx >= 0 && segments.size >= sIdx + 3) {
            val show = clean(segments[sIdx + 1])
            val folderSeason = segments.subList(sIdx + 2, segments.size - 1)
                .mapNotNull { seasonFolder.find(it.trim())?.groupValues?.get(2)?.toIntOrNull() }.lastOrNull()
            val (season, episode) = seasonEpisode(file, folderSeason)
            if (show.isNotBlank()) return EpisodeInfo(show, season, episode)
        }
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
