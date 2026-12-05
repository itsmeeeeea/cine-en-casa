package es.paco.cine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import es.paco.cine.data.CameraService
import es.paco.cine.data.Playable
import es.paco.cine.player.PlayerActivity

@Composable
fun LiveScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    val channels by vm.channels.collectAsState()
    val loading by vm.channelsLoading.collectAsState()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { vm.loadChannels() }

    Column(Modifier.fillMaxSize().background(Color.Black).padding(start = 48.dp, top = 32.dp, end = 48.dp)) {
        Text("TV en directo", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("Emisiones oficiales en abierto. En el reproductor, ▲ ▼ cambian de canal.", color = TextDim, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
        when {
            loading && channels.isEmpty() -> Text("Cargando canales…", color = TextDim)
            channels.isEmpty() -> Text("No se ha podido cargar la lista de canales. Comprueba la conexión a internet.", color = TextDim)
        }
        val playlist = remember(channels) { channels.map { Playable("tv:" + it.name, it.name, it.group, emptyList(), url = it.url, referer = it.referer) } }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(170.dp),
            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            itemsIndexed(channels, key = { _, c -> c.name + c.url }) { i, c ->
                FocusBox(
                    onClick = { PlayerActivity.startLive(ctx, playlist, i) },
                    modifier = Modifier.height(96.dp).then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                ) { f ->
                    Box(Modifier.fillMaxSize().background(if (f) Color(0xFF2A2A33) else Surface1), contentAlignment = Alignment.Center) {
                        if (c.logo != null) {
                            AsyncImage(c.logo, c.name, contentScale = ContentScale.Fit, modifier = Modifier.width(110.dp).height(50.dp).padding(bottom = 18.dp))
                        }
                        Text(
                            c.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp, start = 6.dp, end = 6.dp),
                        )
                    }
                }
            }
        }
    }
    LaunchedEffect(channels.isNotEmpty()) { if (channels.isNotEmpty()) runCatching { first.requestFocus() } }
}

@Composable
fun CamerasScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    val cfg by vm.config.collectAsState()
    val first = remember { FocusRequester() }
    val playlist = remember(cfg) {
        cfg.cameras.mapIndexed { i, ip -> Playable("cam:$ip", "Cámara ${i + 1}", ip, emptyList(), url = CameraService.rtspUrl(ip, cfg.camUser, cfg.camPass)) }
    }
    Column(Modifier.fillMaxSize().background(Color.Black).padding(start = 48.dp, top = 32.dp, end = 48.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Cámaras", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        if (cfg.camUser.isBlank()) {
            Text(
                "Falta el usuario y la contraseña de las cámaras. En la app Tapo del móvil: cámara > Ajustes > Ajustes avanzados > Cuenta de la cámara. Después escríbelos en Ajustes (o desde el móvil).",
                color = Color(0xFFFFB74D), fontSize = 14.sp,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton("Buscar cámaras en la red", { vm.findCameras() }, if (cfg.cameras.isEmpty()) Modifier.focusRequester(first) else Modifier)
            TvButton("Ajustes", { vm.navigate(Screen.Settings) })
        }
        if (cfg.cameras.isEmpty()) Text("Todavía no hay cámaras. Pulsa \"Buscar cámaras en la red\".", color = TextDim)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            playlist.forEachIndexed { i, cam ->
                FocusBox(
                    onClick = { PlayerActivity.startLive(ctx, playlist, i) },
                    modifier = Modifier.width(240.dp).height(135.dp).then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                ) { f ->
                    Column(Modifier.fillMaxSize().background(if (f) Color(0xFF2A2A33) else Surface1).padding(14.dp), verticalArrangement = Arrangement.Center) {
                        Text(cam.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(cam.subtitle, color = TextDim, fontSize = 13.sp)
                        Text("Ver en directo", color = Accent, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
        }
        if (cfg.cameras.isNotEmpty()) Text("En el directo, ▲ ▼ pasan de una cámara a otra.", color = TextDim, fontSize = 13.sp)
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}
