package es.paco.cine.ui.skin.reloj

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import androidx.compose.ui.graphics.asImageBitmap
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Dimension
import coil.size.Size
import es.paco.cine.data.Drive
import es.paco.cine.data.DriveInbox
import es.paco.cine.data.DrivePublic
import es.paco.cine.data.Repository
import es.paco.cine.data.SmbImage
import es.paco.cine.ui.AppViewModel
import es.paco.cine.ui.Look
import es.paco.cine.ui.girar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer

/**
 * Las fotos de la portada del reloj. Cada una se nombra con su origen delante: "disco:ruta" (Álbum),
 * "drive:id" (carpeta de Drive compartida por enlace) o "kittv:clave" (fondos de la app).
 */
object FotosPortada {
    private const val W = 1920
    private const val H = 1080
    private const val SMALL = 480
    private const val TRIES = 8

    val fondo = MutableStateFlow<Fondo?>(null)
    /** Qué pasa con las fotos, para enseñarlo en Ajustes. */
    val state = MutableStateFlow("")
    /** La que se ve. */
    @Volatile var current = ""
        private set
    /** true: pasar a otra foto; false: volver a preparar la misma. */
    private val skip = Channel<Boolean>(Channel.CONFLATED)

    /** Pasar a otra foto. Con la opción «Fija», la nueva se queda fija. */
    fun next() { skip.trySend(true) }

    /** Gira un cuarto de vuelta la que se ve. Se recuerda para siempre. */
    fun turn(vm: AppViewModel) = vm.turnPhoto(current)

    /** Se ha girado una foto en cualquier sitio de la app: si es la de la portada, se vuelve a preparar. */
    fun turned(key: String) { if (key == Drive.photoKey(current)) skip.trySend(false) }

    private val photo = Regex("(?i).*\\.(jpe?g|png|webp|heic|heif)$")

    /** Nombre de una carpeta de Drive y las fotos que tiene (también en sus subcarpetas). */
    fun drive(id: String): Pair<String, List<String>> {
        val web = DrivePublic()
        val (name, list) = web.folder(id)
        val inside = list.filter { it.folder }.take(20).flatMap { runCatching { web.folder(it.id).second }.getOrDefault(emptyList()) }
        return name to (list + inside).filter { !it.folder && !it.doc && photo.matches(it.name) }.map { "drive:" + it.id }.distinct()
    }

    /** Con qué opción de recorte se preparó la foto que se ve. */
    private var cutNow = true
    /** Y con qué giro. */
    private var turnNow = 0

    /** Mantiene la foto mientras la skin está puesta. Se relanza al cambiar el origen o el modo. */
    suspend fun run(ctx: Context, vm: AppViewModel) {
        val cfg = vm.config.value
        val backs = Look.backgrounds.keys.map { "kittv:$it" }
        var error = ""
        val list = when (cfg.clockSource) {
            "drive" -> withContext(Dispatchers.IO) {
                val id = Drive.folderId(cfg.clockDrive)
                if (id == null) { error = "Falta conectar la carpeta de Drive"; emptyList() }
                else runCatching { drive(id).second }.getOrElse {
                    error = if (it is DriveInbox.NotShared) "Drive: ${it.message}" else "No se puede leer la carpeta de Drive"
                    emptyList()
                }.ifEmpty { if (error.isEmpty()) error = "La carpeta de Drive no tiene fotos"; emptyList() }
            }
            "kittv" -> backs
            else -> vm.library.value.photos.filter { !it.isVideo }.map { "disco:" + it.path }.ifEmpty { error = "El Álbum no tiene fotos"; emptyList() }
        }
        state.value = error.ifEmpty { if (list.size == 1) "1 foto" else "${list.size} fotos" }
        if (list.isEmpty()) {
            // Un corte de red no quita la foto que ya se ve.
            val origin = if (cfg.clockSource == "drive") "drive:" else "disco:"
            if (fondo.value == null || !current.startsWith(origin)) show(ctx, "kittv:" + Look.backgroundKey, any = true, cut = cfg.clockCut)
            // Quizá no había red todavía: volver a mirar al rato.
            withTimeoutOrNull(60_000) { skip.receive() }
            return
        }
        // En los fondos de KITTV la fija es la elegida en Ajustes → Fondo.
        val fixed = cfg.clockFixed || cfg.clockSource == "kittv"
        var want = when {
            cfg.clockSource == "kittv" -> "kittv:" + cfg.background
            fixed && cfg.clockPhoto in list -> cfg.clockPhoto
            current in list && fondo.value != null -> current
            else -> list.random()
        }
        val since = System.currentTimeMillis()
        // Recién girada a mano: se enseña aunque quede vertical.
        var turned = false
        // De vez en cuando se vuelve a mirar la carpeta de Drive, por si hay fotos nuevas.
        while (cfg.clockSource != "drive" || System.currentTimeMillis() - since < 30 * 60_000L) {
            var ok = want == current && fondo.value != null && cutNow == cfg.clockCut && turnNow == giro(ctx, want)
            var tries = 0
            // Las que no se pueden abrir, y las verticales si van cambiando solas, se saltan.
            while (!ok && tries < TRIES) {
                ok = show(ctx, want, any = fixed || turned || list.size < 4 || tries == TRIES - 1, cut = cfg.clockCut)
                if (!ok) want = other(list, want, fixed)
                tries++
            }
            if (!ok) {
                state.value = "No se pueden abrir las fotos"
                if (fondo.value == null) show(ctx, "kittv:" + Look.backgroundKey, any = true, cut = cfg.clockCut)
            } else {
                if (cfg.clockSource == "kittv") { if (vm.config.value.background != want.substringAfter(':')) vm.update { it.copy(background = want.substringAfter(':')) } }
                else if (fixed && vm.config.value.clockPhoto != want) vm.update { it.copy(clockPhoto = want) }
            }
            val next = if (ok && fixed) skip.receive() else withTimeoutOrNull(if (ok) cfg.clockMinutes * 60_000L else 60_000L) { skip.receive() } ?: true
            turned = !next
            if (next) want = other(list, want, fixed)
        }
    }

    private fun other(list: List<String>, now: String, inOrder: Boolean): String =
        if (inOrder) list[(list.indexOf(now) + 1) % list.size] else list.filter { it != now }.ifEmpty { list }.random()

    /** Carga, prepara y enseña una foto. False si no se puede, o si es vertical y no vale cualquiera ([any]). */
    private suspend fun show(ctx: Context, key: String, any: Boolean, cut: Boolean): Boolean = withContext(Dispatchers.Default) {
        try {
            val deg = giro(ctx, key)
            val src = load(ctx, key) ?: return@withContext false
            if (!any && src.height > src.width) return@withContext false
            fondo.value = prepare(ctx, src, cut)
            current = key; cutNow = cut; turnNow = deg
            true
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { false }
    }

    /** Las fotos de un origen ("album", "drive" o "kittv"). Vacía si no hay o no se puede leer. */
    suspend fun listar(vm: AppViewModel, source: String): List<String> = when (source) {
        "drive" -> withContext(Dispatchers.IO) { Drive.folderId(vm.config.value.clockDrive)?.let { id -> runCatching { drive(id).second }.getOrNull() }.orEmpty() }
        "kittv" -> Look.backgrounds.keys.map { "kittv:$it" }
        else -> vm.library.value.photos.filter { !it.isVideo }.map { "disco:" + it.path }
    }

    /** Una foto entera, al ancho de la tele. Las muy altas, algo más pequeñas para no gastar tanta memoria. Null si no se puede abrir. */
    suspend fun abrir(ctx: Context, key: String): Bitmap? = withContext(Dispatchers.Default) {
        try { load(ctx, key, Size(W, W * 3 / 2)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { null }
    }

    private fun giro(ctx: Context, key: String) = Repository.get(ctx).config.value.photoTurn[Drive.photoKey(key)] ?: 0

    /** La foto, ya derecha si se giró a mano. (La orientación que guarda la propia foto la aplica Coil.) */
    private suspend fun load(ctx: Context, key: String, box: Size = Size(Dimension(W), Dimension.Undefined)): Bitmap? {
        val deg = giro(ctx, key)
        val b = read(ctx, key, if (deg % 180 == 0) box else Size(box.height, box.width)) ?: return null
        return if (deg == 0) b else girar(b, deg)
    }

    private suspend fun read(ctx: Context, key: String, size: Size): Bitmap? {
        val id = key.substringAfter(':')
        return when (key.substringBefore(':')) {
            "kittv" -> BitmapFactory.decodeResource(ctx.resources, (Look.backgrounds[id] ?: Look.backgrounds.values.first()).second, BitmapFactory.Options().apply { inScaled = false })
            "disco" -> decode(ctx, SmbImage(id), size)
            // Drive la da ya reducida, y en JPEG aunque sea de iPhone (HEIC). Si no, la original. De las que
            // se han guardado giradas, siempre la original: la reducida puede seguir siendo la de antes.
            else -> Repository.get(ctx).config.value.takeIf { key in it.photoSaved }?.let { c ->
                withContext(Dispatchers.IO) { runCatching { Drive.read(c, DriveInbox.Entry(id, "", false, false, 0, 0)) }.getOrNull() }
            }?.let { decode(ctx, ByteBuffer.wrap(it), size) }
                ?: decode(ctx, "https://drive.google.com/thumbnail?id=$id&sz=w$W", size)
                ?: withContext(Dispatchers.IO) { runCatching { DrivePublic().read(DriveInbox.Entry(id, "", false, false, 0, 0)) }.getOrNull() }?.let { decode(ctx, ByteBuffer.wrap(it), size) }
        }
    }

    private suspend fun decode(ctx: Context, data: Any, size: Size): Bitmap? {
        val r = ctx.imageLoader.execute(
            ImageRequest.Builder(ctx).data(data).size(size).allowHardware(false).allowRgb565(false)
                .bitmapConfig(Bitmap.Config.ARGB_8888).memoryCachePolicy(CachePolicy.DISABLED).build(),
        )
        return ((r as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
    }

    private fun prepare(ctx: Context, src: Bitmap, cut: Boolean): Fondo {
        // Al ancho de la tele; de las altas, como mucho 4:3 (algo más de la parte de arriba).
        val k = maxOf(W / src.width.toFloat(), H / src.height.toFloat())
        val cw = (W / k).toInt().coerceAtMost(src.width)
        val ch = (W * 3 / 4 / k).toInt().coerceIn(1, src.height)
        val fh = (ch * W / cw).coerceIn(H, W * 3 / 4)
        val part = Bitmap.createBitmap(src, (src.width - cw) / 2, ((src.height - ch) * 0.35f).toInt(), cw, ch)
        val big = Bitmap.createScaledBitmap(part, W, fh, true).let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
        val sh = SMALL * fh / W
        val half = Bitmap.createScaledBitmap(big, SMALL * 2, sh * 2, true)
        val small = Bitmap.createScaledBitmap(half, SMALL, sh, true)
        val p = preparar(pixels(small, 0, 0, SMALL, sh), SMALL, sh, W, fh, H, cut, {
            // Si el modelo falla o no cabe en memoria, el reloj va por delante y ya está.
            try { Figura.find(ctx.assets.open("u2netp.onnx").use { it.readBytes() }, pixels(small, 0, 0, SMALL, sh), SMALL, sh) } catch (e: Throwable) { null }
        }) { x, y, w, h -> pixels(big, x, y, w, h) }
        val photo = if (fh == H) big else Bitmap.createBitmap(big, 0, p.cropY, W, H)
        val bw = 160; val bh = 90
        val tiny = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(photo, bw * 3, bh * 3, true), bw, bh, true)
        val blur = Bitmap.createBitmap(desenfocar(pixels(tiny, 0, 0, bw, bh), bw, bh, 7), bw, bh, Bitmap.Config.ARGB_8888)
        val front = p.front?.let { Bitmap.createBitmap(it, p.fw, p.fh, Bitmap.Config.ARGB_8888) }
        return Fondo(photo.asImageBitmap(), blur.asImageBitmap(), front?.asImageBitmap(), p.fy.toFloat() / H, p.fh.toFloat() / H, p.top, p.height, p.shade)
    }

    private fun pixels(b: Bitmap, x: Int, y: Int, w: Int, h: Int) = IntArray(w * h).also { b.getPixels(it, 0, w, x, y, w, h) }
}
