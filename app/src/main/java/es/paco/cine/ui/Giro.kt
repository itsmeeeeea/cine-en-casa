package es.paco.cine.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil.request.ImageRequest
import coil.size.Size
import coil.transform.Transformation
import es.paco.cine.data.Drive
import es.paco.cine.data.Repository
import es.paco.cine.data.SmbImage

/** Gira [deg] grados hacia la derecha. */
fun girar(b: Bitmap, deg: Int): Bitmap = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(deg.toFloat()) }, true)

private class Giro(private val deg: Int) : Transformation {
    override val cacheKey = "giro$deg"
    override suspend fun transform(input: Bitmap, size: Size): Bitmap = girar(input, deg)
}

/** Una foto del Álbum para AsyncImage, con el giro que se le haya dado a mano. */
@Composable
fun fotoAlbum(path: String): Any {
    val ctx = LocalContext.current
    val cfg by remember { Repository.get(ctx) }.config.collectAsState()
    val key = Drive.photoKey("disco:$path")
    val deg = cfg.photoTurn[key] ?: 0
    val version = cfg.photoSaved[key].orEmpty()
    return remember(path, deg, version) {
        val img = SmbImage(path, version)
        if (deg == 0) img else ImageRequest.Builder(ctx).data(img).transformations(Giro(deg)).build()
    }
}
