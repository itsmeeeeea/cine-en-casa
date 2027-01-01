package es.paco.cine

import android.content.pm.PackageManager
import android.view.InputDevice
import android.view.KeyEvent
import androidx.compose.ui.semantics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import es.paco.cine.data.*
import es.paco.cine.ui.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1280dp-h720dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MandoTest {
    @get:Rule val rule = createEmptyComposeRule()
    lateinit var sc: ActivityScenario<MainActivity>
    lateinit var vm: AppViewModel
    lateinit var act: MainActivity

    private val movies = (1..30).map { Movie("My Family/Peliculas/P$it.mkv", "Peli $it", "Peli $it", 2000, addedAt = 1000L - it, genres = listOf("Drama")) }
    private val show = Show("s1", "Serie", episodes = (1..5).flatMap { s -> (1..6).map { e -> Episode("My Family/Series/S/$s-$e.mkv", s, e, "Cap $e") } })

    private fun abrir(skin: String = "clasico") {
        val app = RuntimeEnvironment.getApplication()
        Shadows.shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val j = Json { encodeDefaults = false }
        File(app.filesDir, "library.json").writeText(j.encodeToString(Library(movies, listOf(show), (1..20).map { Photo("My Family/Album/f$it.jpg", it.toLong()) })))
        File(app.filesDir, "config.json").writeText(j.encodeToString(ServerConfig(host = "127.0.0.1", shares = listOf("My Family"), availableShares = listOf("My Family"), skin = skin)))
        Repository.Companion::class.java.declaringClass.getDeclaredField("instance").apply { isAccessible = true; set(null, null) }
        sc = ActivityScenario.launch(MainActivity::class.java)
        sc.onActivity { act = it; vm = ViewModelProvider(it)[AppViewModel::class.java] }
        calma()
        val archivo = File(app.filesDir, "config.json").readText().contains("reloj")
        println("PASO skin pedida=$skin archivo=$archivo cfg=${vm.config.value.skin} repo=${System.identityHashCode(vm.repo)} prog=${vm.repo.progress.value.size}")
        if (vm.config.value.skin != skin) {
            // Sin repositorio nuevo: cambiar la skin y volver a abrir, para entrar en la portada de verdad.
            ir { vm.saveConfig(vm.config.value.copy(skin = skin)) }
            sc.close(); sc = ActivityScenario.launch(MainActivity::class.java)
            sc.onActivity { act = it; vm = ViewModelProvider(it)[AppViewModel::class.java] }; calma()
        }
        assertEquals(skin, vm.config.value.skin); assertEquals(skin, es.paco.cine.ui.skin.Skins.current)
        println("PASO skin real=${es.paco.cine.ui.skin.Skins.current} foco=${foco()}")
    }
    @After fun cerrar() { runCatching { sc.close() } }

    private fun calma() { rule.waitForIdle(); rule.mainClock.advanceTimeBy(900); rule.waitForIdle() }
    private fun tecla(code: Int) {
        rule.runOnUiThread {
            val t = android.os.SystemClock.uptimeMillis()
            for (a in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) act.dispatchKeyEvent(KeyEvent(t, t, a, code, 0, 0, 1, 0, 0, InputDevice.SOURCE_KEYBOARD or InputDevice.SOURCE_DPAD))
        }
        calma()
    }
    private fun ir(f: () -> Unit) { rule.runOnUiThread(f); calma() }
    /** Texto de lo que tiene el foco, o null si nada lo tiene. */
    private fun foco(): String? {
        val n = rule.onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull() ?: return null
        return (n.config.getOrNull(SemanticsProperties.EditableText)?.let { "campo:" + it.text } ?: "") +
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("|") { it.text }
    }
    private val D = KeyEvent.KEYCODE_DPAD_DOWN; private val U = KeyEvent.KEYCODE_DPAD_UP
    private val L = KeyEvent.KEYCODE_DPAD_LEFT; private val R = KeyEvent.KEYCODE_DPAD_RIGHT
    private val OK = KeyEvent.KEYCODE_DPAD_CENTER; private val B = KeyEvent.KEYCODE_BACK

    @Test fun a_ficha_al_volver_del_video() {
        abrir(); ir { vm.navigate(Screen.MovieDetail(movies[0].path)) }
        println("PASO ficha: ${foco()}")
        ir { vm.repo.updateProgress(movies[0].path, 20 * 60_000L, 100 * 60_000L) }
        println("PASO ficha tras ver un rato: ${foco()}")
        assertTrue(foco().orEmpty().contains("Reanudar"))
        ir { vm.repo.updateProgress(movies[0].path, 100 * 60_000L, 100 * 60_000L) }
        println("PASO ficha tras terminarla: ${foco()}")
        assertTrue(foco().orEmpty().contains("Reproducir"))
    }

    @Test fun b_campo_deja_salir() {
        abrir(); ir { vm.navigate(Screen.TorrentSearch) }
        rule.onNode(isFocused()).performTextInput("nosferatu"); calma()
        println("PASO campo: ${foco()}")
        tecla(R); println("PASO campo derecha: ${foco()}")
        assertEquals("Buscar", foco())
        tecla(L); println("PASO campo izquierda: ${foco()}")
        assertTrue(foco().orEmpty().startsWith("campo:"))
    }

    @Test fun c_hecho_en_el_teclado() {
        abrir(); ir { vm.update { it.copy(torrentOff = TorrentSearch.builtIn.map { b -> b.first }) }; vm.navigate(Screen.TorrentSearch) }
        rule.onNode(isFocused()).performTextInput("nosferatu"); calma()
        rule.onNode(isFocused()).performImeAction(); calma()
        println("PASO hecho: ${foco()}")
        assertEquals("Buscar", foco())
    }

    @Test fun d_buscar_y_volver() {
        abrir(); ir { vm.navigate(Screen.Search) }
        rule.onNode(isFocused()).performTextInput("Peli"); calma()
        rule.waitUntil(5000) { rule.onAllNodes(hasText("Peli 7")).fetchSemanticsNodes().isNotEmpty() }
        tecla(D); tecla(R); val antes = foco(); println("PASO resultado: $antes")
        assertFalse(antes.orEmpty().startsWith("campo:"))
        tecla(OK); println("PASO ficha: ${foco()} ${vm.stack.value.last()}")
        tecla(B); println("PASO volver: ${foco()}")
        assertEquals(antes, foco())
    }

    private fun terminada(skin: String) {
        rule.runOnUiThread { }
        abrir(skin)
        ir { vm.repo.updateProgress(movies[3].path, 20 * 60_000L, 100 * 60_000L) }
        ir { vm.lastHomeFocus = if (skin == "reloj") "seguir" else "continue|" + movies[3].path; vm.navigate(Screen.Settings) }
        ir { vm.back() }
        if (skin == "reloj") ir { vm.homeFocusAgain.value++ }
        println("PASO $skin seguir viendo: ${foco()}")
        ir { vm.repo.updateProgress(movies[3].path, 100 * 60_000L, 100 * 60_000L) }
        println("PASO $skin terminada: ${foco()}")
        assertNotNull(foco())
        ir { vm.navigate(Screen.Settings) }; ir { vm.back() }
        println("PASO $skin al entrar otra vez: ${foco()}")
        assertNotNull(foco())
    }
    @Test fun e_terminada_clasico() = terminada("clasico")
    @Test fun f_terminada_reloj() = terminada("reloj")

    @Test fun g_temporada_no_cambia() {
        abrir(); ir { vm.navigate(Screen.ShowDetail("s1")) }
        tecla(R); repeat(8) { if (foco()?.startsWith("Temporada") != true) tecla(U) }
        println("PASO temporada: ${foco()}")
        repeat(4) { if (foco() != "Temporada 1") tecla(L) }
        val t = foco(); println("PASO elegida: $t")
        assertTrue(t.orEmpty().startsWith("Temporada"))
        tecla(D); tecla(D); println("PASO capítulo: ${foco()}"); tecla(U); tecla(U)
        println("PASO arriba: ${foco()}")
        assertEquals(t, foco())
    }

    @Test fun h_series_y_vuelta() {
        for (skin in listOf("clasico")) {
            abrir(skin); ir { vm.lastHomeFocus = "recent|x"; vm.subTab.value = AppViewModel.SubTab.Peliculas }
            var n = 0; while (foco()?.contains("Peli ") != true && n++ < 8) tecla(D)
            repeat(3) { tecla(D) }; tecla(R); val a = foco(); println("PASO cuadrícula: $a")
            tecla(OK); println("PASO ${vm.stack.value.last()}"); tecla(B); println("PASO vuelta: ${foco()}")
            assertEquals(a, foco())
        }
    }

    /** Pulsa teclas al azar por toda la app: siempre tiene que haber algo con el foco. */
    private fun azar(skin: String, seed: Int) {
        abrir(skin)
        val r = java.util.Random(seed.toLong())
        var perdidos = 0
        val donde = LinkedHashMap<String, Int>()
        repeat(170) { i ->
            val k = when (r.nextInt(14)) { in 0..3 -> D; in 4..5 -> U; in 6..8 -> R; in 9..10 -> L; in 11..12 -> OK; else -> B }
            if (k == B && vm.stack.value.size == 1) return@repeat
            val antes = "${vm.stack.value.last()::class.simpleName}/${vm.tab.value}/${vm.subTab.value}"
            tecla(k)
            val hay = rule.onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty()
            if (!hay) { perdidos++; donde.merge("$antes + ${KeyEvent.keyCodeToString(k)} -> ${vm.stack.value.last()::class.simpleName}/${vm.tab.value}/${vm.subTab.value}", 1, Int::plus) }
        }
        println("PASO azar $skin $seed: sin foco $perdidos veces"); donde.forEach { println("PASO    $it") }
        assertEquals(0, perdidos)
    }
    @Test fun i_azar_clasico() = azar("clasico", 1)
    @Test fun j_azar_reloj() = azar("reloj", 2)
    @Test fun k_azar_clasico2() = azar("clasico", 3)
    @Test fun l_azar_reloj2() = azar("reloj", 4)

    @Test fun m_portada_clasica() {
        abrir("clasico")
        ir { vm.repo.updateProgress(movies[3].path, 20 * 60_000L, 100 * 60_000L) }
        repeat(5) { tecla(D); println("PASO m abajo: ${foco()} last=${vm.lastHomeFocus}") }
        tecla(U); repeat(3) { tecla(R) }; val a = foco(); println("PASO m elegida: $a last=${vm.lastHomeFocus}")
        tecla(OK); println("PASO m ${vm.stack.value.last()} ${foco()}"); tecla(B)
        println("PASO m vuelta: ${foco()} last=${vm.lastHomeFocus}")
        println("PASO m textos: " + rule.onAllNodes(SemanticsMatcher("t") { true }, useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text }.joinToString("/").take(600))
        assertEquals(a, foco())
    }
}
