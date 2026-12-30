package es.paco.cine.ui.skin.reloj

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewResponder
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.toSize

/**
 * En una tele, Compose desplaza la lista para dejar lo elegido al 30 % de la pantalla, aunque ya se vea.
 * Con esto, cualquier botón de la portada pide que se vea la portada entera: al ir de uno a otro no se
 * mueve nada, y al subir desde las filas vuelve a su sitio.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.portadaEntera(): Modifier = composed {
    val r = remember {
        object : BringIntoViewResponder {
            var size = Size.Zero
            override fun calculateRectForParent(localRect: Rect) = Rect(0f, 0f, size.width, size.height)
            override suspend fun bringChildIntoView(localRect: () -> Rect?) {}
        }
    }
    onSizeChanged { r.size = it.toSize() }.bringIntoViewResponder(r)
}
