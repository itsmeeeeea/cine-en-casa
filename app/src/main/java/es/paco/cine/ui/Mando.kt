package es.paco.cine.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.delay

/*
 * El foco del mando. Si desaparece el botón que lo tiene (se acaba una película, se borra algo, se
 * cierra un panel), Compose no lo pasa a otro y parece que el mando no responde.
 */
object Mando {
    /** Dónde vuelve el foco en la pantalla de ahora si se pierde. */
    var casa: FocusRequester? = null
    /** Última vez que se escribió: las teclas del teclado en pantalla no pasan por la actividad. */
    @Volatile var escrito = 0L
}

/** Pide el foco. Dentro de una lista el botón puede tardar unos fotogramas en existir: se insiste. */
suspend fun FocusRequester.pedir(): Boolean {
    repeat(30) {
        if (runCatching { requestFocus() }.isSuccess) return true
        withFrameNanos { }
    }
    return false
}

/** El foco de una pantalla: al entrar (si [alEntrar]) y cada vez que se pierda. */
@Composable
fun FocoInicial(fr: FocusRequester, alEntrar: Boolean = true) {
    DisposableEffect(fr) {
        Mando.casa = fr
        onDispose { if (Mando.casa === fr) Mando.casa = null }
    }
    LaunchedEffect(fr) { if (alEntrar) fr.pedir() }
}

/** Envuelve la app: si nada tiene el foco durante un momento, lo devuelve a [Mando.casa] o a lo primero que se pueda elegir. */
@Composable
fun ConFoco(content: @Composable BoxScope.() -> Unit) {
    val todo = remember { FocusRequester() }
    var dentro by remember { mutableStateOf(false) }
    Box(Modifier.onFocusChanged { dentro = it.hasFocus }.focusRequester(todo).focusGroup(), content = content)
    LaunchedEffect(dentro) {
        var i = 0
        while (!dentro) {
            delay(250)
            val a = if (i++ % 2 == 0) Mando.casa ?: todo else todo
            runCatching { a.requestFocus() }
        }
    }
}

/** Al volver de una ficha, el foco va a la carátula desde la que se abrió ([AppViewModel.volverA]). */
@Composable
fun Modifier.volver(vm: AppViewModel, key: String): Modifier {
    if (vm.volverA != key) return this
    val fr = remember { FocusRequester() }
    LaunchedEffect(key) { fr.pedir(); vm.volverA = null }
    return focusRequester(fr)
}
