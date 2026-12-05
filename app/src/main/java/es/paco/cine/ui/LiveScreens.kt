package es.paco.cine.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
private fun ChannelGrid(channels: List<Channel>, favs: List<String> = emptyList(), onToggleFav: ((String) -> Unit)? = null, onPlay: (Int) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(170.dp),
        contentPadding = PaddingValues(start = 64.dp, end = 64.dp, top = 12.dp, bottom = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        itemsIndexed(channels, key = { _, c -> c.name + c.url }) { i, c ->
            FocusBox(
                onClick = { onPlay(i) }, focusedScale = 1.05f,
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

@Composable
private fun FilterRow(label: String, options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.padding(start = 64.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = TextDim, fontSize = 14.sp, modifier = Modifier.width(84.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(end = 64.dp)) {
            items(options) { o -> Pill(o, selected = o == selected, onClick = { onSelect(o) }) }
        }
    }
}

@Composable
fun LiveContent(vm: AppViewModel) {
    val ctx = LocalContext.current
    val channels by vm.channels.collectAsState()
    val loading by vm.channelsLoading.collectAsState()
    val cfg by vm.config.collectAsState()
    val favs = cfg.favChannels
    var country by rememberSaveable { mutableStateOf("Todos") }
    var group by rememberSaveable { mutableStateOf("Todas") }
    LaunchedEffect(Unit) { vm.loadChannels() }

    val countries = remember(channels) { listOf("Todos") + channels.map { it.country }.filter { it.isNotBlank() }.distinct() }
    val groups = remember(channels, country, favs.isEmpty()) { listOf("Todas") + (if (favs.isNotEmpty()) listOf("★ Favoritos") else emptyList()) + channels.filter { country == "Todos" || it.country == country }.map { it.group }.distinct() }
    val shown = remember(channels, country, group, favs) {
        channels.filter {
            (country == "Todos" || it.country == country) &&
                (group == "Todas" || it.group == group || (group == "★ Favoritos" && it.name in favs))
        }.let { list -> if (group == "Todas") list.sortedBy { if (it.name in favs) 0 else 1 } else list }
    }
    Column(Modifier.fillMaxSize()) {
        if (countries.size > 2) FilterRow("País", countries, country) { country = it; group = "Todas" }
        FilterRow("Categoría", groups, group) { group = it }
        when {
            loading && channels.isEmpty() -> Text("Cargando canales…", color = TextDim, modifier = Modifier.padding(start = 64.dp, top = 20.dp))
            channels.isEmpty() -> Text("No se ha podido cargar la lista de canales. Comprueba la conexión a internet.", color = TextDim, modifier = Modifier.padding(start = 64.dp, top = 20.dp))
        }
        Text("Pulsa ☰ en el mando sobre un canal para marcarlo como favorito.", color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(start = 64.dp, top = 8.dp))
        ChannelGrid(shown, favs, { vm.toggleFavorite(it) }) { i ->
            val playlist = shown.map { Playable("tv:" + it.name, it.name, it.group, emptyList(), url = it.url, referer = it.referer) }
            PlayerActivity.startLive(ctx, playlist, i)
        }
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
    Column(Modifier.fillMaxSize()) {
        FilterRow("Categoría", groups, group) { group = it }
        if (radios.isEmpty()) Text("Cargando emisoras…", color = TextDim, modifier = Modifier.padding(start = 64.dp, top = 20.dp))
        ChannelGrid(shown) { i ->
            val playlist = shown.map { Playable("radio:" + it.name, it.name, "Radio · " + it.group, emptyList(), url = it.url, referer = it.referer) }
            PlayerActivity.startLive(ctx, playlist, i)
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
    Row(Modifier.fillMaxSize().padding(start = 64.dp, end = 64.dp, top = 24.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (playlist.isNotEmpty()) {
                SectionTitleNoPad("Tus cámaras")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(playlist.size) { i ->
                        val cam = playlist[i]
                        FocusBox(onClick = { PlayerActivity.startLive(ctx, playlist, i) }, modifier = Modifier.width(240.dp).height(135.dp)) {
                            Column(Modifier.fillMaxSize().background(Surface1).padding(14.dp), verticalArrangement = Arrangement.Center) {
                                Text(cam.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                                Text(cam.subtitle, color = TextDim, fontSize = 13.sp)
                                Text("Ver en directo", color = Celeste, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                            }
                        }
                    }
                }
                Text("En el directo, ▲ ▼ pasan de una cámara a otra.", color = TextDim, fontSize = 13.sp)
            } else {
                SectionTitleNoPad(if (searching) "Buscando cámaras en tu red…" else "No he encontrado cámaras")
                if (!searching && searchedOnce) {
                    Text(
                        "Las cámaras Tapo solo aparecen cuando tienen creada la \"Cuenta de la cámara\". Créala en la app Tapo del móvil (paso 1) y vuelve a buscar.",
                        color = TextDim, fontSize = 15.sp,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill(if (searching) "Buscando…" else "Buscar cámaras otra vez", onClick = { searchedOnce = true; vm.findCameras() })
                if (cfg.cameras.isNotEmpty()) Pill("Quitar la última", onClick = { vm.removeCamera(cfg.cameras.last()) })
            }
            if (found.isNotEmpty()) Text("Encontradas en la última búsqueda: ${found.joinToString(", ")}", color = TextDim, fontSize = 13.sp)
        }
        // Pasos para configurarlas desde el móvil
        Column(
            Modifier.width(400.dp).clip(RoundedCornerShape(12.dp)).background(Surface1).padding(18.dp),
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
    val lib by vm.library.collectAsState()
    var index by remember { mutableIntStateOf(start) }
    val focus = remember { FocusRequester() }
    val photos = lib.photos
    if (photos.isEmpty()) return
    val p = photos[index.coerceIn(0, photos.size - 1)]
    FocusBox(
        onClick = { index = (index + 1) % photos.size }, focusedScale = 1f, shape = RoundedCornerShape(0.dp),
        modifier = Modifier.fillMaxSize().focusRequester(focus).onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (e.key) {
                Key.DirectionRight -> { index = (index + 1) % photos.size; true }
                Key.DirectionLeft -> { index = (index - 1 + photos.size) % photos.size; true }
                else -> false
            }
        },
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AsyncImage(SmbImage(p.path), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            Text(
                "${index + 1} / ${photos.size}   ◀ ▶", color = Color.White, fontSize = 13.sp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x99000000)).padding(8.dp),
            )
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

@Suppress("unused")
private fun unusedRef(m: Modifier) = m.fillMaxWidth()
