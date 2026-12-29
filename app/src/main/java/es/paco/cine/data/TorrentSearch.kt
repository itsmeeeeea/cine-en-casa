package es.paco.cine.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import javax.xml.parsers.DocumentBuilderFactory

/** Fuente añadida por el usuario: un canal RSS, un servicio Torznab o una dirección con {buscar}. */
@Serializable
data class TorrentSource(val name: String, val url: String)

/** Un resultado. [link] es un magnet, un .torrent o (Public Domain Torrents) la ficha de la película. */
data class FoundTorrent(val title: String, val detail: String, val source: String, val link: String, val seeds: Int? = null, val id: String = "", val year: Int? = null, val genres: List<String> = emptyList())

/** Buscador de torrents: dos fuentes de cine libre de serie y las que añada el usuario. */
object TorrentSearch {
    const val ARCHIVE = "archive"
    const val PDT = "pdt"
    val builtIn = listOf(ARCHIVE to "Internet Archive", PDT to "Public Domain Torrents")

    private const val PDT_LIST = "https://www.publicdomaintorrents.info/nshowcat.html?category=ALL"
    private const val MAX = 12 * 1024 * 1024

    class Source(val name: String, val find: (String) -> List<FoundTorrent>)

    fun sources(cfg: ServerConfig): List<Source> = buildList {
        if (ARCHIVE !in cfg.torrentOff) add(Source("Internet Archive", ::archive))
        if (PDT !in cfg.torrentOff) add(Source("Public Domain Torrents", ::pdt))
        cfg.torrentSources.forEach { s -> add(Source(s.name) { q -> own(s, q) }) }
    }

    private fun words(q: String) = NameParser.normalize(q).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }
    private fun matches(title: String, words: List<String>): Boolean {
        val t = NameParser.normalize(title)
        return words.all { it in t }
    }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // ---------- Internet Archive ----------

    /** Géneros del catálogo: nombre y qué se pide a Internet Archive. */
    class Genre(val key: String, val label: String, val query: String)
    private const val FILMS = "collection:(feature_films OR silent_films)"
    /** Géneros en español a partir de los temas que pone Internet Archive (en inglés y a mano). */
    fun genresOf(subjects: List<String>): List<String> {
        val t = subjects.joinToString(" ; ").lowercase()
        return listOf(
            "comed" to "Comedia", "horror" to "Terror", "sci-?fi|science fiction" to "Ciencia ficción", "western" to "Western", "romance|romantic|love story" to "Romance",
            "film.?noir" to "Cine negro", "crime|gangster" to "Crimen", "myster" to "Misterio", "thriller|suspense" to "Suspense", "\\baction\\b" to "Acción", "adventure" to "Aventura",
            "\\bwar\\b" to "Bélica", "musical" to "Música", "drama" to "Drama", "cartoon|animat" to "Animación", "documentar" to "Documental",
        ).filter { Regex(it.first).containsMatchIn(t) }.map { it.second }
    }

    val genres = listOf(
        Genre("todo", "Todo", FILMS),
        Genre("terror", "Terror y ciencia ficción", "(collection:SciFi_Horror OR ($FILMS AND subject:(horror OR \"sci-fi\" OR \"science fiction\")))"),
        Genre("comedia", "Comedia", "(collection:Comedy_Films OR ($FILMS AND subject:comedy))"),
        Genre("negro", "Cine negro", "(collection:Film_Noir OR ($FILMS AND subject:(noir OR crime OR mystery)))"),
        Genre("oeste", "Oeste", "$FILMS AND subject:(western OR westerns)"),
        Genre("drama", "Drama", "$FILMS AND subject:drama"),
        Genre("accion", "Acción y aventuras", "$FILMS AND subject:(action OR adventure)"),
        Genre("romance", "Romance", "$FILMS AND subject:(romance OR romantic)"),
        Genre("belico", "Bélico", "$FILMS AND subject:war"),
        Genre("musical", "Musical", "$FILMS AND subject:musical"),
        Genre("mudo", "Cine mudo", "(collection:silent_films OR ($FILMS AND subject:silent))"),
        Genre("dibujos", "Dibujos", "collection:classic_cartoons"),
        Genre("series", "Series clásicas", "collection:classic_tv"),
        Genre("documental", "Documentales", "collection:prelinger"),
    )
    const val PAGE = 100

    /** Una página del catálogo de un género, de lo más visto a lo menos. El segundo valor: hay más. */
    fun browse(g: Genre, page: Int): Pair<List<FoundTorrent>, Boolean> {
        val license = if (g.key == "documental") "" else " AND licenseurl:*publicdomain*"
        val docs = ask("mediatype:movies AND format:\"Archive BitTorrent\" AND ${g.query}$license", PAGE, page)
        return parseArchive(docs, catalog = true) to (count(docs) == PAGE)
    }

    private fun ask(query: String, rows: Int, page: Int): String {
        val fields = listOf("identifier", "title", "year", "item_size", "licenseurl", "collection", "subject").joinToString("") { "&fl%5B%5D=$it" }
        return String(get("https://archive.org/advancedsearch.php?q=${enc(query)}$fields&sort%5B%5D=${enc("downloads desc")}&rows=$rows&page=$page&output=json").body, Charsets.UTF_8)
    }
    private fun docs(json: String): JsonArray = runCatching { Json.parseToJsonElement(json).jsonObject["response"]!!.jsonObject["docs"]!!.jsonArray }
        .getOrElse { error("Internet Archive no responde bien ahora. Prueba dentro de un rato") }
    private fun count(json: String) = docs(json).size

    /** Título sin adornos, para buscar su ficha y no repetir copias de la misma película. */
    fun cleanTitle(t: String): String = NameParser.parseTitleYear(t.replace(Regex("[\"“”]"), "").substringBefore(" / ")).title
        .replace(Regex("\\([^)]*\\)"), " ").replace(Regex("\\s+"), " ").trim().ifBlank { t }
    fun titleKey(t: String) = NameParser.normalize(cleanTitle(t)).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().removePrefix("the ")

    /** Resumen que da Internet Archive (en inglés), si no hay ficha de TMDB. */
    fun archiveText(id: String): String = runCatching {
        val r = Json.parseToJsonElement(String(get("https://archive.org/metadata/$id/metadata/description").body, Charsets.UTF_8)).jsonObject["result"]
        unescape(r.texts().firstOrNull().orEmpty().replace(Regex("(?s)<[^>]*>"), " ")).replace(Regex("\\s+"), " ").trim()
    }.getOrDefault("")

    /**
     * El vídeo que conviene de un torrent con la misma película en varios formatos, o null si trae
     * vídeos distintos y tiene que elegir la persona.
     */
    fun best(videos: List<TorrentVideo>): TorrentVideo? {
        if (videos.isEmpty()) return null
        fun low(v: TorrentVideo) = Regex("(?i)(_512kb|\\.ia)\\.\\w+$").containsMatchIn(v.path)
        val titles = videos.map { NameParser.normalize(NameParser.baseName(it.path.substringAfterLast('/')).replace(Regex("(?i)(_512kb|\\.ia|_edit)$"), "")) }.distinct()
        if (titles.size > 1) return null
        return videos.filter { it.path.endsWith(".mp4", true) && !low(it) }.maxByOrNull { it.size }
            ?: videos.filter { !low(it) && !it.path.endsWith(".ogv", true) }.maxByOrNull { it.size } ?: videos.maxByOrNull { it.size }
    }

    /**
     * Allí cualquiera sube vídeos y marca la licencia que quiere, así que solo se miran las
     * colecciones de cine clásico y se descarta lo que no parezca de dominio público ([isFree]).
     */
    fun archive(q: String): List<FoundTorrent> {
        val w = words(q).ifEmpty { return emptyList() }.joinToString(" AND ")
        val query = "mediatype:movies AND format:\"Archive BitTorrent\" AND (title:($w) OR subject:($w)) AND " +
            "(collection:prelinger OR (collection:(feature_films OR silent_films OR classic_cartoons) AND licenseurl:*publicdomain*))"
        return parseArchive(ask(query, 150, 1))
    }

    private val adult = Regex("(?i)\\b(sexploitation|nudis[tm]s?|nudie|nudity|erotic[ao]?|softcore|hardcore|porn\\w*|sex|striptease|burlesque)\\b")

    /** [catalog]: sin copias repetidas ni cine para adultos (se ve en la tele de casa). */
    fun parseArchive(json: String, catalog: Boolean = false): List<FoundTorrent> {
        return docs(json).mapNotNull { d ->
            val o = d.jsonObject
            val id = o["identifier"].texts().firstOrNull() ?: return@mapNotNull null
            val title = o["title"].texts().firstOrNull() ?: id
            val year = (o["year"].texts().firstOrNull() ?: Regex("\\b(1[89]\\d\\d|20\\d\\d)\\b").findAll(title).lastOrNull()?.value)?.take(4)?.toIntOrNull()
            val size = o["item_size"].texts().firstOrNull()?.toDoubleOrNull()?.toLong() ?: 0
            // Los elementos retirados se quedan en unos pocos KB.
            if (size in 1 until 3_000_000) return@mapNotNull null
            if (!isFree(year, o["licenseurl"].texts().firstOrNull().orEmpty(), o["collection"].texts())) return@mapNotNull null
            if (catalog && (adult.containsMatchIn(title) || o["subject"].texts().any { adult.containsMatchIn(it) })) return@mapNotNull null
            FoundTorrent(
                NameParser.printable(title),
                listOfNotNull(year?.toString(), if (size > 0) TorrentManager.size(size) + " en total" else null).joinToString(" · "),
                "Internet Archive", "https://archive.org/download/$id/${id}_archive.torrent",
                id = id, year = year, genres = genresOf(o["subject"].texts()),
            )
        }.let { l -> if (catalog) l.distinctBy { titleKey(it.title) + "|" + (it.year ?: "") } else l }
    }

    /**
     * Hasta 1930 el cine es de dominio público en EE. UU. por edad. Después (hasta 1977) solo vale la
     * marca antigua que ponía el propio Archivo; la nueva la pone quien sube el vídeo y no es fiable.
     */
    fun isFree(year: Int?, license: String, collections: List<String>): Boolean = when {
        "prelinger" in collections -> true
        year != null && year <= 1930 -> true
        year != null && year >= 1978 -> false
        else -> "/licenses/publicdomain" in license
    }

    private fun JsonElement?.texts(): List<String> = when (this) {
        is JsonArray -> mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        is JsonPrimitive -> listOfNotNull(contentOrNull)
        else -> emptyList()
    }

    // ---------- Public Domain Torrents ----------

    @Volatile private var pdtCache: Pair<Long, List<FoundTorrent>>? = null

    /** No tiene buscador: se baja su lista completa (una vez al día) y se busca aquí. */
    fun pdt(q: String): List<FoundTorrent> {
        val w = words(q).ifEmpty { return emptyList() }
        val list = pdtCache?.takeIf { System.currentTimeMillis() - it.first < 24 * 3600_000L }?.second
            ?: parsePdt(text(get(PDT_LIST).body)).also {
                if (it.isEmpty()) error("La web ha cambiado y no se puede leer")
                pdtCache = System.currentTimeMillis() to it
            }
        return list.filter { matches(it.title, w) }
    }

    fun parsePdt(html: String): List<FoundTorrent> =
        Regex("(?is)<a\\b[^>]*movieid=(\\d+)[^>]*>(.*?)</a>").findAll(html).mapNotNull { m ->
            val title = unescape(m.groupValues[2].replace(Regex("(?s)<[^>]*>"), " ")).replace(Regex("\\s+"), " ").trim()
            if (title.isBlank()) null
            else FoundTorrent(title, "Cine clásico", "Public Domain Torrents", "https://www.publicdomaintorrents.info/nshowmovie.html?movieid=${m.groupValues[1]}")
        }.distinctBy { it.link }.toList()

    /** La ficha ofrece varias copias; se coge la de más calidad (no las de iPod, PSP o móvil antiguo). */
    fun pdtTorrent(html: String): String? {
        val all = Regex("(?i)href\\s*=\\s*(?:\"([^\"]*btdownload[^\"]*)\"|'([^']*btdownload[^']*)'|([^\\s>]*btdownload[^\\s>]*))").findAll(html)
            .map { m -> unescape(m.groupValues.drop(1).first { it.isNotEmpty() }) }.filter { ".torrent" in it.lowercase() }.toList()
        val small = Regex("(?i)(_psp|_160|_320|_pocketpc|_pda|_ipod)\\.")
        return all.firstOrNull { ".avi" in it.lowercase() && !small.containsMatchIn(it) } ?: all.firstOrNull { !small.containsMatchIn(it) } ?: all.firstOrNull()
    }

    // ---------- Fuentes del usuario ----------

    private fun isTorznab(url: String) = "torznab" in url.lowercase() || URI(url).path.orEmpty().trimEnd('/').endsWith("/api")

    fun own(s: TorrentSource, q: String): List<FoundTorrent> {
        val w = words(q).ifEmpty { return emptyList() }
        // Un canal RSS no sabe buscar: se filtra aquí lo que publica.
        val (url, searches) = when {
            "{buscar}" in s.url -> s.url.replace("{buscar}", enc(q.trim())) to true
            isTorznab(s.url) -> withParams(s.url, "t=search&q=" + enc(q.trim())) to true
            else -> s.url to false
        }
        val r = parseFeed(get(url), s.name)
        return if (searches) r else r.filter { matches(it.title, w) }
    }

    private fun withParams(url: String, extra: String): String {
        val base = url.substringBefore('?')
        val old = url.substringAfter('?', "").split('&').filter { it.isNotBlank() && it.substringBefore('=') !in setOf("t", "q") }
        return base + "?" + (old + extra).joinToString("&")
    }

    /**
     * Fuente a partir de lo que se pegue: un canal, un servicio Torznab o la dirección normal de una web
     * que anuncie su canal o su buscador. Devuelve la fuente y el aviso para el usuario.
     */
    fun discover(input: String): Pair<TorrentSource, String> {
        val s = source("", input)
        if ("{buscar}" in s.url || isTorznab(s.url)) return s to check(s)
        // Una colección de Internet Archive no anuncia su canal, pero lo tiene.
        archiveId(s.url)?.let { id ->
            val f = TorrentSource(s.name, "https://archive.org/services/collection-rss.php?collection=$id")
            if (runCatching { get(f.url).let { isFeed(it) && parseFeed(it, "").isNotEmpty() } }.getOrDefault(false)) return f to "«${s.name}» funciona: KITTV ha encontrado su canal de novedades"
        }
        val p = get(s.url)
        if (isFeed(p)) {
            require(feedOk(p)) { "Ese canal no lleva torrents" }
            return s to check(s)
        }
        for (u in announced(p)) {
            val f = TorrentSource(s.name, u)
            val ok = runCatching { get(if ("{buscar}" in u) u.replace("{buscar}", "a") else u).let { isFeed(it) && feedOk(it) } }.getOrDefault(false)
            if (ok) return f to "«${s.name}» funciona: " + if ("{buscar}" in u) "KITTV usará el buscador de la web" else "KITTV ha encontrado su canal de novedades"
        }
        error("Esa web no ofrece un canal RSS con torrents ni un buscador que KITTV pueda usar. Prueba con la dirección de su RSS, si la tiene")
    }

    /** Identificador de una ficha (o colección) de Internet Archive. */
    private fun archiveId(url: String): String? =
        Regex("(?i)^https?://(?:www\\.)?archive\\.org/details/([\\w.-]+)/?(?:[?#].*)?$").find(url.trim())?.groupValues?.get(1)

    /** Torrent de una ficha de Internet Archive, o null si la dirección no es de ahí. */
    fun archiveTorrent(url: String): String? = archiveId(url)?.let { "https://archive.org/download/$it/${it}_archive.torrent" }

    private fun isFeed(p: Page) =
        Regex("(?i)<(rss|feed|rdf:RDF|error)[\\s>]").containsMatchIn(String(p.body, 0, minOf(p.body.size, 4000), Charsets.ISO_8859_1))

    /** Con torrents, o vacío (puede no tener nada hoy). */
    private fun feedOk(p: Page) = parseFeed(p, "").isNotEmpty() || !Regex("<(item|entry)[\\s>]").containsMatchIn(String(p.body, Charsets.ISO_8859_1))

    /** Buscador y canales que la propia web anuncia en su cabecera, y sus enlaces a RSS. */
    fun announced(p: Page): List<String> {
        val html = text(p.body)
        fun attr(tag: String, name: String) = Regex("(?i)\\b$name\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))").find(tag)?.let { m -> unescape(m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty()) }.orEmpty()
        val links = Regex("(?i)<link\\b[^>]*>").findAll(html).map { it.value }.toList()
        val search = links.filter { "opensearch" in attr(it, "type").lowercase() }.take(2).flatMap { l ->
            runCatching {
                val d = get(resolve(p.url, attr(l, "href")))
                Regex("(?i)<(?:\\w+:)?Url\\b[^>]*>").findAll(text(d.body)).map { it.value }
                    .filter { u -> attr(u, "type").lowercase().let { "rss" in it || "atom" in it } }
                    .map { attr(it, "template") }.filter { "{searchTerms}" in it }
                    .map { t -> resolve(d.url, t.replace("{searchTerms}", "KITTVBUSCAR").replace(Regex("\\{[^}]*\\}"), "")).replace("KITTVBUSCAR", "{buscar}") }.toList()
            }.getOrDefault(emptyList())
        }
        val feeds = links.filter { l -> attr(l, "type").lowercase().let { "rss" in it || "atom" in it } }.map { attr(it, "href") }
        val anchors = Regex("(?i)<a\\b[^>]*>").findAll(html).map { attr(it.value, "href") }
            .filter { Regex("(?i)(rss|feed|atom)").containsMatchIn(it) && !it.startsWith("javascript:", true) }.toList()
        return (search + (feeds + anchors).filter { it.isNotBlank() }.map { resolve(p.url, it) })
            .filter { it.startsWith("http://") || it.startsWith("https://") }.distinct().take(6)
    }

    /** Prueba una fuente nueva. Devuelve el aviso para el usuario; falla si no es un canal válido. */
    fun check(s: TorrentSource): String {
        val url = when {
            "{buscar}" in s.url -> s.url.replace("{buscar}", "a")
            isTorznab(s.url) -> withParams(s.url, "t=search&q=")
            else -> s.url
        }
        val n = parseFeed(get(url), s.name).size
        return "«${s.name}» funciona ($n torrents a la vista)"
    }

    /** Limpia lo escrito: admite «nombre dirección» o solo la dirección. */
    fun source(name: String, url: String): TorrentSource {
        var u = url.trim()
        require(u.isNotEmpty()) { "Falta la dirección" }
        if (!Regex("(?i)^https?://.*").matches(u)) {
            require("://" !in u && !u.startsWith("magnet:", true)) { "La dirección tiene que empezar por http:// o https://" }
            u = "https://$u"
        }
        val host = runCatching { URI(u.replace("{buscar}", "a").replace(" ", "%20")).host }.getOrNull()
        require(!host.isNullOrBlank()) { "Esa dirección no es válida" }
        return TorrentSource(name.trim().ifBlank { host.removePrefix("www.") }, u.replace(" ", "%20"))
    }

    fun parseFeed(p: Page, source: String): List<FoundTorrent> {
        val raw = p.body
        val start = String(raw, 0, minOf(raw.size, 4000), Charsets.ISO_8859_1)
        val wrong = "Esa dirección es una página web, no un canal RSS ni Torznab"
        require(Regex("(?i)<(rss|feed|rdf:RDF|error)[\\s>]").containsMatchIn(start)) { wrong }
        // Sin definiciones propias: un canal normal no las necesita y sirven para abusos.
        require("<!DOCTYPE" !in start && "<!ENTITY" !in start) { "El canal no tiene un formato admitido" }
        val doc = runCatching { DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(raw)) }
            .getOrElse { error("El canal está mal formado") }
        val root = doc.documentElement
        if (root.tagName == "error") error(root.getAttribute("description").ifBlank { "La fuente ha dado un error" })
        val nodes = doc.getElementsByTagName("item").let { if (it.length > 0) it else doc.getElementsByTagName("entry") }
        return (0 until minOf(nodes.length, 500)).mapNotNull { i ->
            val e = nodes.item(i) as Element
            val kids = (0 until e.childNodes.length).mapNotNull { e.childNodes.item(it) as? Element }
            fun kid(tag: String) = kids.firstOrNull { it.tagName.substringAfter(':') == tag }?.textContent?.trim()?.takeIf { it.isNotEmpty() }
            val attr = kids.filter { it.tagName.endsWith(":attr") }.associate { it.getAttribute("name").lowercase() to it.getAttribute("value") }
            val encl = kids.firstOrNull { it.tagName == "enclosure" || (it.tagName == "link" && it.getAttribute("rel") == "enclosure") }
            val enclosure = encl?.let { it.getAttribute("url").ifBlank { it.getAttribute("href") } }?.trim()?.takeIf { it.isNotEmpty() }
            val link = kid("link") ?: kids.firstOrNull { it.tagName == "link" }?.getAttribute("href")?.takeIf { it.isNotBlank() }
            val all = listOfNotNull(attr["magneturl"], kid("magnetURI"), enclosure, link, kid("guid"))
            val hash = (attr["infohash"] ?: kid("infoHash"))?.takeIf { Regex("(?i)[0-9a-f]{40}|[a-z2-7]{32}").matches(it) }
            // Los canales de Internet Archive solo enlazan la ficha; el torrent de cada una está siempre en el mismo sitio.
            val archive = link?.let { archiveTorrent(it) }
            val best = all.firstOrNull { it.startsWith("magnet:", true) }
                ?: all.firstOrNull { ".torrent" in it.lowercase() }
                ?: enclosure?.takeIf { encl!!.getAttribute("type").let { t -> t.isBlank() || "torrent" in t } }
                ?: hash?.let { "magnet:?xt=urn:btih:$it" }
                ?: archive
                ?: return@mapNotNull null
            val title = NameParser.printable(kid("title") ?: return@mapNotNull null)
            val size = (attr["size"] ?: kid("size") ?: kid("contentLength") ?: encl?.getAttribute("length"))?.toLongOrNull()?.takeIf { it > 0 && best != archive }
            val seeds = (attr["seeders"] ?: kid("seeders") ?: kid("seeds"))?.toIntOrNull()
            FoundTorrent(
                title,
                listOfNotNull(size?.let { TorrentManager.size(it) }, seeds?.let { if (it == 1) "lo comparte 1 usuario" else "lo comparten $it usuarios" }).joinToString(" · "),
                source, if (best.startsWith("magnet:", true)) best else resolve(p.url, best), seeds,
            )
        }.sortedByDescending { it.seeds ?: -1 }
    }

    // ---------- Abrir un resultado ----------

    /** Magnet (texto) o contenido del .torrent (bytes) de un resultado. */
    fun open(f: FoundTorrent): Pair<String?, ByteArray?> {
        if (f.link.startsWith("magnet:", true)) return f.link to null
        var url = f.link
        if ("nshowmovie.html" in url) {
            val page = get(url)
            url = resolve(page.url, pdtTorrent(text(page.body)) ?: error("Esa película ya no tiene torrent"))
        }
        val p = get(url)
        if (p.url.startsWith("magnet:", true)) return p.url to null
        if (p.body.firstOrNull() != 'd'.code.toByte()) error("La fuente no ha devuelto un torrent")
        return null to p.body
    }

    // ---------- Red ----------

    class Page(val url: String, val body: ByteArray)

    private fun resolve(base: String, link: String): String {
        val l = link.trim().replace(" ", "%20")
        return runCatching { URI(base.replace(" ", "%20")).resolve(l).toString() }.getOrDefault(l)
    }

    fun get(start: String): Page {
        var url = start
        repeat(6) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 12_000
            c.readTimeout = 25_000
            // A mano: hay que poder pasar de http a https y a un magnet.
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (KITTV)")
            try {
                val code = c.responseCode
                val to = c.getHeaderField("Location")
                if (code in 300..399 && to != null) {
                    if (to.startsWith("magnet:", true)) return Page(to, ByteArray(0))
                    url = resolve(url, to)
                    require(url.startsWith("http://") || url.startsWith("https://")) { "La fuente lleva a una dirección no válida" }
                    return@repeat
                }
                if (code != 200) error(
                    when (code) {
                        401, 403 -> "La fuente no permite el acceso (error $code)"
                        404 -> "Esa dirección no existe (error 404)"
                        else -> "La fuente no responde bien (error $code)"
                    },
                )
                val out = java.io.ByteArrayOutputStream()
                c.inputStream.use { i ->
                    val b = ByteArray(32 * 1024)
                    while (true) {
                        val n = i.read(b)
                        if (n < 0) break
                        out.write(b, 0, n)
                        if (out.size() > MAX) error("La respuesta es demasiado grande")
                    }
                }
                return Page(url, out.toByteArray())
            } finally {
                c.disconnect()
            }
        }
        error("La fuente da demasiadas vueltas")
    }

    /** Mensaje entendible de un fallo. */
    fun why(e: Throwable): String = when (e) {
        is java.net.SocketTimeoutException -> "no contesta"
        is java.io.IOException -> "no se puede conectar"
        is IllegalStateException, is IllegalArgumentException -> e.message?.replaceFirstChar { it.lowercase() } ?: "ha fallado"
        else -> "respuesta que no se entiende"
    }

    private fun text(b: ByteArray): String =
        String(b, Charsets.UTF_8).let { if ('\uFFFD' in it) String(b, charset("windows-1252")) else it }

    private fun unescape(s: String) = s
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&#039;", "'").replace("&apos;", "'")
        .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
}
