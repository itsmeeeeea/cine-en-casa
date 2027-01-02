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

    private fun posters() = rule.onAllNodes(hasText("Peli", substring = true)).fetchSemanticsNodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { t -> t.text } }.filter { it.startsWith("Peli ") }.distinct()

    private fun vistas(skin: String) {
        abrir(skin); ir { vm.lastHomeFocus = "recent|x"; vm.subTab.value = AppViewModel.SubTab.Peliculas }
        
        fun acercar(txt: String) { var n = 0; while (foco()?.contains("Peli ") != true && n++ < 8) tecla(D); n = 0; while (foco()?.contains(txt) != true && n++ < 8) tecla(R) }
        acercar("Peli 3"); println("PASO $skin foco: ${foco()}"); tecla(OK)
        val abierta = movies.first { it.path == (vm.stack.value.last() as Screen.MovieDetail).path }
        val antes = vm.progress.value.filterValues { it.done }.keys
        val sigue = movies.dropWhile { it != abierta }.drop(1).first { it.path !in antes }
        ir { vm.repo.updateProgress(abierta.path, 99 * 60_000L, 100 * 60_000L) }
        tecla(B); println("PASO $skin vuelta: ${foco()}")
        assertFalse(abierta.title in posters()); assertTrue(foco().orEmpty().contains(sigue.title))
        // Filtro con el mando
        var n = 0; while (foco()?.contains("Peli ") == true && n++ < 5) tecla(U)
        n = 0; while (foco()?.startsWith("Estado") != true && n++ < 6) tecla(L)
        println("PASO $skin filtro: ${foco()}"); assertEquals("Estado: Sin ver", foco())
        tecla(OK); tecla(OK); assertEquals("Estado: Vistas", foco())
        println("PASO $skin vistas: ${posters()}"); assertEquals((antes + abierta.path).mapNotNull { p -> movies.firstOrNull { it.path == p }?.title }.toSet(), posters().toSet())
        tecla(OK); assertEquals("Estado: Todas", foco()); assertTrue("Peli 1" in posters() && "Peli 2" in posters() && "Peli 3" in posters())
        java.io.File("build/capturas").mkdirs()
        val bmp = android.graphics.Bitmap.createBitmap(act.window.decorView.width, act.window.decorView.height, android.graphics.Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { act.window.decorView.draw(android.graphics.Canvas(bmp)) }
        java.io.File("build/capturas/$skin.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun a_vistas_clasico() = vistas("clasico")
    @Test fun b_vistas_reloj() = vistas("reloj")

    @Test fun c_serie_y_repetir() {
        abrir()
        val eps = show.episodes
        ir { eps.dropLast(1).forEach { vm.repo.updateProgress(it.path, 99, 100) } }
        assertFalse(vm.isDone(show, vm.progress.value))
        ir { vm.repo.updateProgress(eps.last().path, 99, 100) }
        assertTrue(vm.isDone(show, vm.progress.value))
        assertFalse(vm.isDone(show.copy(episodes = eps + Episode("nuevo", 6, 1)), vm.progress.value))
        // Salto accidental al final y vuelta atrás enseguida: no cuenta como vista.
        val m = movies[0]; val h = 100 * 60_000L
        ir { vm.repo.updateProgress(m.path, h, h); vm.repo.updateProgress(m.path, h / 4, h) }
        assertFalse(vm.isDone(m, vm.progress.value))
        // Vista hace días y vuelta a poner: sigue en Vistas y también en Seguir viendo.
        @Suppress("UNCHECKED_CAST")
        val fl = Repository::class.java.getDeclaredField("_progress").apply { isAccessible = true }.get(vm.repo) as kotlinx.coroutines.flow.MutableStateFlow<Map<String, Progress>>
        ir { fl.value = fl.value + (m.path to Progress(0, h, true, 1000)); repeat(3) { vm.repo.updateProgress(m.path, h / 4, h) } }
        assertTrue(vm.isDone(m, vm.progress.value)); assertTrue(vm.continueWatching().any { it.movie?.path == m.path })
        ir { vm.setWatched(listOf(m.path), false) }; assertFalse(vm.isDone(m, vm.progress.value))
        println("PASO serie y repetir bien")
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
}
