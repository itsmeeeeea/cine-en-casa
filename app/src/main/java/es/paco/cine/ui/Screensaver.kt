package es.paco.cine.ui

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import es.paco.cine.data.CameraService
import es.paco.cine.data.Panel
import es.paco.cine.data.Playable
import es.paco.cine.data.ServerConfig
import es.paco.cine.ui.skin.reloj.FotosPortada
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Salvapantallas. mode: "fotos", "camaras" o "ambas" (1 minuto de fotos y 1 minuto de cámaras).
 * Las fotos salen del Álbum, de la carpeta de Drive o de los fondos, y encima puede ir el panel
 * del día. ☰ gira la foto y cualquier otro botón del mando lo cierra (lo gestiona MainActivity).
 */
@Composable
fun Screensaver(vm: AppViewModel, mode: String, launchCams: (List<Playable>, Long) -> Unit) {
    val lib by vm.library.collectAsState()
    val cfg by vm.config.collectAsState()
    val ctx = LocalContext.current
    val cams = remember(cfg.cameras, cfg.camUser, cfg.camPass) {
        cfg.cameras.mapIndexed { i, ip -> Playable("cam:$ip", "Cámara ${i + 1}", ip, emptyList(), url = CameraService.rtspUrl(ip, cfg.camUser, cfg.camPass)) }
    }
    val useCams = (mode == "camaras" || mode == "ambas") && cams.isNotEmpty()
    val usePhotos = mode != "camaras" || cams.isEmpty()
    val panel = cfg.saverPanel && mode != "camaras"
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    val now by produceState(LocalDateTime.now()) { while (true) { value = LocalDateTime.now(); delay(1_000) } }

    LaunchedEffect(mode, cams) {
        if (!useCams) return@LaunchedEffect
        if (!usePhotos) { launchCams(cams, 0); return@LaunchedEffect }
        // Un minuto de fotos, uno de cámaras.
        while (true) { delay(60_000); launchCams(cams, 60_000); delay(60_000) }
    }

    LaunchedEffect(usePhotos, cfg.saverSource, cfg.clockDrive, cfg.saverSeconds, panel, lib.photos.size) {
        if (!usePhotos) return@LaunchedEffect
        while (true) {
            // Si su origen no tiene fotos o no contesta, las del Álbum y, si no, los fondos.
            var list = emptyList<String>()
            for (s in listOf(cfg.saverSource, "album", "kittv")) { list = FotosPortada.listar(vm, s).shuffled(); if (list.isNotEmpty()) break }
            var shown = 0
            val since = System.currentTimeMillis()
            for (key in list) {
                val b = FotosPortada.abrir(ctx, key) ?: continue
                // Con el panel llenan la pantalla: las verticales solo si no hay otras.
                if (panel && b.height > b.width && list.size >= 4) continue
                photo = b
                shown++
                // ☰ la gira, y vuelve a contar el tiempo.
                while (withTimeoutOrNull(cfg.saverSeconds * 1000L) { vm.saverTurn.receive() } != null) {
                    vm.turnPhoto(key)
                    FotosPortada.abrir(ctx, key)?.let { photo = it }
                }
                // De vez en cuando se vuelve a mirar la carpeta, por si hay fotos nuevas.
                if (System.currentTimeMillis() - since > 30 * 60_000L) break
            }
            if (shown == 0) {
                if (photo == null) photo = FotosPortada.abrir(ctx, "kittv:" + Look.backgroundKey)
                delay(60_000)
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (usePhotos) Crossfade(targetState = photo, animationSpec = tween(1500), label = "saver") { b ->
            if (b != null) Image(remember(b) { b.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = if (panel) ContentScale.Crop else ContentScale.Fit)
        } else AppBackground()
        if (panel) {
            val extras by vm.extras.collectAsState()
            val calendar by vm.calendarState.collectAsState()
            PanelDia(datosPanel(cfg, extras, calendar, now.withSecond(0).withNano(0)), Celeste)
        } else Text(
            now.format(DateTimeFormatter.ofPattern("HH:mm")), color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.align(Alignment.BottomEnd).padding(32.dp).clip(RoundedCornerShape(50)).background(PillBg).padding(horizontal = 20.dp, vertical = 8.dp),
        )
    }
}

private fun datosPanel(cfg: ServerConfig, extras: Extras, calendar: Pair<Boolean, String>?, now: LocalDateTime): DatosPanel {
    fun on(part: String) = part !in cfg.panelHidden
    val today = now.toLocalDate()
    return DatosPanel(
        now, extras.place,
        weather = extras.weather.takeIf { on("tiempo") },
        // Los cumpleaños van en su apartado, si se enseña.
        citas = if (on("citas")) extras.agenda.filter { it.end.isAfter(now) && !(on("fechas") && Panel.isSpecial(it)) } else null,
        sinCitas = when {
            cfg.icalUrl.isBlank() -> "Falta conectar el calendario, en Ajustes"
            calendar == null -> "Leyendo el calendario…"
            !calendar.first -> "No se puede leer el calendario"
            else -> "Sin citas a la vista"
        },
        fechas = if (on("fechas")) Panel.dates(cfg.panelDates, extras.agenda.filter { it.end.isAfter(now) }, today) else null,
        compra = if (on("compra")) cfg.panelBuy else null,
        actividad = if (on("ejercicio")) Panel.activity(cfg, today) else null,
        objetivos = cfg.panelGoals,
    )
}
