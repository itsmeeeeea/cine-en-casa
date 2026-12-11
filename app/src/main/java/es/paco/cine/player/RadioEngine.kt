package es.paco.cine.player

import android.content.Context
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Reproductor solo para la Radio. Usa Media3 porque deja leer el sonido que se está
 * reproduciendo (libVLC no lo da desde Kotlin). De ese sonido se sacan las bandas de
 * frecuencia que mueven las ondas del visualizador.
 */
@OptIn(UnstableApi::class)
class RadioEngine(
    ctx: Context,
    private val onState: (playing: Boolean, buffering: Boolean) -> Unit,
    private val onError: () -> Unit,
) {
    /**
     * Análisis guardados con la muestra a la que corresponden. El sonido se analiza al
     * decodificarlo, un rato antes de que salga por la tele; por eso se guarda un historial
     * y se enseña el que corresponde a lo que está sonando ahora.
     */
    private class Frame(val sample: Long, val bands: FloatArray)
    private val history = ArrayDeque<Frame>()
    private val lock = Any()
    @Volatile private var written = 0L
    @Volatile private var rate = 44_100
    private var flushPosMs = 0L
    private var latencyMs = 300f
    private val main = android.os.Handler(Looper.getMainLooper())

    private val analyzer = Analyzer()
    private val player: ExoPlayer
    private val http = DefaultHttpDataSource.Factory()
        .setAllowCrossProtocolRedirects(true)
        .setUserAgent("Mozilla/5.0 (Linux; Android 9) KITTV")
        .setConnectTimeoutMs(12_000)
        .setReadTimeoutMs(20_000)

    init {
        val app = ctx.applicationContext
        val renderers = RenderersFactory { handler, _, audioListener, _, _ ->
            val sink = DefaultAudioSink.Builder(app)
                .setAudioProcessors(arrayOf(TeeAudioProcessor(analyzer)))
                .build()
            arrayOf(MediaCodecAudioRenderer(app, MediaCodecSelector.DEFAULT, handler, audioListener, sink))
        }
        player = ExoPlayer.Builder(app, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .setLooper(Looper.getMainLooper())
            .build()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) = report()
            override fun onIsPlayingChanged(isPlaying: Boolean) = report()
            override fun onPlayerError(error: PlaybackException) { onError() }
        })
    }

    private fun report() {
        onState(player.isPlaying, player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE)
    }

    fun play(url: String, referer: String?) {
        http.setDefaultRequestProperties(if (referer != null) mapOf("Referer" to referer) else emptyMap())
        val b = MediaItem.Builder().setUri(url)
        val low = url.lowercase()
        if (".m3u8" in low) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        player.setMediaItem(b.build())
        player.prepare()
        player.playWhenReady = true
    }

    /**
     * Bandas (dB, de graves a agudos) de lo que suena ahora mismo, o null si no suena nada.
     * Llamar desde el hilo principal.
     */
    fun bandsNow(): FloatArray? {
        if (!player.isPlaying) return null
        val r = rate
        val writtenMs = written * 1000f / r
        val posMs = (player.currentPosition - flushPosMs).toFloat()
        val lat = writtenMs - posMs
        if (lat in 0f..2000f) latencyMs += (lat - latencyMs) * 0.05f
        val target = written - (latencyMs * r / 1000f).toLong()
        synchronized(lock) {
            var pick: Frame? = null
            for (f in history) { if (f.sample <= target) pick = f else break }
            return (pick ?: history.firstOrNull())?.bands
        }
    }

    fun toggle() { player.playWhenReady = !player.playWhenReady }

    fun stop() {
        player.stop()
        player.clearMediaItems()
        synchronized(lock) { history.clear() }
    }

    fun release() = player.release()

    /** Recibe el sonido decodificado y calcula una FFT de 2048 muestras cada 1024 nuevas. */
    private inner class Analyzer : TeeAudioProcessor.AudioBufferSink {
        private val n = 2048
        private val ring = FloatArray(n)
        private var pos = 0
        private var fresh = 0
        private var channels = 2
        private var encoding = C.ENCODING_PCM_16BIT
        private val re = FloatArray(n)
        private val im = FloatArray(n)
        private val window = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / (n - 1))).toFloat() }

        override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
            rate = sampleRateHz; channels = channelCount.coerceAtLeast(1); this.encoding = encoding
            pos = 0; fresh = 0
            written = 0
            synchronized(lock) { history.clear() }
            main.post { flushPosMs = player.currentPosition }
        }

        override fun handleBuffer(buffer: ByteBuffer) {
            val b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            when (encoding) {
                C.ENCODING_PCM_16BIT -> {
                    val frames = b.remaining() / (2 * channels)
                    repeat(frames) {
                        var s = 0f
                        repeat(channels) { s += b.short / 32768f }
                        push(s / channels)
                    }
                }
                C.ENCODING_PCM_FLOAT -> {
                    val frames = b.remaining() / (4 * channels)
                    repeat(frames) {
                        var s = 0f
                        repeat(channels) { s += b.float }
                        push(s / channels)
                    }
                }
                else -> Unit
            }
        }

        private fun push(v: Float) {
            ring[pos] = v
            pos = (pos + 1) % n
            written++
            if (++fresh >= n / 2) { fresh = 0; analyze() }
        }

        private fun analyze() {
            for (i in 0 until n) { re[i] = ring[(pos + i) % n] * window[i]; im[i] = 0f }
            fft(re, im)
            val hzPerBin = rate.toFloat() / n
            val out = FloatArray(SUB_BANDS)
            for (k in 0 until SUB_BANDS) {
                val lo = edge(k) / hzPerBin
                val hi = edge(k + 1) / hzPerBin
                val a = lo.toInt().coerceIn(1, n / 2 - 1)
                val z = hi.toInt().coerceIn(a + 1, n / 2)
                var sum = 0f
                for (j in a until z) {
                    val m = sqrt(re[j] * re[j] + im[j] * im[j]) / (n / 4f)
                    sum += 20f * log10(m + 1e-7f)
                }
                out[k] = sum / (z - a)
            }
            synchronized(lock) {
                history.addLast(Frame(written, out))
                while (history.size > 160) history.removeFirst()
            }
        }
    }

    companion object {
        const val SUB_BANDS = 30
        /** Bordes de las sub-bandas, en escala logarítmica de 30 Hz a 14 kHz. */
        fun edge(k: Int): Float = (30.0 * (14_000.0 / 30.0).pow(k.toDouble() / SUB_BANDS)).toFloat()

        /** FFT radix-2 in situ. */
        private fun fft(re: FloatArray, im: FloatArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while ((j and bit) != 0) { j = j xor bit; bit = bit shr 1 }
                j = j xor bit
                if (i < j) {
                    val tr = re[i]; re[i] = re[j]; re[j] = tr
                    val ti = im[i]; im[i] = im[j]; im[j] = ti
                }
            }
            var len = 2
            while (len <= n) {
                val ang = -2 * PI / len
                val wr = cos(ang).toFloat(); val wi = sin(ang).toFloat()
                var i = 0
                while (i < n) {
                    var cr = 1f; var ci = 0f
                    for (k in 0 until len / 2) {
                        val ar = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                        val ai = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                        re[i + k + len / 2] = re[i + k] - ar; im[i + k + len / 2] = im[i + k] - ai
                        re[i + k] += ar; im[i + k] += ai
                        val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                    }
                    i += len
                }
                len = len shl 1
            }
        }
    }
}
