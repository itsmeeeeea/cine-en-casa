package es.paco.cine.ui.skin.reloj

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import es.paco.cine.R
import es.paco.cine.data.tmdbImage
import es.paco.cine.ui.AlbumGrid
import es.paco.cine.ui.AppViewModel
import es.paco.cine.ui.CamerasContent
import es.paco.cine.ui.Celeste
import es.paco.cine.ui.InicioContent
import es.paco.cine.ui.LiveContent
import es.paco.cine.ui.PillBg
import es.paco.cine.ui.Pill
import es.paco.cine.ui.PosterGrid
import es.paco.cine.ui.PosterImage
import es.paco.cine.ui.QrCode
import es.paco.cine.ui.RadioContent
import es.paco.cine.ui.Screen
import es.paco.cine.ui.SettingRow
import es.paco.cine.ui.TextDim
import es.paco.cine.ui.TorrentsContent
import es.paco.cine.ui.bellLines
import es.paco.cine.ui.formatRuntime
import es.paco.cine.ui.playEpisode
import es.paco.cine.ui.playMovie
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Cifras = FontFamily(Font(R.font.antonio))

/** Fondo de todas las pantallas de la skin: la foto de la portada, desenfocada y oscurecida. También va cambiando las fotos. */
@Composable
fun FondoReloj(vm: AppViewModel) {
    val ctx = LocalContext.current
    val life = LocalLifecycleOwner.current
    val cfg by vm.config.collectAsState()
    val lib by vm.library.collectAsState()
    val fondo by FotosPortada.fondo.collectAsState()
    val album = if (cfg.clockSource == "album") lib.photos.size else 0
    val back = if (cfg.clockSource == "kittv") cfg.background else ""
    LaunchedEffect(cfg.clockSource, cfg.clockDrive, cfg.clockFixed, cfg.clockMinutes, album, back) {
        // Solo con KITTV delante: no gastar mientras se ve una película.
        life.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { FotosPortada.run(ctx.applicationContext, vm); delay(200) }
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF0B0E12))) {
        fondo?.let { Image(it.blur, null, contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium, modifier = Modifier.fillMaxSize()) }
        Box(Modifier.fillMaxSize().background(Color(0x8C000000)))
    }
}

@Composable
private fun ahora(): LocalDateTime {
    val now by produceState(LocalDateTime.now().withSecond(0).withNano(0)) {
        while (true) { value = LocalDateTime.now().withSecond(0).withNano(0); delay(1000) }
    }
    return now
}

private val HORA = DateTimeFormatter.ofPattern("HH:mm")
private val FECHA = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", Locale("es", "ES"))

/** Abre un apartado de la fila de iconos. */
private fun abrir(vm: AppViewModel, key: String) {
    fun mi(s: AppViewModel.SubTab) { vm.subTab.value = s; vm.tab.value = AppViewModel.Tab.MiTv }
    when (key) {
        "inicio" -> mi(AppViewModel.SubTab.Inicio)
        "series" -> mi(AppViewModel.SubTab.Series)
        "peliculas" -> mi(AppViewModel.SubTab.Peliculas)
        "album" -> mi(AppViewModel.SubTab.Album)
        "torrents" -> mi(AppViewModel.SubTab.Torrents)
        "directo" -> vm.tab.value = AppViewModel.Tab.Directo
        "radio" -> vm.tab.value = AppViewModel.Tab.Radio
        "camaras" -> vm.tab.value = AppViewModel.Tab.Camaras
        "buscar" -> vm.navigate(Screen.Search)
        "ajustes" -> vm.navigate(Screen.Settings)
    }
}

@Composable
fun RelojHome(vm: AppViewModel, listState: LazyListState) {
    val tab by vm.tab.collectAsState()
    val sub by vm.subTab.collectAsState()
    val portada = tab == AppViewModel.Tab.MiTv && sub == AppViewModel.SubTab.Inicio
    BackHandler(enabled = !portada) { abrir(vm, "inicio") }
    if (portada) { PortadaReloj(vm, listState); return }
    Column(Modifier.fillMaxSize()) {
        Barra(vm, tab, sub)
        when (tab) {
            AppViewModel.Tab.MiTv -> when (sub) {
                AppViewModel.SubTab.Series -> PosterGrid(vm, shows = true)
                AppViewModel.SubTab.Peliculas -> PosterGrid(vm, shows = false)
                AppViewModel.SubTab.Album -> AlbumGrid(vm)
                else -> TorrentsContent(vm)
            }
            AppViewModel.Tab.Directo -> LiveContent(vm)
            AppViewModel.Tab.Radio -> RadioContent(vm)
            AppViewModel.Tab.Camaras -> CamerasContent(vm)
        }
    }
}

@Composable
private fun PortadaReloj(vm: AppViewModel, listState: LazyListState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val fondo by FotosPortada.fondo.collectAsState()
    val extras by vm.extras.collectAsState()
    val lib by vm.library.collectAsState()
    val prog by vm.progress.collectAsState()
    val now = ahora()
    val item = remember(lib, prog) { vm.continueWatching().firstOrNull() }
    val bell = bellLines(extras, now)

    // Al bajar a las filas, la foto se funde con el fondo desenfocado.
    Box(Modifier.fillMaxSize().graphicsLayer {
        alpha = if (listState.firstVisibleItemIndex > 0) 0f else 1f - (listState.firstVisibleItemScrollOffset / (size.height * 0.5f)).coerceIn(0f, 1f)
    }) { FotoConReloj(fondo, now.format(HORA), Cifras) }

    BackHandler(enabled = listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
        vm.lastHomeFocus = "series"
        scope.launch { listState.scrollToItem(0); vm.homeFocusAgain.value++ }
    }

    InicioContent(vm, listState) {
        Box(Modifier.fillMaxWidth().height(720.dp)) {
            Portada(
                date = now.format(FECHA).replaceFirstChar { it.uppercase() },
                weather = extras.weather?.let { "${it.temp}° ${it.description}".trim() },
                weatherIcon = extras.weather?.let { Iconos.weather(it.code, now.hour >= 20 || now.hour < 8) },
                clockTop = fondo?.clockTop ?: Medidas.NORMAL,
                buttons = listOf(
                    Boton("b:luna", Iconos.moon) { vm.saverNow.tryEmit(Unit) },
                    Boton("b:foto", Iconos.photo) { FotosPortada.next() },
                    // Sin avisos la campana no se puede elegir.
                    Boton("b:avisos", Iconos.bell, bell.size, if (bell.isEmpty()) null else ({ vm.showStatus(bell.joinToString("\n")) })),
                    Boton("b:ajustes", Iconos.settings) { abrir(vm, "ajustes") },
                ),
                cont = item?.let { ci ->
                    val p = ci.progress?.takeIf { it.inProgress }
                    val left = p?.let { "quedan ${formatRuntime(((it.durationMs - it.positionMs) / 60000).toInt().coerceAtLeast(1))}" }
                    val m = ci.movie
                    if (m != null) Continuar(m.title, left?.replaceFirstChar { it.uppercase() }.orEmpty(), p?.fraction ?: 0f, { PosterImage(tmdbImage(m.backdrop, "w780"), m.title) }) { playMovie(ctx, vm, m, resume = true) }
                    else {
                        val s = ci.show!!
                        val e = ci.episode!!
                        Continuar(
                            s.title, "T${e.season} · E${e.episode} · " + (left ?: "siguiente capítulo"), p?.fraction ?: 0f,
                            { PosterImage(tmdbImage(e.still, "w780") ?: tmdbImage(s.backdrop, "w780"), s.title) },
                        ) { playEpisode(ctx, vm, s, e, resume = true) }
                    }
                },
                tiles = fichas { key -> if (key == "mas") ({ focus.moveFocus(FocusDirection.Down); Unit }) else ({ abrir(vm, key) }) },
                accent = Celeste,
                logo = { Image(painterResource(R.drawable.kittv_logo), "KITTV", Modifier.height(24.dp)) },
                focusOf = { key ->
                    val fr = remember { FocusRequester() }
                    val again by vm.homeFocusAgain.collectAsState()
                    // Al entrar, el foco va a lo último elegido; la primera vez, a Series.
                    if ((vm.lastHomeFocus ?: "series") == key) LaunchedEffect(again) { runCatching { fr.requestFocus() } }
                    Modifier.focusRequester(fr)
                },
                onFocused = { key ->
                    vm.lastHomeFocus = key
                    if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) scope.launch { listState.animateScrollToItem(0) }
                },
            )
        }
    }
}

/** Barra de los apartados: la fila de iconos en pequeño, para saltar de uno a otro sin volver a la portada. */
@Composable
private fun Barra(vm: AppViewModel, tab: AppViewModel.Tab, sub: AppViewModel.SubTab) {
    val extras by vm.extras.collectAsState()
    val now = ahora()
    val here = when (tab) {
        AppViewModel.Tab.Directo -> "directo"
        AppViewModel.Tab.Radio -> "radio"
        AppViewModel.Tab.Camaras -> "camaras"
        else -> when (sub) {
            AppViewModel.SubTab.Series -> "series"
            AppViewModel.SubTab.Peliculas -> "peliculas"
            AppViewModel.SubTab.Album -> "album"
            else -> "torrents"
        }
    }
    val first = remember { FocusRequester() }
    val pill = RoundedCornerShape(50)
    Row(Modifier.fillMaxWidth().padding(start = 56.dp, end = 56.dp, top = 28.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.clip(pill).background(PillBg).padding(5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val items = listOf(Ficha("inicio", "Portada", Iconos.home, emptyList(), {})) + fichas { {} }.filter { it.key != "mas" } + Ficha("ajustes", "Ajustes", Iconos.settings, emptyList(), {})
            items.forEach { t ->
                val on = t.key == here
                Foco({ abrir(vm, t.key) }, Celeste, pill, if (on) Modifier.focusRequester(first) else Modifier) { f ->
                    Row(
                        Modifier.height(40.dp).background(if (on) Color(0x40FFFFFF) else if (f) Color(0x26FFFFFF) else Color.Transparent).padding(horizontal = 13.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icono(t.icon, 21.dp)
                        // El nombre, solo en el elegido y en el que tiene el foco.
                        if (on || f) Text(t.label, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Row(Modifier.clip(pill).background(PillBg).height(50.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            extras.weather?.let {
                Icono(Iconos.weather(it.code, now.hour >= 20 || now.hour < 8), 20.dp)
                Text("${it.temp}°", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(4.dp))
            }
            Text(now.format(HORA), color = Color.White, fontSize = 24.sp, fontFamily = Cifras, letterSpacing = 1.sp)
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

/** Ajustes propios de la skin: de dónde salen las fotos y si cambian. */
@Composable
fun AjustesReloj(vm: AppViewModel, phoneUrl: String?) {
    val cfg by vm.config.collectAsState()
    val state by FotosPortada.state.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingRow("Fotos de la portada") {
            listOf("album" to "Álbum", "drive" to "Google Drive", "kittv" to "Fondos de KITTV").forEach { (k, l) ->
                Pill(l, selected = cfg.clockSource == k, onClick = { vm.update { it.copy(clockSource = k) } })
            }
            if (cfg.clockSource != "kittv") Text(state, color = TextDim, fontSize = 14.sp, modifier = Modifier.align(Alignment.CenterVertically))
        }
        if (cfg.clockSource == "drive" && phoneUrl != null) Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            QrCode("$phoneUrl/fotos", 110)
            Text(
                (if (cfg.clockDrive.isBlank()) "Escanéalo con el móvil (misma wifi) y pega el enlace de la carpeta de Drive con tus fotos." else "Carpeta conectada. Para cambiarla, escanéalo con el móvil (misma wifi).") + "\nTambién en $phoneUrl/fotos",
                color = TextDim, fontSize = 14.sp, modifier = Modifier.width(520.dp),
            )
        }
        if (cfg.clockSource != "kittv") {
            SettingRow("Cambio de foto") {
                Pill("Aleatorio", selected = !cfg.clockFixed, onClick = { vm.update { it.copy(clockFixed = false) } })
                // Se queda la que se está viendo.
                Pill("Fija", selected = cfg.clockFixed, onClick = { vm.update { it.copy(clockFixed = true, clockPhoto = FotosPortada.current) } })
                Pill("Pasar a otra foto", onClick = { FotosPortada.next() })
            }
            if (!cfg.clockFixed) SettingRow("Cambia cada") {
                listOf(1, 5, 15, 60).forEach { m -> Pill(if (m == 60) "1 hora" else "$m min", selected = cfg.clockMinutes == m, onClick = { vm.update { it.copy(clockMinutes = m) } }) }
            }
        }
    }
}
