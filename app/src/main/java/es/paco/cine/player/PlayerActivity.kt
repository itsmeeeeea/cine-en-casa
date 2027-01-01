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
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.focus.onFocusChanged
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
import es.paco.cine.ui.formatTime
import es.paco.cine.ui.pedir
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
        private const val EXTRA_LIVE = "live"
        private const val EXTRA_SAVER = "saver"
        private val SUB_SIZES = listOf("Pequeño" to 20, "Normal" to 16, "Grande" to 12, "Muy grande" to 9)

        fun start(ctx: Context, items: List<Playable>, startMs: Long) {
            val i = Intent(ctx, PlayerActivity::class.java)
                .putExtra(EXTRA_ITEMS, Json.encodeToString(items))
                .putExtra(EXTRA_START, startMs)
            ctx.startActivity(i)
        }

        /** Directo (TV o cámaras): sin avanzar ni guardar progreso; ▲▼ cambia de canal. */
        fun startLive(ctx: Context, items: List<Playable>, index: Int) {
            val i = Intent(ctx, PlayerActivity::class.java)
                .putExtra(EXTRA_ITEMS, Json.encodeToString(items))
                .putExtra(EXTRA_LIVE, index)
            ctx.startActivity(i)
        }

        /** Salvapantallas de cámaras: cualquier botón lo cierra; si autoCloseMs > 0, se cierra solo. */
        fun startSaver(ctx: Context, items: List<Playable>, autoCloseMs: Long) {
            val i = Intent(ctx, PlayerActivity::class.java)
                .putExtra(EXTRA_ITEMS, Json.encodeToString(items))
                .putExtra(EXTRA_LIVE, 0)
                .putExtra(EXTRA_SAVER, autoCloseMs)
            ctx.startActivity(i)
        }
    }

    private lateinit var repo: Repository
    private lateinit var items: List<Playable>
    private lateinit var videoLayout: VLCVideoLayout
    private var libVlc: LibVLC? = null
    private var player: MediaPlayer? = null
    /**
     * Cambiar o parar un vídeo espera a que se cierre el anterior, y si su canal o el disco no responde tarda:
     * se hace en este hilo, uno por reproductor, para que el mando siga funcionando.
     */
    private var cola: java.util.concurrent.ExecutorService? = null
    @Volatile private var turno = 0
    /** Aún manda el vídeo anterior: lo que diga (tiempo, final, errores) no cuenta, y preguntarle haría esperar. */
    private var cambiando = false
    /** Reproductor de la Radio (Media3) para poder dibujar las ondas con su sonido. */
    private var radio: RadioEngine? = null
    private var radioActive by mutableStateOf(false)
    /** Emisoras que Media3 no abre: suenan con libVLC (sin ondas). */
    private val radioFailed = mutableSetOf<String>()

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

    private var live = false
    private var saver = -1L
    private val saverHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pendingSeek = 0L
    /** Los vídeos empiezan sin subtítulos; solo se ven si se han puesto a mano en este vídeo. */
    private var subsOn = false
    /** Pista elegida en el menú (id y nombre), para recuperarla si hay que reabrir el mismo vídeo. */
    private var subTrack: Pair<Int, String>? = null
    /** Subtítulo bajado de OpenSubtitles para este vídeo. */
    private var subFile: java.io.File? = null
    private var lastSaved = 0L

    // Saltos: las pulsaciones se suman en seekTarget y el vídeo salta una sola vez, al dejar de pulsar.
    private var seekTarget by mutableStateOf<Long?>(null)
    /** Barra de tiempo que se ve al saltar con los controles ocultos. */
    private var seekOverlay by mutableStateOf(false)
    /** El foco está en la barra de tiempo: ◀ ▶ mueven el vídeo. */
    private var barFocused by mutableStateOf(false)
    /** El vídeo ya ha arrancado y admite saltos. */
    private var started = false
    /** Tras saltar, VLC avisa un momento con el tiempo antiguo: se ignora hasta que llega al nuevo. */
    private var settling: Long? = null
    private var settlingUntil = 0L
    private var lastHoldStep = 0L
    private val seekHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val commitSeek = Runnable { commitSeek() }
    private val hideSeekOverlay = Runnable { seekOverlay = false }
    private val prefs by lazy { getSharedPreferences("player", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        repo = Repository.get(this)
        audioDelayMs = repo.config.value.audioDelayMs
        favs = repo.config.value.favChannels
        items = Json.decodeFromString(intent.getStringExtra(EXTRA_ITEMS) ?: "[]")
        pendingSeek = intent.getLongExtra(EXTRA_START, 0)
        if (items.isEmpty()) { finish(); return }
        val liveIndex = intent.getIntExtra(EXTRA_LIVE, -1)
        if (liveIndex >= 0) {
            live = true
            index = liveIndex.coerceIn(0, items.size - 1)
            controlsVisible = false
            toast = items[index].title
        }
        saver = intent.getLongExtra(EXTRA_SAVER, -1L)
        if (saver >= 0) {
            toast = null
            // Salvapantallas: varias cámaras se van turnando cada 20 s.
            val rotate = object : Runnable {
                override fun run() {
                    if (items.size > 1) switchChannel(1)
                    saverHandler.postDelayed(this, 20_000)
                }
            }
            saverHandler.postDelayed(rotate, 20_000)
            if (saver > 0) saverHandler.postDelayed({ finish() }, saver)
        }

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
        if (items.any { it.path.startsWith("radio:") }) {
            radio = RadioEngine(
                this,
                onState = { isPlaying, isBuffering -> if (radioActive) { playing = isPlaying; buffering = isBuffering && !isPlaying } },
                onError = {
                    if (radioActive) {
                        radioFailed += items[index].path
                        startItem(index, 0)
                    }
                },
            )
        }
        startItem(index, pendingSeek, keepSubs = true)
    }

    override fun onStop() {
        super.onStop()
        commitSeek()
        saveProgress(force = true)
        pendingSeek = currentPosition()
        es.paco.cine.data.TorrentManager.current?.stopPlaying()
        releasePlayer()
        radio?.release()
        radio = null
        radioActive = false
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
        p.videoScale = MediaPlayer.ScaleType.SURFACE_BEST_FIT
        p.setEventListener { ev -> onPlayerEvent(ev) }
        libVlc = vlc
        player = p
        cola = java.util.concurrent.Executors.newSingleThreadExecutor()
    }

    private fun releasePlayer() {
        val p = player
        val vlc = libVlc
        val hilo = cola
        player = null
        libVlc = null
        cola = null
        turno++
        p?.setEventListener(null)
        p?.detachViews()
        // Parar libVLC con un disco de red puede tardar: se hace fuera del hilo principal para no bloquear la app.
        hilo?.execute {
            runCatching {
                p?.stop()
                p?.release()
                vlc?.release()
            }
        }
        hilo?.shutdown()
    }

    /** [keepSubs]: se reabre el mismo vídeo, así que se respetan los subtítulos que tenía puestos. */
    private fun startItem(i: Int, startAt: Long, keepSubs: Boolean = false) {
        val p = player ?: return
        val vlc = libVlc ?: return
        val hilo = cola ?: return
        val mio = ++turno
        cambiando = true
        val cfg = repo.config.value
        val item = items[i]
        index = i
        error = null
        buffering = true
        cancelSeek()
        seekOverlay = false
        started = false
        settling = null
        timeMs = startAt
        lengthMs = 0
        pendingSeek = startAt
        if (!keepSubs) {
            subsOn = false
            subTrack = null
            subFile = null
        }
        val engine = radio
        if (engine != null && item.path.startsWith("radio:") && item.url != null && item.path !in radioFailed) {
            if (radioActive.not()) hilo.execute { runCatching { p.stop() } }
            radioActive = true
            engine.play(item.url, item.referer)
            return
        }
        if (radioActive) { engine?.stop(); radioActive = false }
        val media = Media(vlc, Uri.parse(item.url ?: es.paco.cine.data.mediaUrl(cfg, item.path)))
        media.setHWDecoderEnabled(true, false)
        if (item.homeVideo) {
            // Vídeos de móvil: suelen llevar la rotación en los metadatos. Sin "direct rendering"
            // VLC puede girarlos y calcular bien el tamaño, así no se deforman.
            media.addOption(":no-mediacodec-dr")
            media.addOption(":no-omxil-dr")
        }
        media.addOption(if (live) ":network-caching=1500" else ":network-caching=3000")
        item.referer?.let { media.addOption(":http-referrer=$it") }
        if (item.url != null && item.url.startsWith("rtsp")) {
            media.addOption(":rtsp-tcp")
            // Algunas cámaras solo aceptan el usuario y la contraseña por estas opciones.
            val info = Uri.parse(item.url).encodedUserInfo
            if (info != null) {
                media.addOption(":rtsp-user=" + Uri.decode(info.substringBefore(':')))
                media.addOption(":rtsp-pwd=" + Uri.decode(info.substringAfter(':', "")))
            }
        }
        if (item.url == null && !es.paco.cine.data.Drive.isDrive(item.path) && !es.paco.cine.data.TorrentManager.isTorrent(item.path) && cfg.user.isNotBlank()) {
            media.addOption(":smb-user=${cfg.user}")
            media.addOption(":smb-pwd=${cfg.password}")
        }
        for (sub in item.subtitles) {
            media.addSlave(IMedia.Slave(IMedia.Slave.Type.Subtitle, 4, es.paco.cine.data.mediaUrl(cfg, sub)))
        }
        val sub = subFile
        val subOn = subsOn
        hilo.execute {
            // Si ya se ha pedido otro (pasando canales deprisa), este no llega a abrirse.
            if (turno == mio) runCatching { p.media = media }
            media.release()
            // Detrás de los últimos avisos del vídeo anterior y delante de los del nuevo.
            runOnUiThread { if (turno == mio) cambiando = false }
            if (turno == mio) runCatching {
                p.play()
                sub?.let { p.addSlave(IMedia.Slave.Type.Subtitle, Uri.fromFile(it), subOn) }
            }
        }
    }

    /**
     * VLC pone por su cuenta algunos subtítulos (los marcados como predeterminados o los .srt que
     * acompañan al vídeo): se quitan, salvo que se hayan elegido a mano.
     */
    private fun applySubtitles() {
        val p = player ?: return
        if (!subsOn) {
            if (p.spuTrack >= 0) p.spuTrack = -1
            return
        }
        val (id, name) = subTrack ?: return
        val tracks = p.spuTracks ?: return
        val pick = tracks.firstOrNull { it.id == id && it.name == name } ?: tracks.firstOrNull { it.name == name } ?: return
        if (p.spuTrack != pick.id) p.spuTrack = pick.id
    }

    /** Busca y añade un subtítulo de OpenSubtitles en segundo plano. */
    private fun fetchSubtitle(item: Playable, lang: String) {
        val cfg = repo.config.value
        val subs = es.paco.cine.data.Subtitles(cacheDir, cfg.osUser, cfg.osPass)
        if (!subs.enabled) { toast = "Falta la clave de OpenSubtitles"; return }
        val name = es.paco.cine.data.Subtitles.names[lang] ?: lang
        toast = "Buscando subtítulos en $name…"
        Thread {
            val f = runCatching { subs.fetch(item, lang) }.getOrNull()
            runOnUiThread {
                if (items.getOrNull(index)?.path != item.path) return@runOnUiThread
                if (f != null) {
                    subsOn = true
                    subTrack = null
                    subFile = f
                    player?.addSlave(IMedia.Slave.Type.Subtitle, Uri.fromFile(f), true)
                    toast = "Subtítulos en $name"
                } else {
                    toast = "No he encontrado subtítulos en $name"
                }
            }
        }.start()
    }

    private fun onPlayerEvent(ev: MediaPlayer.Event) {
        val p = player ?: return
        if (cambiando) return
        when (ev.type) {
            MediaPlayer.Event.Playing -> {
                playing = true
                buffering = false
                started = true
                if (pendingSeek > 0 && !live) {
                    jumpTo(pendingSeek)
                    pendingSeek = 0
                }
                p.setAudioDelay(audioDelayMs * 1000)
                applySubtitles()
            }
            MediaPlayer.Event.ESAdded, MediaPlayer.Event.ESSelected -> if (ev.esChangedType == IMedia.Track.Type.Text) applySubtitles()
            MediaPlayer.Event.Paused -> { playing = false; saveProgress(force = true) }
            MediaPlayer.Event.Buffering -> buffering = ev.buffering < 100f
            MediaPlayer.Event.LengthChanged -> lengthMs = ev.lengthChanged
            MediaPlayer.Event.TimeChanged -> {
                val goal = settling
                if (goal == null || kotlin.math.abs(ev.timeChanged - goal) < 8_000 || android.os.SystemClock.uptimeMillis() > settlingUntil) {
                    settling = null
                    timeMs = ev.timeChanged
                }
                if (buffering && ev.timeChanged > 0) buffering = false
                saveProgress(force = false)
            }
            MediaPlayer.Event.EndReached -> if (live) {
                error = "La emisión se ha cortado. Pulsa ▲ o ▼ para cambiar de canal."
                controlsVisible = false
            } else {
                val len = if (lengthMs > 0) lengthMs else timeMs
                repo.updateProgress(items[index].path, len, len)
                if (index + 1 < items.size) {
                    toast = "Siguiente: ${items[index + 1].subtitle}"
                    startItem(index + 1, 0)
                } else finish()
            }
            MediaPlayer.Event.EncounteredError -> {
                val item = items[index]
                val url = item.url
                // Cámara: probar la calidad baja (stream2) antes de dar error.
                if (url != null && url.startsWith("rtsp") && url.endsWith("/stream1")) {
                    items = items.toMutableList().also { it[index] = item.copy(url = url.removeSuffix("/stream1") + "/stream2") }
                    startItem(index, 0)
                    return
                }
                buffering = false
                // En directo, los controles ocultos dejan que ▲ ▼ abran la lista de canales, como dice el aviso.
                controlsVisible = !live
                if (url != null && url.startsWith("rtsp")) {
                    error = "Comprobando la cámara…"
                    val host = Uri.parse(url).host
                    Thread {
                        val reachable = runCatching {
                            java.net.Socket().use { it.connect(java.net.InetSocketAddress(host, 554), 2500) }
                            true
                        }.getOrDefault(false)
                        runOnUiThread {
                            error = if (!reachable) "La cámara $host no responde. Comprueba que está encendida y en la misma wifi."
                            else "La cámara $host rechaza la conexión. Revisa el usuario y la contraseña de la \"Cuenta de la cámara\" en la app Tapo y activa \"Compatibilidad con terceros\" si aparece."
                        }
                    }.start()
                } else {
                    error = if (live) "No se puede ver \"${item.title}\" ahora mismo. Pulsa ▲ o ▼ para cambiar."
                    else if (es.paco.cine.data.TorrentManager.isTorrent(item.path)) es.paco.cine.data.TorrentManager.current?.lastError ?: "No se puede reproducir este vídeo del torrent."
                    else "No se puede reproducir este archivo. Comprueba que el disco sigue conectado al router."
                }
            }
        }
    }

    private fun saveProgress(force: Boolean) {
        if (live || cambiando) return
        val now = System.currentTimeMillis()
        if (!force && now - lastSaved < 10_000) return
        val p = player ?: return
        val len = if (lengthMs > 0) lengthMs else p.length
        val t = if (settling != null) currentPosition() else p.time
        if (len > 0 && t > 0) {
            repo.updateProgress(items[index].path, t, len)
            lastSaved = now
        }
    }

    /** Dónde está el vídeo, contando un salto que VLC aún no ha terminado. */
    private fun currentPosition(): Long = when {
        !started -> pendingSeek
        settling != null -> settling ?: timeMs
        else -> player?.time?.takeIf { it > 0 } ?: timeMs
    }

    /** Suma un salto. El vídeo se mueve cuando pasa un momento sin pulsar. */
    private fun seekBy(deltaMs: Long) {
        if (live || player == null) return
        seekTo(Seek.target(seekTarget ?: timeMs, deltaMs, lengthMs), delayMs = 600)
    }

    private fun seekTo(ms: Long, delayMs: Long) {
        seekTarget = ms
        lastInteraction = System.currentTimeMillis()
        if (!controlsVisible) seekOverlay = true
        seekHandler.removeCallbacks(hideSeekOverlay)
        seekHandler.removeCallbacks(commitSeek)
        seekHandler.postDelayed(commitSeek, delayMs)
    }

    private fun commitSeek() {
        val target = seekTarget ?: return
        cancelSeek()
        timeMs = target
        if (started) jumpTo(target) else pendingSeek = target
        if (seekOverlay) seekHandler.postDelayed(hideSeekOverlay, 1500)
    }

    private fun jumpTo(ms: Long) {
        settling = ms
        settlingUntil = android.os.SystemClock.uptimeMillis() + 8_000
        timeMs = ms
        player?.time = ms
    }

    private fun cancelSeek() {
        seekHandler.removeCallbacks(commitSeek)
        seekTarget = null
    }

    /** ◀ ▶ del mando: una pulsación es un salto corto; al mantener, los pasos crecen. */
    private fun seekKey(event: KeyEvent, forward: Boolean) {
        if (event.repeatCount > 0 && event.eventTime - lastHoldStep < Seek.HOLD_INTERVAL_MS) return
        lastHoldStep = event.eventTime
        seekBy(Seek.holdStep(forward, event.eventTime - event.downTime))
    }

    private fun togglePause() {
        if (radioActive) { radio?.toggle(); showControls(); return }
        val p = player ?: return
        if (cambiando) { showControls(); return }
        if (p.isPlaying) p.pause() else p.play()
        showControls()
    }

    private var audioDelayMs by mutableLongStateOf(0L)

    private fun changeAudioDelay(deltaMs: Long) {
        audioDelayMs = (audioDelayMs + deltaMs).coerceIn(-3000, 3000)
        if (!cambiando) player?.setAudioDelay(audioDelayMs * 1000)
        repo.saveConfig(repo.config.value.copy(audioDelayMs = audioDelayMs))
        lastInteraction = System.currentTimeMillis()
    }

    private var favs by mutableStateOf(emptyList<String>())

    private fun toggleFavorite(name: String) {
        val c = repo.config.value
        val list = if (name in c.favChannels) c.favChannels - name else c.favChannels + name
        repo.saveConfig(c.copy(favChannels = list))
        favs = list
        toast = if (name in list) "$name añadido a favoritos" else "$name quitado de favoritos"
    }

    private fun switchChannel(delta: Int) {
        if (items.size < 2) return
        val next = (index + delta + items.size) % items.size
        toast = items[next].title
        startItem(next, 0)
    }

    private fun showControls() {
        controlsVisible = true
        lastInteraction = System.currentTimeMillis()
    }

    private fun restartWithNewSubSize(size: Int) {
        prefs.edit().putInt("subSize", size).apply()
        commitSeek()
        val pos = currentPosition()
        saveProgress(force = true)
        releasePlayer()
        createPlayer()
        startItem(index, pos, keepSubs = true)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            menu != null -> menu = null
            // Atrás antes de que el vídeo salte: se queda donde estaba.
            seekTarget != null -> { cancelSeek(); seekOverlay = false }
            controlsVisible && error == null && playing -> controlsVisible = false
            else -> {
                saveProgress(force = true)
                @Suppress("DEPRECATION")
                super.onBackPressed()
            }
        }
    }

    override fun onDestroy() {
        saverHandler.removeCallbacksAndMessages(null)
        seekHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        lastInteraction = System.currentTimeMillis()
        if (saver >= 0) {
            if (event.action == KeyEvent.ACTION_UP) finish()
            return true
        }
        // Lo que se atiende al pulsar se gasta también al soltar: si no, soltar OK pulsaría el botón que acaba de salir.
        if (event.action == KeyEvent.ACTION_UP && gastadas.remove(event.keyCode)) return true
        if (event.action == KeyEvent.ACTION_DOWN) {
            val ok = event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER
            if (ok && event.repeatCount > 0 && event.keyCode in gastadas) return true
            if (atajo(event)) { gastadas += event.keyCode; return true }
            gastadas -= event.keyCode
        }
        return super.dispatchKeyEvent(event)
    }

    private val gastadas = HashSet<Int>()

    /** Teclas con un uso propio en el reproductor. Devuelve false si son para los botones de la pantalla. */
    private fun atajo(event: KeyEvent): Boolean {
        when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> { togglePause(); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekKey(event, forward = true); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { seekKey(event, forward = false); return true }
            KeyEvent.KEYCODE_MENU -> { showControls(); menu = if (menu == null) "subs" else null; return true }
        }
        if (menu == "sync") {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { changeAudioDelay(-50); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { changeAudioDelay(50); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { menu = null; return true }
            }
        }
        if (live && error != null && menu == null && (event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN)) { menu = "channels"; return true }
        if (live && !controlsVisible && menu == null) {
            when (event.keyCode) {
                // Botones de canal del mando: cambian directamente.
                KeyEvent.KEYCODE_CHANNEL_UP -> { switchChannel(-1); return true }
                KeyEvent.KEYCODE_CHANNEL_DOWN -> { switchChannel(1); return true }
                // Flechas: abren la lista de canales; se cambia al pulsar OK sobre uno.
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { menu = "channels"; return true }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { showControls(); return true }
            }
        }
        if (!live && menu == null && (!controlsVisible || barFocused)) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { seekKey(event, forward = false); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { seekKey(event, forward = true); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (event.repeatCount == 0) { if (seekTarget != null) commitSeek() else togglePause() }
                    return true
                }
            }
        }
        if (!controlsVisible && menu == null) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { showControls(); return true }
            }
        }
        return false
    }

    // ---------------- UI ----------------

    @Composable
    private fun RadioVisual(item: Playable) {
        val engine = radio
        RadioScreen(item, repo.config.value, bands = { if (radioActive) engine?.bandsNow() else null })
    }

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
            if (toast != null) { delay(3000); toast = null }
        }

        Box(Modifier.fillMaxSize()) {
            if (item.path.startsWith("radio:")) RadioVisual(item)
            if (saver < 0 && !item.path.startsWith("radio:")) es.paco.cine.ui.ChannelBug(repo.config.value.bug)
            es.paco.cine.ui.CalendarToast({ repo.config.value.calAlert }, playing = saver < 0 && !item.path.startsWith("radio:"))
            if (buffering && error == null) {
                val live = es.paco.cine.data.TorrentManager.current?.takeIf { es.paco.cine.data.TorrentManager.isTorrent(item.path) }?.live?.collectAsState()?.value?.get(item.path)
                Text(if (live != null) "Descargando… ${live.text}" else "Cargando…", color = Color.White, fontSize = 16.sp, modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(8.dp)).background(Color(0x99000000)).padding(14.dp))
            }
            toast?.let {
                Text(it, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.TopStart).padding(28.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xCC000000)).padding(horizontal = 14.dp, vertical = 10.dp))
            }
            if (!controlsVisible && menu == null) {
                Box(Modifier.focusable())
            }
            if (live && error != null && !controlsVisible) {
                Text(error!!, color = Color(0xFFFF8A80), fontSize = 16.sp, modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(8.dp)).background(Color(0xCC000000)).padding(16.dp))
            }
            if (seekOverlay && !controlsVisible && menu == null && error == null) {
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                        .padding(start = 48.dp, end = 48.dp, top = 56.dp, bottom = 32.dp),
                ) { TimeBar(focusable = false) }
            }
            // Con un panel abierto no se pintan: el mando no puede irse a los botones de detrás, y al cerrarlo recuperan el foco.
            if (menu == null && (controlsVisible || (!live && error != null))) {
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                        .padding(start = 48.dp, end = 48.dp, top = 56.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(item.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        if (item.subtitle.isNotBlank()) Text(item.subtitle, color = TextDim, fontSize = 14.sp)
                        if (live) Text("EN DIRECTO", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(Accent).padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                    error?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 14.sp) }
                    if (!live) {
                        TimeBar(focusable = true)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (live) {
                                IconCircle(PlayerIcon.Previous, "Canal anterior", { switchChannel(-1) })
                                IconCircle(if (playing) PlayerIcon.Pause else PlayerIcon.Play, "Pausa", { togglePause() }, Modifier.focusRequester(playFocus), big = true)
                                IconCircle(PlayerIcon.Next, "Canal siguiente", { switchChannel(1) })
                            } else {
                                IconCircle(PlayerIcon.Rewind, "Retroceder 10 segundos", { seekBy(-Seek.BACK_MS) })
                                IconCircle(if (playing) PlayerIcon.Pause else PlayerIcon.Play, "Pausa", { togglePause() }, Modifier.focusRequester(playFocus), big = true)
                                IconCircle(PlayerIcon.Forward, "Avanzar 30 segundos", { seekBy(Seek.FORWARD_MS) })
                                if (index + 1 < items.size) IconCircle(PlayerIcon.Next, "Siguiente episodio", {
                                    saveProgress(force = true)
                                    startItem(index + 1, 0)
                                })
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (live && items[index].path.startsWith("tv:")) {
                                val fav = items[index].title in favs
                                SmallPill(if (fav) "★ Favorito" else "☆ Favorito") { showControls(); toggleFavorite(items[index].title) }
                                SmallPill("Canales") { showControls(); menu = "channels" }
                            }
                            if (!live) SmallPill("Saltar") { showControls(); menu = "jump" }
                            SmallPill("Audio") { showControls(); menu = "audio" }
                            SmallPill("Subtítulos") { showControls(); menu = "subs" }
                            SmallPill("Sincronizar") { showControls(); menu = "sync" }
                        }
                    }
                }
                // También cuando desaparece «Siguiente episodio», que podía tener el foco.
                LaunchedEffect(live || index + 1 < items.size) { playFocus.pedir() }
            }
            when (val m = menu) {
                null -> {}
                "sync" -> SyncPanel()
                "jump" -> JumpPanel()
                "channels" -> ChannelMenu()
                else -> TrackMenu(m)
            }
        }
    }

    /** Tiempo, barra y lo que falta. Mientras se salta, enseña el punto de destino. */
    @Composable
    private fun TimeBar(focusable: Boolean) {
        val target = seekTarget
        val shown = target ?: timeMs
        val fraction = if (lengthMs > 0) (shown.toFloat() / lengthMs).coerceIn(0f, 1f) else 0f
        val active = barFocused || !focusable
        if (focusable) DisposableEffect(Unit) { onDispose { barFocused = false } }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (target != null) {
                val diff = target - timeMs
                Text(
                    "${formatTime(target)}   ${if (diff < 0) "−" else "+"}${formatTime(kotlin.math.abs(diff))}",
                    color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(formatTime(shown), color = Color.White, fontSize = 13.sp)
                Box(
                    Modifier.weight(1f).padding(horizontal = 12.dp).height(22.dp)
                        .then(if (focusable) Modifier.onFocusChanged { barFocused = it.isFocused }.focusable() else Modifier)
                        .semantics { contentDescription = "Barra de tiempo" },
                    contentAlignment = Alignment.Center,
                ) {
                    ProgressLine(fraction)
                    if (active) Canvas(Modifier.fillMaxSize()) {
                        drawCircle(Color.White, radius = size.height * 0.36f, center = Offset(size.width * fraction, size.height / 2))
                    }
                }
                Text(if (lengthMs > 0) "-" + formatTime((lengthMs - shown).coerceAtLeast(0)) else "--:--", color = Color.White, fontSize = 13.sp)
            }
        }
    }

    /** Saltos de 1, 5 y 10 minutos y teclado para ir a un minuto concreto. */
    @Composable
    private fun JumpPanel() {
        val first = remember { FocusRequester() }
        var typed by remember { mutableStateOf("") }
        val ms = Seek.minuteToMs(typed, lengthMs)
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.align(Alignment.TopEnd).padding(24.dp).width(320.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Color(0xF0141418)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Saltar", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(formatTime(seekTarget ?: timeMs) + if (lengthMs > 0) " de ${formatTime(lengthMs)}" else "", color = TextDim, fontSize = 13.sp)
                for (sign in listOf(1, -1)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (min in listOf(1, 5, 10)) {
                            PanelKey(
                                (if (sign > 0) "+" else "−") + "$min min",
                                if (sign > 0 && min == 1) Modifier.weight(1f).focusRequester(first) else Modifier.weight(1f),
                            ) { seekBy(sign * min * 60_000L) }
                        }
                    }
                }
                Text("Ir al minuto", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                Text(
                    when {
                        typed.isEmpty() -> "Escribe el minuto y pulsa Ir"
                        ms == null -> "$typed: el vídeo dura ${formatTime(lengthMs)}"
                        else -> "$typed  →  ${formatTime(ms)}"
                    },
                    color = if (typed.isNotEmpty() && ms == null) Color(0xFFFF8A80) else TextDim, fontSize = 14.sp,
                )
                for (row in listOf("123", "456", "789", "<0>")) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (key in row) {
                            val label = when (key) { '<' -> "Borrar"; '>' -> "Ir"; else -> key.toString() }
                            PanelKey(label, Modifier.weight(1f)) {
                                when (key) {
                                    '<' -> typed = typed.dropLast(1)
                                    '>' -> if (ms != null) {
                                        menu = null
                                        controlsVisible = false
                                        seekTo(ms, delayMs = 0)
                                    }
                                    else -> if (typed.length < 3) typed = (typed + key).trimStart('0').ifEmpty { "0" }
                                }
                            }
                        }
                    }
                }
            }
        }
        LaunchedEffect(Unit) { first.pedir() }
    }

    @Composable
    private fun PanelKey(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
        FocusBox(onClick = onClick, focusedScale = 1.03f, modifier = modifier) { f ->
            Text(
                text, color = if (f) Color.Black else Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.fillMaxWidth().background(if (f) Color.White else Color(0x22FFFFFF)).padding(vertical = 9.dp),
            )
        }
    }

    @Composable
    private fun SmallPill(text: String, onClick: () -> Unit) {
        FocusBox(onClick = onClick, shape = RoundedCornerShape(50), focusedScale = 1.06f) { f ->
            Text(
                text, color = if (f) Color.Black else Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                modifier = Modifier.background(if (f) Color.White else Color(0x29FFFFFF)).padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }

    /** Lista de canales: se recorre con ▲ ▼ y se cambia con OK. */
    @Composable
    private fun ChannelMenu() {
        val listState = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = (index - 3).coerceAtLeast(0))
        val current = remember { FocusRequester() }
        Box(Modifier.fillMaxSize().background(Color(0x66000000))) {
            Column(
                Modifier.align(Alignment.CenterStart).width(340.dp).fillMaxHeight().background(Color(0xF0141418)).padding(14.dp),
            ) {
                Text("Canales", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
                Text("▲ ▼ para moverte, OK para cambiar", color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
                LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(4.dp)) {
                    itemsIndexed(items) { i, it ->
                        FocusBox(
                            onClick = { menu = null; if (i != index) { toast = it.title; startItem(i, 0) } },
                            focusedScale = 1.02f,
                            modifier = Modifier.fillMaxWidth().then(if (i == index) Modifier.focusRequester(current) else Modifier),
                        ) { f ->
                            Row(
                                Modifier.fillMaxWidth().background(if (f) Color.White else if (i == index) Color(0x334FC3F7) else Color(0x14FFFFFF)).padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("${i + 1}", color = if (f) Color.Black else TextDim, fontSize = 13.sp, modifier = Modifier.width(28.dp))
                                Text((if (it.title in favs) "★ " else "") + it.title, color = if (f) Color.Black else Color.White, fontSize = 15.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
        LaunchedEffect(Unit) { current.pedir() }
    }

    @Composable
    private fun SyncPanel() {
        val focus = remember { FocusRequester() }
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.align(Alignment.TopEnd).padding(24.dp).width(320.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Color(0xF0141418)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Sincronizar audio", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                FocusBox(onClick = { menu = null }, focusedScale = 1f, modifier = Modifier.fillMaxWidth().focusRequester(focus)) { _ ->
                    Row(
                        Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("◀", color = Color.Black, fontSize = 16.sp)
                        Text(
                            when {
                                audioDelayMs == 0L -> "Sin ajuste"
                                audioDelayMs > 0 -> "Audio +$audioDelayMs ms"
                                else -> "Audio $audioDelayMs ms"
                            },
                            color = Color.Black, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        )
                        Text("▶", color = Color.Black, fontSize = 16.sp)
                    }
                }
                Text("◀ adelanta el sonido, ▶ lo retrasa (de 50 en 50 ms). Se guarda para todos los vídeos. OK para cerrar.", color = TextDim, fontSize = 12.sp)
            }
        }
        LaunchedEffect(Unit) { focus.pedir() }
    }

    @Composable
    private fun TrackMenu(kind: String) {
        val p = player.takeUnless { cambiando }
        val options: List<Pair<String, () -> Unit>> = when (kind) {
            "audio" -> (p?.audioTracks ?: emptyArray()).filter { it.id >= 0 }.map { t ->
                (t.name + if (t.id == p?.audioTrack) "  ✓" else "") to { p?.audioTrack = t.id; menu = null }
            }.ifEmpty { listOf<Pair<String, () -> Unit>>("Una sola pista de audio" to { menu = null }) }
            else -> (p?.spuTracks ?: emptyArray()).map { t ->
                val name = if (t.id < 0) "Sin subtítulos" else t.name
                (name + if (t.id == p?.spuTrack) "  ✓" else "") to {
                    subsOn = t.id >= 0
                    subTrack = if (t.id >= 0) t.id to t.name else null
                    p?.spuTrack = t.id
                    menu = null
                }
            }.ifEmpty { listOf<Pair<String, () -> Unit>>("Este vídeo no tiene subtítulos" to { menu = null }) } +
                (if (live) emptyList() else repo.config.value.subLangs.map { lang ->
                    "Buscar en ${es.paco.cine.data.Subtitles.names[lang] ?: lang}" to {
                        menu = null
                        items.getOrNull(index)?.let { fetchSubtitle(it, lang) }
                        Unit
                    }
                }) +
                SUB_SIZES.map { (label, size) ->
                    ("Tamaño: $label" + if (prefs.getInt("subSize", 16) == size) "  ✓" else "") to { menu = null; restartWithNewSubSize(size) }
                }
        }
        val first = remember(kind) { FocusRequester() }
        Box(Modifier.fillMaxSize().background(Color(0x88000000))) {
            Column(
                Modifier.align(Alignment.CenterEnd).width(380.dp).padding(24.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Color(0xF0141418)).padding(14.dp),
            ) {
                Text(if (kind == "audio") "Audio" else "Subtítulos", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(4.dp)) {
                    itemsIndexed(options) { i, (label, action) ->
                        FocusBox(onClick = action, focusedScale = 1.03f, modifier = Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier)) { f ->
                            Text(
                                label, color = if (f) Color.Black else Color.White, fontSize = 15.sp,
                                modifier = Modifier.fillMaxWidth().background(if (f) Color.White else Color(0x22FFFFFF)).padding(10.dp),
                            )
                        }
                    }
                }
            }
        }
        LaunchedEffect(kind) { first.pedir() }
    }
}

enum class PlayerIcon { Rewind, Forward, Play, Pause, Next, Previous }

/** Botón redondo pequeño con un icono dibujado (sin imágenes). */
@Composable
fun IconCircle(icon: PlayerIcon, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, big: Boolean = false) {
    val size = if (big) 50.dp else 42.dp
    FocusBox(onClick = onClick, shape = CircleShape, focusedScale = 1.1f, modifier = modifier.size(size).semantics { contentDescription = label }) { f ->
        val fg = if (f || big) Color.Black else Color.White
        Box(Modifier.fillMaxSize().background(if (f || big) Color.White else Color(0x29FFFFFF)), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(if (big) 20.dp else 18.dp)) {
                val w = this.size.width
                val h = this.size.height
                fun tri(x0: Float, x1: Float, pointRight: Boolean) {
                    val path = Path().apply {
                        if (pointRight) { moveTo(x0, 0f); lineTo(x1, h / 2); lineTo(x0, h) } else { moveTo(x1, 0f); lineTo(x0, h / 2); lineTo(x1, h) }
                        close()
                    }
                    drawPath(path, fg)
                }
                when (icon) {
                    PlayerIcon.Play -> tri(w * 0.15f, w * 0.95f, true)
                    PlayerIcon.Pause -> {
                        drawRect(fg, Offset(w * 0.15f, 0f), Size(w * 0.25f, h))
                        drawRect(fg, Offset(w * 0.6f, 0f), Size(w * 0.25f, h))
                    }
                    PlayerIcon.Rewind -> { tri(0f, w * 0.5f, false); tri(w * 0.5f, w, false) }
                    PlayerIcon.Forward -> { tri(0f, w * 0.5f, true); tri(w * 0.5f, w, true) }
                    PlayerIcon.Next -> { tri(0f, w * 0.75f, true); drawRect(fg, Offset(w * 0.78f, 0f), Size(w * 0.18f, h)) }
                    PlayerIcon.Previous -> { drawRect(fg, Offset(w * 0.04f, 0f), Size(w * 0.18f, h)); tri(w * 0.25f, w, false) }
                }
            }
        }
    }
}


/**
 * Pantalla mientras suena una radio: las ondas de luz ocupan la mitad de la pantalla y,
 * a su derecha y a la misma altura, el logo de la emisora con su nombre, la hora y el tiempo.
 */
@androidx.compose.runtime.Composable
private fun RadioScreen(item: Playable, cfg: es.paco.cine.data.ServerConfig, bands: () -> FloatArray?) {
    var now by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(java.time.LocalTime.now()) }
    var weather by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<es.paco.cine.data.Weather?>(null) }
    androidx.compose.runtime.LaunchedEffect(cfg.lat, cfg.lon) {
        val lat = cfg.lat; val lon = cfg.lon
        if (lat != null && lon != null) {
            while (true) {
                weather = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { es.paco.cine.data.WeatherService.get(lat, lon) }.getOrNull()
                } ?: weather
                kotlinx.coroutines.delay(15 * 60_000L)
            }
        }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) { now = java.time.LocalTime.now(); kotlinx.coroutines.delay(10_000) }
    }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val w = maxWidth; val h = maxHeight
        Row(
            Modifier.fillMaxSize().padding(start = w * 0.06f, end = w * 0.04f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(w * 0.04f),
        ) {
            RadioWaves(bands, cfg, Modifier.width(w * 0.5f).height(h * 0.5f))
            Column(
                Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (item.logo != null) {
                    coil.compose.AsyncImage(
                        item.logo, null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier.size(140.dp).clip(RoundedCornerShape(16.dp)),
                    )
                }
                Text(item.title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(now.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")), color = Color.White, fontSize = 20.sp)
                    weather?.let { wt ->
                        es.paco.cine.ui.WeatherIcon(wt.code)
                        Text("${wt.temp} °C", color = Color.White, fontSize = 20.sp)
                    }
                }
                if (cfg.city.isNotBlank()) Text(cfg.city, color = Color(0xFFAAAAAA), fontSize = 16.sp, maxLines = 1)
            }
        }
    }
}
