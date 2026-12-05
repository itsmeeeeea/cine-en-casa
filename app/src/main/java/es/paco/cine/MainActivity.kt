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
import es.paco.cine.ui.HomeScreen
import es.paco.cine.ui.MovieDetailScreen
import es.paco.cine.ui.Screen
import es.paco.cine.ui.SearchScreen
import es.paco.cine.ui.SettingsScreen
import es.paco.cine.ui.ShowDetailScreen
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CineTheme {
                val stack by vm.stack.collectAsState()
                val status by vm.status.collectAsState()
                val busy by vm.busy.collectAsState()
                val homeListState = rememberLazyListState()
                val tab by vm.tab.collectAsState()
                BackHandler(enabled = stack.size > 1) { vm.back() }
                BackHandler(enabled = stack.size == 1 && tab != AppViewModel.Tab.MiTv) { vm.tab.value = AppViewModel.Tab.MiTv }
                Box(
                    Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { e ->
                        // Atrás siempre vuelve a la pantalla anterior, aunque un campo de texto tenga el foco.
                        if (e.key == Key.Back && stack.size > 1) {
                            if (e.type == KeyEventType.KeyUp) vm.back()
                            true
                        } else false
                    },
                ) {
                    when (val s = stack.last()) {
                        Screen.Home -> HomeScreen(vm, homeListState)
                        is Screen.MovieDetail -> MovieDetailScreen(vm, s.path)
                        is Screen.ShowDetail -> ShowDetailScreen(vm, s.key)
                        Screen.Search -> SearchScreen(vm)
                        is Screen.PhotoView -> es.paco.cine.ui.PhotoViewer(vm, s.index)
                        Screen.Settings -> SettingsScreen(vm)
                        is Screen.FixMatch -> FixMatchScreen(vm, s.isShow, s.id, s.query)
                    }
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
