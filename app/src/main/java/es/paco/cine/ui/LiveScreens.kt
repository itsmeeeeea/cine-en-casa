package es.paco.cine.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import es.paco.cine.data.CameraService
import es.paco.cine.data.Channel
import es.paco.cine.data.Playable
import es.paco.cine.data.SmbImage
import es.paco.cine.player.PlayerActivity

@Composable
private fun ChannelGrid(
    channels: List<Channel>,
    favs: List<String> = emptyList(),
    onToggleFav: ((String) -> Unit)? = null,
    onFocus: (Channel) -> Unit = {},
    padding: PaddingValues = PaddingValues(start = 64.dp, end = 64.dp, top = 12.dp, bottom = 48.dp),
    onPlay: (Int) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        contentPadding = padding,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        itemsIndexed(channels, key = { _, c -> c.name + c.url }) { i, c ->
            FocusBox(
                onClick = { onPlay(i) }, focusedScale = 1.05f, onFocused = { onFocus(c) },
                modifier = Modifier.height(96.dp).onPreviewKeyEvent { e ->
                    // Botón ☰ del mando: marcar o quitar favorito.
                    if (onToggleFav != null && e.key == Key.Menu) {
                        if (e.type == KeyEventType.KeyUp) onToggleFav(c.name)
                        true
                    } else false
                },
            ) {
                Box(Modifier.fillMaxSize().background(Surface1), contentAlignment = Alignment.Center) {
                    if (c.logo != null) {
                        AsyncImage(c.logo, c.name, contentScale = ContentScale.Fit, modifier = Modifier.width(100.dp).height(46.dp).padding(bottom = 16.dp))
                    }
                    if (c.name in favs) Text("★", color = Color(0xFFFFC94D), fontSize = 16.sp, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
                    Text(
                        c.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp, start = 6.dp, end = 6.dp),
                    )
                }
            }
        }
    }
}

/**
 * Fila de filtros (chips). No es perezosa para que todos los chips existan y el mando pueda
 * bajar de País a Categoría (antes saltaba directamente a los canales).
 */
@Composable
private fun FilterRow(
    label: String,
    options: List<String>,
    selected: String,
    rowFocus: FocusRequester? = null,
    up: FocusRequester? = null,
    down: FocusRequester? = null,
    onSelect: (String) -> Unit,
) {
    Row(Modifier.padding(start = 64.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = TextDim, fontSize = 14.sp, modifier = Modifier.width(84.dp))
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(end = 64.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { o ->
                val isSel = o == selected
                Pill(
                    o, selected = isSel, onClick = { onSelect(o) },
                    focusRequester = if (isSel) rowFocus else null,
                    modifier = Modifier.focusProperties {
                        if (up != null) this.up = up
                        if (down != null) this.down = down
                    },
                )
            }
        }
    }
}

/**
 * Directo: categorías a la izquierda, canales en el centro y vista previa (sin sonido)
 * del canal con el foco a la derecha. OK abre el canal a pantalla completa.
 */
@Composable
fun LiveContent(vm: AppViewModel) {
    val ctx = LocalContext.current
    val channels by vm.channels.collectAsState()
    val loading by vm.channelsLoading.collectAsState()
    val cfg by vm.config.collectAsState()
    val favs = cfg.favChannels
    val hidden = cfg.hiddenChannels
    var country by rememberSaveable { mutableStateOf("España") }
    var group by rememberSaveable { mutableStateOf(if (cfg.favChannels.isNotEmpty()) "★ Favoritos" else "Todas") }
    var focused by remember { mutableStateOf<Channel?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { vm.loadChannels() }

    val visible = remember(channels, hidden) { channels.filter { it.name !in hidden } }
    val countries = remember(visible) { listOf("Todos") + visible.map { it.country }.filter { it.isNotBlank() }.distinct() }
    if (country !in countries && countries.size > 1) country = countries.getOrElse(1) { "Todos" }
    // Al quitar el último favorito, ese grupo desaparece.
    if (favs.isEmpty() && group == "★ Favoritos") group = "Todas"
    val inCountry = remember(visible, country) { visible.filter { country == "Todos" || it.country == country } }
    val groups = remember(inCountry, favs.isEmpty()) {
        (if (favs.isNotEmpty()) listOf("★ Favoritos") else emptyList()) + listOf("Todas") + inCountry.map { it.group }.filter { it.isNotBlank() }.distinct()
    }
    val shown = remember(inCountry, group, favs) {
        when (group) {
            "Todas" -> inCountry.sortedBy { if (it.name in favs) 0 else 1 }
            "★ Favoritos" -> visible.filter { it.name in favs }
            else -> inCountry.filter { it.group == group }
        }
    }
    menuFor?.let { name ->
        ChannelOptions(name, name in favs, onFav = { vm.toggleFavorite(name); menuFor = null }, onHide = { vm.hideChannel(name); menuFor = null }, onClose = { menuFor = null })
    }
    Row(Modifier.fillMaxSize().padding(start = 56.dp, end = 40.dp, top = 18.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        // Izquierda: país y categorías.
        androidx.compose.foundation.lazy.LazyColumn(
            Modifier.width(190.dp).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = 40.dp),
        ) {
            if (countries.size > 2) {
                item("pais") {
                    Pill("País: $country", onClick = {
                        val i = countries.indexOf(country)
                        country = countries[(i + 1) % countries.size]
                        group = "Todas"
                    })
                }
            }
            items(groups, key = { "g:$it" }) { g ->
                GroupTab(g, selected = g == group, onClick = { group = g }, small = true)
            }
        }
        // Centro: canales.
        Column(Modifier.weight(1f)) {
            when {
                loading && channels.isEmpty() -> Text("Cargando canales…", color = TextDim, modifier = Modifier.padding(top = 12.dp))
                channels.isEmpty() -> Text("No se ha podido cargar la lista de canales. Comprueba la conexión a internet.", color = TextDim, modifier = Modifier.padding(top = 12.dp))
                shown.isEmpty() -> Text("No hay canales en esta categoría.", color = TextDim, modifier = Modifier.padding(top = 12.dp))
            }
            ChannelGrid(shown, favs, { menuFor = it }, onFocus = { focused = it }, padding = PaddingValues(top = 4.dp, bottom = 40.dp, end = 8.dp)) { i ->
                val playlist = shown.map { Playable("tv:" + it.name, it.name, it.group, emptyList(), url = it.url, referer = it.referer) }
                PlayerActivity.startLive(ctx, playlist, i)
            }
        }
        // Derecha: vista previa.
        Column(Modifier.width(340.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.width(340.dp).height(191.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black)) {
                val ch = focused
                if (ch != null) LivePreview(ch) else Text("Vista previa", color = TextDim, modifier = Modifier.align(Alignment.Center))
            }
            focused?.let { ch ->
                Text(ch.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                if (ch.group.isNotBlank()) Text(ch.group, color = TextDim, fontSize = 14.sp)
            }
            Text("OK: ver a pantalla completa\n☰: favorito u ocultar", color = TextDim, fontSize = 13.sp)
        }
    }
}

/** Vídeo pequeño y sin sonido del canal con el foco; arranca tras un momento quieto. */
@Composable
private fun LivePreview(ch: Channel) = LiveVideo(ch.url, ch.referer)

/** Vídeo en directo pequeño y sin sonido (vista previa de canales y cámaras). */
@Composable
fun LiveVideo(url: String, referer: String? = null, rtsp: Boolean = false) {
    val ctx = LocalContext.current
    val vlc = remember { org.videolan.libvlc.LibVLC(ctx, arrayListOf("--network-caching=1500", "--no-audio")) }
    val ch = remember(url, referer) { Channel("", url, null, referer, "") }
    val player = remember { org.videolan.libvlc.MediaPlayer(vlc) }
    // Parar o cambiar un canal que no responde deja esperando a quien lo pide: en un hilo aparte, para que el mando siga.
    val cola = remember { java.util.concurrent.Executors.newSingleThreadExecutor() }
    val turno = remember { java.util.concurrent.atomic.AtomicInteger() }
    var layout by remember { mutableStateOf<org.videolan.libvlc.util.VLCVideoLayout?>(null) }
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { c -> org.videolan.libvlc.util.VLCVideoLayout(c).also { it.descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS; layout = it } },
        modifier = Modifier.fillMaxSize(),
    )
    LaunchedEffect(layout) {
        val l = layout ?: return@LaunchedEffect
        runCatching { player.attachViews(l, null, false, false) }
    }
    LaunchedEffect(ch.url, layout) {
        if (layout == null) return@LaunchedEffect
        val mio = turno.incrementAndGet()
        cola.execute { runCatching { player.stop() } }
        kotlinx.coroutines.delay(900)
        cola.execute { if (turno.get() == mio) runCatching {
            val media = org.videolan.libvlc.Media(vlc, android.net.Uri.parse(ch.url))
            ch.referer?.let { media.addOption(":http-referrer=$it") }
            if (rtsp || ch.url.startsWith("rtsp")) {
                media.addOption(":rtsp-tcp")
                android.net.Uri.parse(ch.url).encodedUserInfo?.let { info ->
                    media.addOption(":rtsp-user=" + android.net.Uri.decode(info.substringBefore(':')))
                    media.addOption(":rtsp-pwd=" + android.net.Uri.decode(info.substringAfter(':', "")))
                }
            }
            player.media = media
            media.release()
            player.volume = 0
            player.play()
        } }
    }
    DisposableEffect(Unit) {
        onDispose {
            turno.incrementAndGet()
            runCatching { player.detachViews() }
            cola.execute { runCatching { player.stop(); player.release(); vlc.release() } }
            cola.shutdown()
        }
    }
}

/** Opciones de un canal (botón ☰): favorito u ocultar. */
@Composable
private fun ChannelOptions(name: String, isFav: Boolean, onFav: () -> Unit, onHide: () -> Unit, onClose: () -> Unit) {
    val first = remember { FocusRequester() }
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose) {
        CineTheme { Column(
            Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xF0141418)).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Pill(if (isFav) "Quitar de favoritos" else "★ Añadir a favoritos", onClick = onFav, focusRequester = first)
            Pill("Ocultar este canal", onClick = onHide)
            Pill("Cancelar", onClick = onClose)
        } }
        // Aquí dentro: el diálogo es otra ventana y fuera aún no existe el botón.
        LaunchedEffect(Unit) { first.pedir() }
    }
}

@Composable
fun RadioContent(vm: AppViewModel) {
    val ctx = LocalContext.current
    val radios by vm.radios.collectAsState()
    var group by rememberSaveable { mutableStateOf("Todas") }
    LaunchedEffect(Unit) { vm.loadRadios() }
    val groups = remember(radios) { listOf("Todas") + radios.map { it.group }.distinct() }
    val shown = remember(radios, group) { radios.filter { group == "Todas" || it.group == group } }
    // Igual que Directo: categorías a la izquierda, emisoras a la derecha.
    Row(Modifier.fillMaxSize().padding(start = 56.dp, end = 40.dp, top = 18.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        androidx.compose.foundation.lazy.LazyColumn(
            Modifier.width(190.dp).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = 40.dp),
        ) {
            items(groups, key = { "g:$it" }) { g ->
                GroupTab(g, selected = g == group, onClick = { group = g }, small = true)
            }
        }
        Column(Modifier.weight(1f)) {
            if (radios.isEmpty()) Text("Cargando emisoras…", color = TextDim, modifier = Modifier.padding(top = 12.dp))
            ChannelGrid(shown, padding = PaddingValues(top = 4.dp, bottom = 40.dp, end = 8.dp)) { i ->
                val playlist = shown.map { Playable("radio:" + it.name, it.name, "Radio · " + it.group, emptyList(), url = it.url, referer = it.referer, logo = it.logo) }
                PlayerActivity.startLive(ctx, playlist, i)
            }
        }
    }
}

/** Código QR para abrir una dirección con la cámara del móvil. */
@Composable
fun QrCode(text: String, sizeDp: Int = 150) {
    val bmp = remember(text) {
        runCatching {
            val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 400, 400)
            val b = Bitmap.createBitmap(m.width, m.height, Bitmap.Config.RGB_565)
            for (x in 0 until m.width) for (y in 0 until m.height) b.setPixel(x, y, if (m[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
            b.asImageBitmap()
        }.getOrNull()
    }
    if (bmp != null) Image(bmp, "Código QR", Modifier.size(sizeDp.dp).clip(RoundedCornerShape(8.dp)))
}

@Composable
fun CamerasContent(vm: AppViewModel) {
    val ctx = LocalContext.current
    val cfg by vm.config.collectAsState()
    val searching by vm.searchingCameras.collectAsState()
    val found by vm.foundCameras.collectAsState()
    var searchedOnce by remember { mutableStateOf(false) }
    val phoneUrl = remember { vm.phoneServer.address()?.let { "$it/#camaras" } }
    DisposableEffect(Unit) {
        vm.phoneServer.start()
        onDispose { vm.phoneServer.stop() }
    }
    LaunchedEffect(Unit) {
        if (cfg.cameras.isEmpty()) { searchedOnce = true; vm.findCameras() }
    }
    val playlist = remember(cfg) {
        cfg.cameras.mapIndexed { i, ip -> Playable("cam:$ip", "Cámara ${i + 1}", ip, emptyList(), url = CameraService.rtspUrl(ip, cfg.camUser, cfg.camPass)) }
    }
    Row(Modifier.fillMaxSize().padding(start = 56.dp, end = 48.dp, top = 18.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (playlist.isNotEmpty()) {
                // Cada cámara con su imagen en directo (calidad baja, sin sonido), una encima de otra.
                androidx.compose.foundation.lazy.LazyColumn(
                    Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(playlist.size) { i ->
                        val cam = playlist[i]
                        val ip = cfg.cameras[i]
                        FocusBox(onClick = { PlayerActivity.startLive(ctx, playlist, i) }, focusedScale = 1.02f, modifier = Modifier.width(520.dp).height(292.dp)) {
                            Box(Modifier.fillMaxSize().background(Color.Black)) {
                                LiveVideo(CameraService.rtspUrl(ip, cfg.camUser, cfg.camPass, hd = false))
                                Text(
                                    "${cam.title} · OK para ver en grande", color = Color.White, fontSize = 13.sp,
                                    modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).clip(RoundedCornerShape(50)).background(PillBg).padding(horizontal = 12.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            } else {
                SectionTitleNoPad(if (searching) "Buscando cámaras en tu red…" else "No he encontrado cámaras")
                if (!searching && searchedOnce) {
                    Text(
                        "Las cámaras Tapo solo aparecen cuando tienen creada la \"Cuenta de la cámara\". Créala en la app Tapo del móvil (paso 1) y vuelve a buscar.",
                        color = TextDim, fontSize = 15.sp,
                    )
                }
            }
            if (playlist.isEmpty()) {
                Pill(if (searching) "Buscando…" else "Buscar cámaras otra vez", onClick = { searchedOnce = true; vm.findCameras() })
            }
        }
        // Pasos para configurarlas desde el móvil
        Column(
            Modifier.width(360.dp).clip(RoundedCornerShape(12.dp)).background(PillBg).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Configurar las cámaras", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text("1. En la app Tapo del móvil: cámara > ⚙ Ajustes > Ajustes avanzados > Cuenta de la cámara. Crea un usuario y una contraseña.", color = Color(0xFFDDDDDD), fontSize = 14.sp)
            Text("2. Escanea este código con el móvil (misma wifi) y escribe ese usuario y contraseña. Si la cámara no aparece, escribe también su IP (está en la app Tapo, Información del dispositivo).", color = Color(0xFFDDDDDD), fontSize = 14.sp)
            if (phoneUrl != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    QrCode(phoneUrl, 130)
                    Text(phoneUrl, color = Celeste, fontSize = 13.sp)
                }
            } else Text("Conecta el Fire Stick a la wifi.", color = TextDim, fontSize = 14.sp)
            Text(
                if (cfg.camUser.isBlank()) "Estado: falta el usuario de las cámaras." else "Estado: usuario \"${cfg.camUser}\" guardado.",
                color = if (cfg.camUser.isBlank()) Color(0xFFFFB74D) else Color(0xFF81C784), fontSize = 13.sp,
            )
            Text("OK sobre una cámara: verla en grande. En grande, ▲ ▼ pasan de una a otra.", color = TextDim, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(if (searching) "Buscando…" else "Buscar otra vez", onClick = { searchedOnce = true; vm.findCameras() })
                if (cfg.cameras.isNotEmpty()) Pill("Quitar la última", onClick = { vm.removeCamera(cfg.cameras.last()) })
            }
            if (found.isNotEmpty()) Text("Encontradas: ${found.joinToString(", ")}", color = TextDim, fontSize = 12.sp)
        }
    }
}

@Composable
private fun SectionTitleNoPad(text: String) {
    Text(text, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
}

/** Visor de fotos a pantalla completa: ◀ ▶ para pasar. */
@Composable
fun PhotoViewer(vm: AppViewModel, start: Int) {
    val ctx = LocalContext.current
    val lib by vm.library.collectAsState()
    var index by remember { mutableIntStateOf(start) }
    val focus = remember { FocusRequester() }
    val photos = lib.photos
    if (photos.isEmpty()) return
    val p = photos[index.coerceIn(0, photos.size - 1)]
    FocusBox(
        onClick = { if (p.isVideo) playAlbumVideo(ctx, p) else index = (index + 1) % photos.size }, focusedScale = 1f, shape = RoundedCornerShape(0.dp),
        modifier = Modifier.fillMaxSize().focusRequester(focus).onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (e.key) {
                Key.DirectionRight -> { index = (index + 1) % photos.size; true }
                Key.DirectionLeft -> { index = (index - 1 + photos.size) % photos.size; true }
                Key.DirectionDown -> { if (!p.isVideo) vm.turnPhoto("disco:" + p.path); true }
                Key.DirectionUp -> { if (!p.isVideo) vm.turnPhoto("disco:" + p.path, -90); true }
                else -> false
            }
        },
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (p.isVideo) {
                Text("▶  Vídeo · pulsa OK para verlo", color = Color.White, fontSize = 22.sp, modifier = Modifier.align(Alignment.Center))
            } else {
                AsyncImage(fotoAlbum(p.path), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
            Text(
                "${index + 1} / ${photos.size}   ◀ ▶" + if (p.isVideo) "" else "   ·   ▲ ▼ girar", color = Color.White, fontSize = 13.sp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x99000000)).padding(8.dp),
            )
        }
    }
    FocoInicial(focus)
}

@Suppress("unused")
private fun unusedRef(m: Modifier) = m.fillMaxWidth()
