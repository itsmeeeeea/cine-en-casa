package es.paco.cine.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import es.paco.cine.data.CameraService
import es.paco.cine.data.Playable
import es.paco.cine.data.SmbImage
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Salvapantallas. mode: "fotos" (fotos del Álbum), "camaras" o "ambas" (1 minuto de fotos
 * y 1 minuto de cámaras). Cualquier botón del mando lo cierra (lo gestiona MainActivity).
 */
@Composable
fun Screensaver(vm: AppViewModel, mode: String, launchCams: (List<Playable>, Long) -> Unit) {
    val lib by vm.library.collectAsState()
    val cfg by vm.config.collectAsState()
    val photos = remember(lib) { lib.photos.filter { !it.isVideo }.shuffled() }
    val cams = remember(cfg) {
        cfg.cameras.mapIndexed { i, ip -> Playable("cam:$ip", "Cámara ${i + 1}", ip, emptyList(), url = CameraService.rtspUrl(ip, cfg.camUser, cfg.camPass)) }
    }
    val useCams = (mode == "camaras" || mode == "ambas") && cams.isNotEmpty()
    val usePhotos = mode != "camaras" || cams.isEmpty()
    var index by remember { mutableIntStateOf(0) }
    val now by produceState(LocalDateTime.now()) { while (true) { value = LocalDateTime.now(); delay(10_000) } }

    LaunchedEffect(mode, photos.size, cams.size) {
        if (useCams && !usePhotos) { launchCams(cams, 0); return@LaunchedEffect }
        var shownMs = 0L
        while (true) {
            delay(10_000)
            shownMs += 10_000
            if (photos.isNotEmpty()) index = (index + 1) % photos.size
            if (useCams && shownMs >= 60_000) { shownMs = 0; launchCams(cams, 60_000) }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (usePhotos && photos.isNotEmpty()) {
            Crossfade(targetState = index, animationSpec = tween(1500), label = "saver") { i ->
                AsyncImage(SmbImage(photos[i % photos.size].path), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
        } else {
            AppBackground()
        }
        Text(
            now.format(DateTimeFormatter.ofPattern("HH:mm")), color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.align(Alignment.BottomEnd).padding(32.dp).clip(RoundedCornerShape(50)).background(PillBg).padding(horizontal = 20.dp, vertical = 8.dp),
        )
    }
}
