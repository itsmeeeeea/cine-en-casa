package es.paco.cine.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import es.paco.cine.data.Playable
import es.paco.cine.data.Repository
import es.paco.cine.data.smbUrl
import es.paco.cine.ui.Accent
import es.paco.cine.ui.CineTheme
import es.paco.cine.ui.FocusBox
import es.paco.cine.ui.ProgressLine
import es.paco.cine.ui.TextDim
import es.paco.cine.ui.TvButton
import es.paco.cine.ui.formatTime
import kotlinx.coroutines.delay
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout

class PlayerActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_ITEMS = "items"
        private const val EXTRA_START = "start"
        private val SUB_SIZES = listOf("Pequeño" to 20, "Normal" to 16, "Grande" to 12, "Muy grande" to 9)

        fun start(ctx: Context, items: List<Playable>, startMs: Long) {
            val i = Intent(ctx, PlayerActivity::class.java)
                .putExtra(EXTRA_ITEMS, Json.encodeToString(items))
                .putExtra(EXTRA_START, startMs)
            ctx.startActivity(i)
        }
    }

    private lateinit var repo: Repository
    private lateinit var items: List<Playable>
    private lateinit var videoLayout: VLCVideoLayout
    private var libVlc: LibVLC? = null
    private var player: MediaPlayer? = null

    // UI state
    private var index by mutableIntStateOf(0)
    private var timeMs by mutableLongStateOf(0L)
    private var lengthMs by mutableLongStateOf(0L)
    private var playing by mutableStateOf(false)
    private var buffering by mutableStateOf(true)
    private var controlsVisible by mutableStateOf(true)
    private var menu by mutableStateOf<String?>(null) // "audio", "subs", "size"
    private var error by mutableStateOf<String?>(null)
    private var toast by mutableStateOf<String?>(null)
    private var lastInteraction by mutableLongStateOf(System.currentTimeMillis())

    private var pendingSeek = 0L
    private var lastSaved = 0L
    private val prefs by lazy { getSharedPreferences("player", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        repo = Repository.get(this)
        items = Json.decodeFromString(intent.getStringExtra(EXTRA_ITEMS) ?: "[]")
        pendingSeek = intent.getLongExtra(EXTRA_START, 0)
        if (items.isEmpty()) { finish(); return }

        val root = FrameLayout(this)
        root.setBackgroundColor(android.graphics.Color.BLACK)
        videoLayout = VLCVideoLayout(this)
        root.addView(videoLayout, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val compose = ComposeView(this).apply { setContent { CineTheme { Overlay() } } }
        root.addView(compose, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        if (pendingSeek > 0) toast = "Reanudando en ${formatTime(pendingSeek)}"
    }

    override fun onStart() {
        super.onStart()
        createPlayer()
        startItem(index, pendingSeek)
    }

    override fun onStop() {
        super.onStop()
        saveProgress(force = true)
        pendingSeek = player?.time?.takeIf { it > 0 } ?: pendingSeek
        releasePlayer()
    }

    private fun createPlayer() {
        val size = prefs.getInt("subSize", 16)
        val vlc = LibVLC(
            this,
            arrayListOf(
                "--audio-time-stretch",
                "--network-caching=3000",
                "--audio-language=spa,es,esp",
                "--freetype-rel-fontsize=$size",
                "--freetype-color=16777215",
                "--freetype-background-opacity=0",
                "--freetype-outline-thickness=4",
            ),
        )
        val p = MediaPlayer(vlc)
        p.attachViews(videoLayout, null, true, false)
        p.setEventListener { ev -> onPlayerEvent(ev) }
        libVlc = vlc
        player = p
    }

    private fun releasePlayer() {
        val p = player
        val vlc = libVlc
        player = null
        libVlc = null
        p?.setEventListener(null)
        p?.detachViews()
        // Parar libVLC con un disco de red puede tardar: se hace fuera del hilo principal para no bloquear la app.
        Thread {
            runCatching {
                p?.stop()
                p?.release()
                vlc?.release()
            }
        }.start()
    }

    private fun startItem(i: Int, startAt: Long) {
        val p = player ?: return
        val vlc = libVlc ?: return
        val cfg = repo.config.value
        val item = items[i]
        index = i
        error = null
        buffering = true
        timeMs = 0
        lengthMs = 0
        pendingSeek = startAt
        val media = Media(vlc, Uri.parse(smbUrl(cfg, item.path)))
        media.setHWDecoderEnabled(true, false)
        media.addOption(":network-caching=3000")
        if (cfg.user.isNotBlank()) {
            media.addOption(":smb-user=${cfg.user}")
            media.addOption(":smb-pwd=${cfg.password}")
        }
        for (sub in item.subtitles) {
            media.addSlave(IMedia.Slave(IMedia.Slave.Type.Subtitle, 4, smbUrl(cfg, sub)))
        }
        p.media = media
        media.release()
        p.play()
    }

    private fun onPlayerEvent(ev: MediaPlayer.Event) {
        val p = player ?: return
        when (ev.type) {
            MediaPlayer.Event.Playing -> {
                playing = true
                buffering = false
                if (pendingSeek > 0) {
                    p.time = pendingSeek
                    pendingSeek = 0
                }
            }
            MediaPlayer.Event.Paused -> { playing = false; saveProgress(force = true) }
            MediaPlayer.Event.Buffering -> buffering = ev.buffering < 100f
            MediaPlayer.Event.LengthChanged -> lengthMs = ev.lengthChanged
            MediaPlayer.Event.TimeChanged -> {
                timeMs = ev.timeChanged
                if (buffering && ev.timeChanged > 0) buffering = false
                saveProgress(force = false)
            }
            MediaPlayer.Event.EndReached -> {
                val len = if (lengthMs > 0) lengthMs else timeMs
                repo.updateProgress(items[index].path, len, len)
                if (index + 1 < items.size) {
                    toast = "Siguiente: ${items[index + 1].subtitle}"
                    startItem(index + 1, 0)
                } else finish()
            }
            MediaPlayer.Event.EncounteredError -> {
                buffering = false
                error = "No se puede reproducir este archivo. Comprueba que el disco sigue conectado al router."
                controlsVisible = true
            }
        }
    }

    private fun saveProgress(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastSaved < 10_000) return
        val p = player ?: return
        val len = if (lengthMs > 0) lengthMs else p.length
        val t = p.time
        if (len > 0 && t > 0) {
            repo.updateProgress(items[index].path, t, len)
            lastSaved = now
        }
    }

    private fun seekBy(deltaMs: Long) {
        val p = player ?: return
        val target = (p.time + deltaMs).coerceIn(0, if (lengthMs > 0) lengthMs - 2000 else Long.MAX_VALUE)
        p.time = target
        timeMs = target
        showControls()
    }

    private fun togglePause() {
        val p = player ?: return
        if (p.isPlaying) p.pause() else p.play()
        showControls()
    }

    private fun showControls() {
        controlsVisible = true
        lastInteraction = System.currentTimeMillis()
    }

    private fun restartWithNewSubSize(size: Int) {
        prefs.edit().putInt("subSize", size).apply()
        val pos = player?.time ?: 0
        saveProgress(force = true)
        releasePlayer()
        createPlayer()
        startItem(index, pos)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            menu != null -> menu = null
            controlsVisible && error == null && playing -> controlsVisible = false
            else -> {
                saveProgress(force = true)
                @Suppress("DEPRECATION")
                super.onBackPressed()
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        lastInteraction = System.currentTimeMillis()
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> { togglePause(); return true }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekBy(30_000); return true }
                KeyEvent.KEYCODE_MEDIA_REWIND -> { seekBy(-10_000); return true }
                KeyEvent.KEYCODE_MENU -> { showControls(); menu = if (menu == null) "subs" else null; return true }
            }
            if (!controlsVisible && menu == null) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> { seekBy(-10_000); return true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { seekBy(30_000); return true }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { togglePause(); return true }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { showControls(); return true }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // ---------------- UI ----------------

    @Composable
    private fun Overlay() {
        val item = items[index]
        val playFocus = remember { FocusRequester() }

        LaunchedEffect(controlsVisible, lastInteraction, menu, playing) {
            if (controlsVisible && menu == null && playing && error == null) {
                delay(5000)
                if (System.currentTimeMillis() - lastInteraction >= 4900) controlsVisible = false
            }
        }
        LaunchedEffect(toast) {
            if (toast != null) { delay(3500); toast = null }
        }

        Box(Modifier.fillMaxSize()) {
            if (buffering && error == null) {
                Text("Cargando…", color = Color.White, fontSize = 18.sp, modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(8.dp)).background(Color(0x99000000)).padding(16.dp))
            }
            toast?.let {
                Text(it, color = Color.White, fontSize = 15.sp, modifier = Modifier.align(Alignment.TopEnd).padding(24.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xCC000000)).padding(12.dp))
            }
            if (!controlsVisible && menu == null) {
                // Invisible focus target so the activity still receives keys.
                Box(Modifier.focusable())
            }
            if (controlsVisible || error != null) {
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xEE000000))))
                        .padding(start = 48.dp, end = 48.dp, top = 60.dp, bottom = 32.dp),
                ) {
                    Text(item.title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    if (item.subtitle.isNotBlank()) Text(item.subtitle, color = TextDim, fontSize = 15.sp)
                    error?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 16.sp, modifier = Modifier.padding(top = 8.dp)) }
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(formatTime(timeMs), color = Color.White, fontSize = 14.sp)
                        Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            ProgressLine(if (lengthMs > 0) timeMs.toFloat() / lengthMs else 0f)
                        }
                        Text(if (lengthMs > 0) "-" + formatTime(lengthMs - timeMs) else "--:--", color = Color.White, fontSize = 14.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvButton("« 10 s", { seekBy(-10_000) })
                        TvButton(if (playing) "Pausa" else "Reproducir", { togglePause() }, Modifier.focusRequester(playFocus), primary = true)
                        TvButton("30 s »", { seekBy(30_000) })
                        TvButton("Audio", { showControls(); menu = "audio" })
                        TvButton("Subtítulos", { showControls(); menu = "subs" })
                        TvButton("Tamaño subtítulos", { showControls(); menu = "size" })
                        if (index + 1 < items.size) TvButton("Siguiente episodio", {
                            saveProgress(force = true)
                            startItem(index + 1, 0)
                        })
                    }
                    Text("En reproducción: ◀ retrocede 10 s, ▶ avanza 30 s, OK pausa. Botón ☰: subtítulos.", color = Color(0xFF8A8A94), fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
                }
                LaunchedEffect(Unit) { runCatching { playFocus.requestFocus() } }
            }
            menu?.let { TrackMenu(it) }
        }
    }

    @Composable
    private fun TrackMenu(kind: String) {
        val p = player
        val options: List<Pair<String, () -> Unit>> = when (kind) {
            "audio" -> (p?.audioTracks ?: emptyArray()).filter { it.id >= 0 }.map { t ->
                (t.name + if (t.id == p?.audioTrack) "  ✓" else "") to { p?.audioTrack = t.id; menu = null }
            }
            "subs" -> (p?.spuTracks ?: emptyArray()).map { t ->
                val name = if (t.id < 0) "Sin subtítulos" else t.name
                (name + if (t.id == p?.spuTrack) "  ✓" else "") to { p?.spuTrack = t.id; menu = null }
            }.ifEmpty { listOf<Pair<String, () -> Unit>>("Este vídeo no tiene subtítulos" to { menu = null }) }
            else -> SUB_SIZES.map { (label, size) ->
                (label + if (prefs.getInt("subSize", 16) == size) "  ✓" else "") to { menu = null; restartWithNewSubSize(size) }
            }
        }
        val first = remember(kind) { FocusRequester() }
        Box(Modifier.fillMaxSize().background(Color(0x88000000))) {
            Column(
                Modifier.align(Alignment.CenterEnd).width(420.dp).padding(24.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Color(0xF01C1C22)).padding(16.dp),
            ) {
                Text(
                    when (kind) { "audio" -> "Audio"; "subs" -> "Subtítulos"; else -> "Tamaño de subtítulos" },
                    color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 10.dp),
                )
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(4.dp)) {
                    itemsIndexed(options) { i, (label, action) ->
                        FocusBox(onClick = action, focusedScale = 1.03f, modifier = Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier)) { f ->
                            Text(
                                label, color = if (f) Color.Black else Color.White, fontSize = 16.sp,
                                modifier = Modifier.fillMaxWidth().background(if (f) Color.White else Color(0x22FFFFFF)).padding(12.dp),
                            )
                        }
                    }
                }
            }
        }
        LaunchedEffect(kind) { delay(50); runCatching { first.requestFocus() } }
    }
}
