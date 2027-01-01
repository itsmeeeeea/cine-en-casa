package es.paco.cine.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import es.paco.cine.BuildConfig
import es.paco.cine.data.Drive
import es.paco.cine.data.DriveTurn
import es.paco.cine.data.Panel
import es.paco.cine.data.ServerConfig
import es.paco.cine.data.TorrentSearch
import es.paco.cine.player.RadioWaves
import es.paco.cine.player.WaveLook
import es.paco.cine.ui.skin.Skins
import es.paco.cine.ui.skin.reloj.FotosPortada

/** Sonido quieto para la muestra de las ondas: todas encendidas, cada una a su altura. */
private val MUESTRA = FloatArray(30) { -69f + 4f * kotlin.math.sin(it * 0.45f) }

@Composable
private fun Punto(c: Color, size: Int = 16) = Box(Modifier.size(size.dp).clip(CircleShape).background(c))

@Composable
private fun Puntos(cols: List<Int>) = Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) { cols.forEach { Punto(Color(it), 11) } }

@Composable
private fun ConQr(url: String?, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
        if (url != null) QrCode(url, 110)
        Text(if (url != null) text else "Conecta el Fire Stick a la wifi para usarlo desde el móvil.", color = TextDim, fontSize = 15.sp, modifier = Modifier.width(370.dp))
    }
}

/**
 * Ajustes. Cada opción es un [Ajuste] dentro de su [Apartado]; cómo se ven y se manejan está en
 * AjustesPanel.kt. Para añadir una opción basta con una fila más aquí.
 */
@Composable
fun SettingsScreen(vm: AppViewModel) {
    val cfg by vm.config.collectAsState()
    val lib by vm.library.collectAsState()
    val busy by vm.busy.collectAsState()
    val tmdbOk by vm.tmdbOk.collectAsState()
    val calendar by vm.calendarState.collectAsState()
    val driveBox by vm.driveBoxState.collectAsState()
    val fotos by FotosPortada.state.collectAsState()
    val giros by DriveTurn.state.collectAsState()
    val phoneUrl = remember { vm.phoneServer.address() }
    var dirs by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    LaunchedEffect(cfg.host, cfg.shares, cfg.movieDirs, cfg.seriesDirs, cfg.albumDirs, cfg.torrentDirs) { dirs = vm.sectionDirs() }
    LaunchedEffect(cfg.driveBox, cfg.driveFolders, cfg.driveSaJson) { vm.checkDriveBox() }
    DisposableEffect(Unit) {
        vm.phoneServer.start()
        vm.checkTmdb()
        vm.onBack = vm.ajustes::atras
        onDispose { vm.onBack = null; vm.phoneServer.stop() }
    }

    fun set(f: (ServerConfig) -> ServerConfig) = vm.update(f)
    fun <T> una(title: String, now: T, options: List<Pair<T, String>>, detail: String = "", save: (ServerConfig, T) -> ServerConfig) =
        elegir(title, options.map { (k, l) -> Opcion(l, k == now) { set { c -> save(c, k) } } }, detail)

    val aspecto = Apartado("aspecto", "Aspecto", buildList {
        if (Skins.selectable.size > 1) add(una("Skin", cfg.skin, Skins.selectable.map { it.key to it.name }) { c, k -> c.copy(skin = k) })
        if (!Skins.isReloj || cfg.clockSource == "kittv") add(elegir("Fondo", Look.backgrounds.map { (k, v) ->
            Opcion(v.first, cfg.background == k, muestra = {
                Image(painterResource(v.second), null, Modifier.width(48.dp).height(27.dp).clip(RoundedCornerShape(4.dp)), contentScale = ContentScale.Crop)
            }) { set { it.copy(background = k) } }
        }))
        add(elegir("Color de acento", Look.accentList.map { (k, name, color) ->
            Opcion(name, cfg.accent == k, muestra = { Punto(color) }) { set { it.copy(accent = k) } }
        }))
        add(una("Logo en el vídeo", cfg.bug, listOf("no" to "No", "arriba_izq" to "Arriba a la izquierda", "abajo_der" to "Abajo a la derecha")) { c, k -> c.copy(bug = k) })
    })

    val portada = Apartado("portada", "Portada", buildList {
        add(una("Fotos", cfg.clockSource, listOf("album" to "Álbum", "drive" to "Google Drive", "kittv" to "Fondos de KITTV"), if (cfg.clockSource != "kittv") fotos else "") { c, k -> c.copy(clockSource = k) })
        // Detrás de las montañas o del personaje de la foto, cuando se distinguen bien.
        add(una("Reloj", cfg.clockCut, listOf(true to "Detrás de la figura", false to "Siempre delante")) { c, k -> c.copy(clockCut = k) })
        if (cfg.clockSource != "kittv") {
            add(elegir("Cambio de foto", listOf(
                Opcion("Aleatorio", !cfg.clockFixed) { set { it.copy(clockFixed = false) } },
                // Se queda la que se está viendo.
                Opcion("Fija", cfg.clockFixed) { set { it.copy(clockFixed = true, clockPhoto = FotosPortada.current) } },
            )))
            if (!cfg.clockFixed) add(una("Cambia cada", cfg.clockMinutes, listOf(1, 5, 15, 60).map { it to if (it == 60) "1 hora" else "$it min" }) { c, m -> c.copy(clockMinutes = m) })
            add(Ajuste("Pasar a otra foto", onClick = { FotosPortada.next() }))
            add(Ajuste("Girar la foto", detail = "Un cuarto de vuelta. Se recuerda", onClick = { FotosPortada.turn(vm) }))
        }
    }, bottom = if (cfg.clockSource != "drive") null else ({
        ConQr(phoneUrl?.let { "$it/fotos" }, if (cfg.clockDrive.isBlank()) "Escanéalo con el móvil (misma wifi) y pega el enlace de la carpeta de Drive con tus fotos." else "Carpeta conectada. Para cambiarla, escanéalo con el móvil (misma wifi).")
    }))

    val salva = Apartado("salva", "Salvapantallas", buildList {
        add(una("Mostrar", cfg.screensaver, listOf("fotos" to "Fotos", "camaras" to "Cámaras", "ambas" to "Fotos y cámaras", "no" to "Desactivado")) { c, k -> c.copy(screensaver = k) })
        if (cfg.screensaver != "no") add(una("Se activa a los", cfg.screensaverMin, listOf(2, 5, 10, 15, 30).map { it to "$it min" }) { c, m -> c.copy(screensaverMin = m) })
        val conFotos = cfg.screensaver == "fotos" || cfg.screensaver == "ambas"
        if (conFotos) {
            add(una("Fotos de", cfg.saverSource, listOf("drive" to "Google Drive", "album" to "Álbum", "kittv" to "Fondos de KITTV"), if (cfg.saverSource == "drive" && cfg.clockDrive.isBlank()) "Falta conectar la carpeta" else "Si una sale girada, púlsale ☰") { c, k -> c.copy(saverPhotos = k) })
            add(una("Cambian cada", cfg.saverSeconds, listOf(10 to "10 segundos", 30 to "30 segundos", 60 to "1 minuto", 300 to "5 minutos", 900 to "15 minutos", 3600 to "1 hora")) { c, s -> c.copy(saverSeconds = s) })
            add(una("Movimiento", cfg.saverMove, Barrido.movimientos, "El barrido recorre las fotos que no caben enteras") { c, k -> c.copy(saverMove = k) })
            add(una("Transición", cfg.saverFade, Barrido.transiciones) { c, k -> c.copy(saverFade = k) })
            if (cfg.saverFade != "no") add(una("Duración de la transición", cfg.saverFadeMs, Barrido.duraciones) { c, ms -> c.copy(saverFadeMs = ms) })
        }
        if (conFotos && giros.isNotEmpty()) add(Ajuste("Fotos giradas", detail = giros))
        // Va encima de las fotos: al activarlo, el salvapantallas pasa a enseñarlas.
        add(una("Panel del día", cfg.saverPanel && conFotos, listOf(true to "Activado", false to "Desactivado"), "Encima de las fotos: citas, tiempo, compra…") { c, on ->
            c.copy(saverPanel = on, screensaver = if (on && !conFotos) "fotos" else c.screensaver)
        })
        if (cfg.saverPanel && conFotos) add(Ajuste(
            "Qué se muestra", Panel.parts.count { it.first !in cfg.panelHidden }.let { n -> if (n == Panel.parts.size) "Todo" else if (n == 0) "Solo la hora" else "$n de ${Panel.parts.size}" }, multi = true,
            options = Panel.parts.map { (k, l) -> Opcion(l, k !in cfg.panelHidden) { set { c -> c.copy(panelHidden = if (k in c.panelHidden) c.panelHidden - k else c.panelHidden + k) } } },
        ))
    }, bottom = when {
        cfg.screensaver != "fotos" && cfg.screensaver != "ambas" -> null
        cfg.saverSource == "drive" && cfg.clockDrive.isBlank() -> ({ ConQr(phoneUrl?.let { "$it/fotos" }, "Escanéalo con el móvil (misma wifi) y pega el enlace de la carpeta de Drive con tus fotos.") })
        cfg.saverPanel -> ({ ConQr(phoneUrl?.let { "$it/panel" }, "Para escribir la compra, los cumpleaños y los objetivos, y conectar el iPhone: escanéalo con el móvil (misma wifi).") })
        else -> null
    })

    val n = cfg.vizWaves.coerceIn(3, 5)
    val ondas = WaveLook.colors(cfg)
    val propia = cfg.vizPalette == WaveLook.PROPIA
    val radio = Apartado("radio", "Ondas de la Radio", buildList {
        add(una("Número de ondas", n, listOf(3, 4, 5).map { it to "$it" }) { c, k -> c.copy(vizWaves = k) })
        add(elegir("Colores", WaveLook.palettes.map { (k, label, cols) ->
            Opcion(label, cfg.vizPalette == k, muestra = { Puntos(cols.take(n)) }) { set { it.copy(vizPalette = k) } }
        } + Opcion("A tu gusto", propia, muestra = if (propia) ({ Puntos(ondas.take(n)) }) else null) {
            // La primera vez, parte de los colores que se están viendo.
            set { it.copy(vizPalette = WaveLook.PROPIA, vizColors = it.vizColors.ifEmpty { ondas.toList() }) }
        }))
        if (propia) for (i in 0 until n) {
            val c = ondas[i]
            add(Ajuste(
                "Onda ${i + 1}" + if (i == 0) " · graves" else if (i == n - 1) " · agudos" else "",
                WaveLook.tones.firstOrNull { it.second == c }?.first ?: "Actual", muestra = { Punto(Color(c)) },
                options = WaveLook.tones.map { (name, t) ->
                    Opcion(name, t == c, Color(t)) { set { it.copy(vizColors = WaveLook.colors(it).toMutableList().also { l -> l[i] = t }) } }
                },
            ))
        }
        add(una("Movimiento", cfg.vizMotion, WaveLook.motions) { c, k -> c.copy(vizMotion = k) })
        add(una("Desenfoque", cfg.vizSoft, WaveLook.softs) { c, k -> c.copy(vizSoft = k) })
    }, top = {
        RadioWaves({ MUESTRA }, cfg, Modifier.width(420.dp).height(130.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black))
    })

    val biblioteca = Apartado("biblioteca", "Biblioteca", buildList {
        add(Ajuste(if (busy) "Actualizando…" else "Actualizar biblioteca", detail = "${lib.movies.size} películas · ${lib.shows.size} series · ${lib.photos.size} en el Álbum", onClick = { vm.rescan() }))
        if (cfg.host.isNotBlank()) listOf("movies" to "Películas", "series" to "Series", "album" to "Álbum", "torrents" to "Torrents").forEach { (role, label) ->
            val chosen = when (role) { "movies" -> cfg.movieDirs; "series" -> cfg.seriesDirs; "torrents" -> cfg.torrentDirs; else -> cfg.albumDirs }
            val shown = chosen.ifEmpty { dirs[role].orEmpty() }
            add(Ajuste("Carpeta de $label", if (shown.isEmpty()) "Ninguna" else shown.joinToString(", "), if (chosen.isEmpty()) "Automática" else "", onClick = { vm.navigate(Screen.FolderPick(role)) }))
        }
        if (cfg.availableShares.isNotEmpty()) add(Ajuste(
            "Carpetas del disco", cfg.shares.joinToString(", ").ifEmpty { "Ninguna" }, multi = true,
            options = cfg.availableShares.map { sh -> Opcion(sh, sh in cfg.shares) { vm.toggleShare(sh) } },
        ))
        add(Ajuste("Buscar el disco otra vez", cfg.host.ifBlank { "No encontrado" }, onClick = { vm.autoSetup() }))
    })

    val torrents = Apartado("torrents", "Torrents", buildList {
        if (cfg.host.isNotBlank()) add(una("Guardar", if (!cfg.torrentSave) "no" else if (cfg.torrentDirect) "disco" else "stick", listOf("disco" to "Directo al disco", "stick" to "Primero en el Fire Stick", "no" to "No guardar")) { c, k ->
            if (k == "no") c.copy(torrentSave = false) else c.copy(torrentSave = true, torrentDirect = k == "disco")
        })
        val s = TorrentSearch.sources(cfg).size
        add(Ajuste("Fuentes del buscador", if (s == 1) "1 activa" else "$s activas", onClick = { vm.navigate(Screen.TorrentSources) }))
        add(Ajuste("Comprobar Google Drive", detail = driveBox, onClick = { vm.checkDriveBox() }))
    }, bottom = {
        ConQr(phoneUrl?.let { "$it/torrent#fuera" }, "Para dejar torrents desde fuera de casa: escanéalo con el móvil (misma wifi) y pega el enlace de tu carpeta de Drive.")
    })

    val idiomas = listOf("es" to "Español (España)", "en" to "Inglés", "de" to "Alemán", "fr" to "Francés")
    val avisos = Apartado("avisos", if (cfg.icalUrl.isBlank()) "Subtítulos y canales" else "Subtítulos y avisos", buildList {
        add(Ajuste(
            "Subtítulos", idiomas.filter { it.first in cfg.subLangs }.joinToString(", ") { it.second.substringBefore(" (") }.ifEmpty { "Ninguno" }, "Idiomas para buscarlos. Los vídeos empiezan sin subtítulos", multi = true,
            options = idiomas.map { (k, l) -> Opcion(l, k in cfg.subLangs) { set { c -> c.copy(subLangs = if (k in c.subLangs) c.subLangs - k else c.subLangs + k) } } },
        ))
        if (cfg.hiddenChannels.isNotEmpty()) add(Ajuste(
            "Canales ocultos", "${cfg.hiddenChannels.size}", "Elige uno para volver a mostrarlo", multi = true,
            options = cfg.hiddenChannels.map { ch -> Opcion(ch, false) { vm.unhideChannel(ch) } },
        ))
        if (cfg.icalUrl.isNotBlank()) add(una("Avisar 30 min antes", cfg.calAlert, listOf("siempre" to "Siempre", "sin_video" to "No durante los vídeos", "campana" to "Solo en la campana"), "Eventos del calendario") { c, k -> c.copy(calAlert = k) })
    })

    val movil = Apartado("movil", "Desde el móvil", listOf(
        Ajuste("Cámaras", if (cfg.cameras.isEmpty()) "Ninguna" else "${cfg.cameras.size}"),
        Ajuste("Carátulas (TMDB)", when {
            vm.repo.tmdbKey.isBlank() -> "Falta la clave"
            tmdbOk == true -> "Clave correcta"
            tmdbOk == false -> "La clave no funciona"
            else -> "Comprobando…"
        }),
        Ajuste("OpenSubtitles", cfg.osUser.ifBlank { "Sin usuario" }, if (cfg.osUser.isBlank()) "Funciona igual, con menos descargas al día" else ""),
        Ajuste("Google Drive", if (Drive.serviceEmail(cfg) == null) "Sin configurar" else "", Drive.serviceEmail(cfg)?.let { "Comparte tus carpetas con $it" }.orEmpty()),
        Ajuste("Calendario", if (cfg.icalUrl.isBlank()) "Sin configurar" else "", if (cfg.icalUrl.isBlank()) "" else calendar?.second?.removePrefix("Calendario: ") ?: "Comprobando…"),
        Ajuste("Ciudad", cfg.city.ifBlank { "Manzanares" }),
    ), top = {
        ConQr(phoneUrl, "Lo que hay que escribir se cambia desde el móvil: escanea el código (misma wifi) o abre $phoneUrl mientras esta pantalla esté abierta.")
    }, bottom = {
        Text("Películas: TMDB · Subtítulos: OpenSubtitles · Tiempo: Open-Meteo · Avisos: AEMET", color = Color(0xFF8A8A92), fontSize = 13.sp)
    })

    AjustesPanel(
        vm.ajustes,
        listOfNotNull(aspecto, portada.takeIf { Skins.isReloj }, salva, radio, biblioteca, torrents, avisos, movil),
        Celeste, "Versión ${BuildConfig.VERSION_NAME}",
    )
}
