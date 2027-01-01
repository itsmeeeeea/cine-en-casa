package es.paco.cine.data

import android.content.Context
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Guarda en Google Drive las fotos giradas a mano, en lugar de la original (lo pidió Paco). Drive conserva
 * la versión anterior 30 días.
 *
 * Solo JPEG, y sin recomprimir: se cambia la orientación que lleva apuntada la foto. El giro de las demás
 * (HEIC, PNG…) se queda en KITTV. Hace falta la cuenta de servicio, con permiso de editor en la carpeta.
 */
class DriveTurn(private val context: Context, private val repo: Repository, private val say: (String) -> Unit) {
    companion object {
        /** Cómo va, para Ajustes. */
        val state = MutableStateFlow("")

        fun md5(b: ByteArray) = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }
    }

    private val told = mutableSetOf<String>()

    private fun tell(text: String) { state.value = text; if (told.add(text)) say(text) }

    /** Los ajustes se cambian siempre en el hilo principal, para no pisar otro cambio a la vez. */
    private suspend fun update(f: (ServerConfig) -> ServerConfig) = withContext(Dispatchers.Main) { repo.saveConfig(f(repo.config.value)) }

    suspend fun run() {
        // La misma foto puede llegar por el Álbum o por la carpeta: que el giro sea uno solo.
        update { c -> c.copy(photoTurn = c.photoTurn.mapKeys { (k, _) -> Drive.photoKey(k) }) }
        repo.config.map { it.photoTurn to it.driveSaJson }.distinctUntilChanged().collectLatest { (turns, _) ->
            val keys = turns.keys.filter { it.startsWith("drive:") }
            if (keys.isEmpty()) return@collectLatest
            // Esperar a que se deje de girar.
            delay(8_000)
            for (k in keys) withContext(NonCancellable + Dispatchers.IO) {
                try { save(k) } catch (e: Throwable) { android.util.Log.w("KITTV", "giro en Drive", e); state.value = "No se ha podido guardar en Drive (${e.message}). Se volverá a intentar" }
            }
        }
    }

    private suspend fun save(key: String) {
        val c = repo.config.value
        val deg = c.photoTurn[key] ?: return
        val email = Drive.serviceEmail(c)
        if (email == null) { tell("El giro queda en KITTV: para guardarlo en Drive falta la cuenta de Google de KITTV"); return }
        val id = key.substringAfter(':')
        val info = Drive.info(c, id)
        // Se cortó justo después de subirla: ya está girada.
        c.photoSaving[key]?.let { s ->
            if (info != null && s.substringAfter(':') == info.md5) { done(key, s.substringBefore(':').toInt(), info.md5); return }
        }
        if (info == null || !info.canEdit) { tell("El giro queda en KITTV: para guardarlo en Drive, comparte la carpeta como editor con $email"); return }
        if (info.mime != "image/jpeg") { tell("«${info.name}» no es JPEG: el giro queda solo en KITTV"); return }
        val old = Drive.read(c, DriveInbox.Entry(id, info.name, false, false, 0, 0))
        if (md5(old) != info.md5) error("ha llegado incompleta")
        val new = rotate(old, deg)
        val sum = md5(new)
        update { it.copy(photoSaving = it.photoSaving + (key to "$deg:$sum")) }
        if (Drive.replace(c, id, new, info.mime) != sum) error("Drive no la ha guardado bien")
        done(key, deg, sum)
        state.value = "Guardada girada en Drive: ${info.name}"
        say("Foto guardada girada en Drive")
    }

    /** El archivo ya está girado: se descuenta de lo que gira KITTV. */
    private suspend fun done(key: String, deg: Int, sum: String) = update { c ->
        val left = ((c.photoTurn[key] ?: 0) - deg + 360) % 360
        c.copy(
            photoTurn = if (left == 0) c.photoTurn - key else c.photoTurn + (key to left),
            photoSaving = c.photoSaving - key, photoSaved = c.photoSaved + (key to sum),
        )
    }

    private fun rotate(jpeg: ByteArray, deg: Int): ByteArray {
        val f = File.createTempFile("giro", ".jpg", context.cacheDir)
        try {
            f.writeBytes(jpeg)
            val before = ExifInterface(f).rotationDegrees
            ExifInterface(f).apply {
                // Sin orientación apuntada, rotate() no haría nada.
                if (getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) !in 1..8) resetOrientation()
                rotate(deg); saveAttributes()
            }
            val out = f.readBytes()
            // Nunca subir algo que no sea la misma foto girada.
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(out, 0, out.size, o)
            val x = ExifInterface(f)
            check(o.outWidth > 0 && out.size > jpeg.size * 9 / 10 && (x.isFlipped || x.rotationDegrees == (before + deg) % 360)) { "no se ha podido girar" }
            return out
        } finally { f.delete() }
    }
}
