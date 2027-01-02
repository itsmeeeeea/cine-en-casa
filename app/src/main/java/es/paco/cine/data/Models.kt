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
data class Photo(val path: String, val addedAt: Long = 0, val isVideo: Boolean = false)

@Serializable
data class Library(
    val movies: List<Movie> = emptyList(),
    val shows: List<Show> = emptyList(),
    val photos: List<Photo> = emptyList(),
    val scannedAt: Long = 0,
    /** Rutas "gdrive/..." → id del archivo en Google Drive. */
    val driveIds: Map<String, String> = emptyMap(),
)

@Serializable
data class Progress(
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val watched: Boolean = false,
    val updatedAt: Long = 0,
    /** Ya se vio entera alguna vez: volver a ponerla no la saca de «Vistas». */
    val seen: Boolean = false,
) {
    val done: Boolean get() = watched || seen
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
    // Ubicación (para el tiempo, los avisos y el canal autonómico)
    val city: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val regionCode: String = "",
    /** La ciudad la ha escrito el usuario (si no, se usa Manzanares). */
    val cityManual: Boolean = false,
    // Calendario (enlace iCal privado)
    val icalUrl: String = "",
    /** Aviso en pantalla antes de cada evento: "siempre", "sin_video" (no mientras se ve algo) o "campana" (nunca). */
    val calAlert: String = "siempre",
    // Cámaras Tapo ("Cuenta de la cámara")
    val camUser: String = "",
    val camPass: String = "",
    val cameras: List<String> = emptyList(),
    val audioDelayMs: Long = 0,
    val favChannels: List<String> = emptyList(),
    val hiddenChannels: List<String> = emptyList(),
    // Aspecto: skin ("clasico", "cinema"…), fondo y color de acento
    val skin: String = "clasico",
    // Mosca: logo de KITTV sobre el vídeo. "no", "arriba_izq" o "abajo_der"
    val bug: String = "no",
    val background: String = "telon",
    // Skin «Reloj gigante»: de dónde salen las fotos ("album", "drive" o "kittv"), si cambian solas y cada cuánto
    val clockSource: String = "album",
    /** Enlace de la carpeta de Drive con las fotos (compartida con quien tenga el enlace). */
    val clockDrive: String = "",
    val clockFixed: Boolean = false,
    /** La foto fija. */
    val clockPhoto: String = "",
    val clockMinutes: Int = 5,
    /** Meter el reloj detrás del paisaje o de la figura de la foto. */
    val clockCut: Boolean = true,
    val accent: String = "amarillo",
    /** Fotos giradas a mano: origen y foto ("disco:ruta", "drive:id") → grados hacia la derecha. */
    val photoTurn: Map<String, Int> = emptyMap(),
    /** Las que ya están giradas en Drive (con su MD5), y la que se está subiendo ("grados:MD5"). Ver DriveTurn. */
    val photoSaved: Map<String, String> = emptyMap(),
    val photoSaving: Map<String, String> = emptyMap(),
    // Salvapantallas: "fotos", "camaras" o "ambas"; "no" lo desactiva
    val screensaver: String = "fotos",
    val screensaverMin: Int = 5,
    /** De dónde salen sus fotos: "album", "drive" (la carpeta de [clockDrive]) o "kittv". Vacío = Drive si está conectado. */
    val saverPhotos: String = "",
    /** Cada cuánto cambia la foto. */
    val saverSeconds: Int = 30,
    /** Movimiento de las fotos y paso de una a otra (claves de Barrido.movimientos y Barrido.transiciones). */
    val saverMove: String = "barrido",
    val saverFade: String = "fundido",
    /** Lo que dura el paso de una foto a otra. */
    val saverFadeMs: Int = 1500,
    /** Panel del día encima de las fotos, y lo que se ha quitado de él (claves de Panel.parts). */
    val saverPanel: Boolean = false,
    val panelHidden: List<String> = emptyList(),
    // Lo del panel que se escribe o se manda desde el móvil (ver data/Panel.kt)
    val panelBuy: List<String> = emptyList(),
    val panelDates: List<String> = emptyList(),
    val panelGoals: List<String> = emptyList(),
    val panelTargets: Map<String, Int> = emptyMap(),
    val panelFit: Map<String, Int> = emptyMap(),
    /** Día de [panelFit] (AAAA-MM-DD): al día siguiente ya no cuenta. */
    val panelFitDay: String = "",
    // Visualizador de ondas de la Radio
    val vizWaves: Int = 5,
    /** Paleta de colores: "arcoiris", "frios", "calidos", "kittv"… o "propia". */
    val vizPalette: String = "arcoiris",
    /** Color de cada onda (de graves a agudos) cuando la paleta es "propia". */
    val vizColors: List<Int> = emptyList(),
    /** Respuesta al sonido: "suave", "normal", "viva". */
    val vizMotion: String = "normal",
    /** Desenfoque: "poco", "medio", "mucho". */
    val vizSoft: String = "medio",
    // OpenSubtitles
    val osUser: String = "",
    val osPass: String = "",
    val subLangs: List<String> = listOf("es", "en", "de", "fr"),
    // Google Drive: clave JSON de la cuenta de servicio y enlaces de carpetas extra
    val driveSaJson: String = "",
    val driveFolders: List<String> = emptyList(),
    /** Enlace de la carpeta de Drive de la que se recogen torrents (compartida con quien tenga el enlace). */
    val driveBox: String = "",
    // Carpetas de cada sección en el disco ("Family/Películas"). Vacío = buscarlas solas.
    val movieDirs: List<String> = emptyList(),
    val seriesDirs: List<String> = emptyList(),
    val albumDirs: List<String> = emptyList(),
    val torrentDirs: List<String> = emptyList(),
    /** Al terminar de descargar un torrent, copiarlo al disco (Películas o Series). */
    val torrentSave: Boolean = true,
    /** Escribirlo en el disco según llega, sin que tenga que caber en el Fire Stick. */
    val torrentDirect: Boolean = true,
    /** Fuentes del buscador de torrents: las del usuario y las de serie que ha apagado. */
    val torrentSources: List<TorrentSource> = emptyList(),
    val torrentOff: List<String> = emptyList(),
    /** Código de esta tele para la extensión de Chrome. */
    val inboxCode: String = "",
) {
    /** El origen de las fotos del salvapantallas que vale ahora mismo. */
    val saverSource: String get() = saverPhotos.ifEmpty { if (clockDrive.isBlank()) "album" else "drive" }
}

/** Something that can be played: a movie or an episode. */
@Serializable
data class Playable(
    val path: String,
    val title: String,
    val subtitle: String,
    val subtitles: List<String>,
    /** Direct URL for live streams (TV, cameras). When set, path is only an id. */
    val url: String? = null,
    val referer: String? = null,
    // Para buscar subtítulos
    val tmdbId: Int? = null,
    val parentTmdbId: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val year: Int? = null,
    /** Vídeo casero del Álbum (móvil): puede venir girado. */
    val homeVideo: Boolean = false,
    /** Logo de la emisora (radio). */
    val logo: String? = null,
)

fun tmdbImage(path: String?, size: String): String? =
    path?.let { "https://image.tmdb.org/t/p/$size$it" }

/** Shares to read by default: only "Family" when the disk has it (LaCie CloudBox). */
fun defaultShares(all: List<String>): List<String> =
    all.filter { it.contains("family", ignoreCase = true) }.ifEmpty { all }
