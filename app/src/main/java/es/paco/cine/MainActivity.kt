package es.paco.cine

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import es.paco.cine.ui.AppViewModel
import es.paco.cine.ui.CineTheme
import es.paco.cine.ui.FixMatchScreen
import es.paco.cine.ui.FolderPickScreen
import es.paco.cine.ui.HomeScreen
import es.paco.cine.ui.MovieDetailScreen
import es.paco.cine.ui.Screen
import es.paco.cine.ui.SearchScreen
import es.paco.cine.ui.SettingsScreen
import es.paco.cine.ui.ShowDetailScreen
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    /** Momento de la última pulsación del mando (para el salvapantallas). */
    private var lastInput by androidx.compose.runtime.mutableLongStateOf(System.currentTimeMillis())
    private var saverOn by androidx.compose.runtime.mutableStateOf(false)
    /** Si el salvapantallas abrió las cámaras: cuándo y cuánto debían durar. */
    private var camsLaunchedAt = 0L
    private var camsDuration = 0L

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        lastInput = System.currentTimeMillis()
        if (saverOn) {
            // ☰ gira la foto; cualquier otro botón lo cierra.
            val up = event.action == android.view.KeyEvent.ACTION_UP
            if (event.keyCode == android.view.KeyEvent.KEYCODE_MENU) { if (up) vm.saverTurn.trySend(Unit) } else if (up) saverOn = false
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onResume() {
        super.onResume()
        if (camsLaunchedAt > 0) {
            val elapsed = System.currentTimeMillis() - camsLaunchedAt
            // Si las cámaras se cerraron antes de tiempo es que se pulsó un botón: fuera salvapantallas.
            if (camsDuration == 0L || elapsed < camsDuration - 3000) saverOn = false
            camsLaunchedAt = 0
        } else saverOn = false // Se vuelve de una película (o de otra app): nunca con el salvapantallas puesto.
        lastInput = System.currentTimeMillis()
    }

    private fun launchCams(cams: List<es.paco.cine.data.Playable>, durationMs: Long) {
        camsLaunchedAt = System.currentTimeMillis()
        camsDuration = durationMs
        es.paco.cine.player.PlayerActivity.startSaver(this, cams, durationMs)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CineTheme {
                val stack by vm.stack.collectAsState()
                val status by vm.status.collectAsState()
                val busy by vm.busy.collectAsState()
                val homeListState = rememberLazyListState()
                val tab by vm.tab.collectAsState()
                val cfg by vm.config.collectAsState()
                androidx.compose.runtime.SideEffect {
                    es.paco.cine.ui.skin.Skins.current = cfg.skin
                    es.paco.cine.ui.Look.accentKey = cfg.accent
                    es.paco.cine.ui.Look.backgroundKey = cfg.background
                }
                // Botón de la luna (skin Reloj gigante): salvapantallas ya.
                LaunchedEffect(Unit) { vm.saverNow.collect { saverOn = true } }
                // Salvapantallas: tras X minutos sin tocar el mando. Solo cuenta con esta pantalla delante: mientras
                // se ve una película las pulsaciones van al reproductor y aquí parecería que no hay nadie. Lo mismo
                // pasa con un diálogo abierto (otra ventana) y al escribir con el teclado en pantalla.
                // Mientras tanto se impide que salte antes el del Fire Stick; a las cuatro horas se le deja y el aparato descansa.
                LaunchedEffect(cfg.screensaver, cfg.screensaverMin) {
                    val awake = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                    while (true) {
                        delay(10_000)
                        val idle = System.currentTimeMillis() - maxOf(lastInput, es.paco.cine.ui.Mando.escrito)
                        if (cfg.screensaver != "no" && idle < 4 * 3600_000L) window.addFlags(awake) else window.clearFlags(awake)
                        if (lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED && hasWindowFocus() && !saverOn && cfg.screensaver != "no" && idle > cfg.screensaverMin * 60_000L &&
                            stack.last() !is Screen.PhotoView && !isFinishing
                        ) saverOn = true
                    }
                }
                BackHandler(enabled = stack.size > 1) { vm.back() }
                BackHandler(enabled = stack.size == 1 && tab != AppViewModel.Tab.MiTv) { vm.tab.value = AppViewModel.Tab.MiTv }
                Box(
                    Modifier.fillMaxSize().onPreviewKeyEvent { e ->
                        // Atrás siempre vuelve a la pantalla anterior, aunque un campo de texto tenga el foco.
                        if (e.key == Key.Back && stack.size > 1) {
                            if (e.type == KeyEventType.KeyUp) vm.back()
                            true
                        } else false
                    },
                ) {
                    if (es.paco.cine.ui.skin.Skins.isReloj) es.paco.cine.ui.skin.reloj.FondoReloj(vm) else es.paco.cine.ui.AppBackground()
                    // Cada pantalla guarda su estado (búsqueda, filtros, por dónde iba la lista) mientras hay otra encima.
                    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                    val keys = stack.mapIndexed { i, s -> "$i:${s.hashCode()}" }
                    val before = androidx.compose.runtime.remember { mutableSetOf<String>() }
                    LaunchedEffect(keys) {
                        (before - keys.toSet()).forEach { holder.removeState(it) }
                        before.clear()
                        before.addAll(keys)
                    }
                    es.paco.cine.ui.ConFoco { holder.SaveableStateProvider(keys.last()) { when (val s = stack.last()) {
                        Screen.Home -> HomeScreen(vm, homeListState)
                        is Screen.MovieDetail -> MovieDetailScreen(vm, s.path)
                        is Screen.ShowDetail -> ShowDetailScreen(vm, s.key)
                        Screen.Search -> SearchScreen(vm)
                        is Screen.PhotoView -> es.paco.cine.ui.PhotoViewer(vm, s.index)
                        Screen.Settings -> SettingsScreen(vm)
                        is Screen.FixMatch -> FixMatchScreen(vm, s.isShow, s.id, s.query)
                        Screen.TorrentSearch -> es.paco.cine.ui.TorrentSearchScreen(vm)
                        Screen.Catalog -> es.paco.cine.ui.CatalogScreen(vm)
                        is Screen.CatalogDetail -> es.paco.cine.ui.CatalogDetailScreen(vm, s.item)
                        Screen.TorrentSources -> es.paco.cine.ui.TorrentSourcesScreen(vm)
                        is Screen.FolderPick -> FolderPickScreen(vm, s.role)
                    } } }
                    if (saverOn) {
                        es.paco.cine.ui.Screensaver(vm, cfg.screensaver) { cams, dur -> launchCams(cams, dur) }
                    }
                    es.paco.cine.ui.CalendarToast({ vm.config.value.calAlert }, playing = false)
                    val msg = status
                    if (msg != null) {
                        Text(
                            msg, color = Color.White, fontSize = 14.sp,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp)
                                .clip(RoundedCornerShape(8.dp)).background(Color(0xDD222228)).padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                        LaunchedEffect(msg, busy) {
                            if (!busy) {
                                delay(8000)
                                vm.clearStatus()
                            }
                        }
                    }
                }
            }
        }
    }
}
