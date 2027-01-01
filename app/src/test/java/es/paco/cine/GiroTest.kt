package es.paco.cine

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Looper
import androidx.exifinterface.media.ExifInterface
import es.paco.cine.data.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GiroTest {
    class F(var data: ByteArray, val mime: String = "image/jpeg", val edit: Boolean = true)

    @Test fun giro() {
        val app = RuntimeEnvironment.getApplication()
        val b = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE); for (x in 0 until 100) for (y in 0 until 100) setPixel(x, y, Color.RED) }
        val jpg = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        val files = ConcurrentHashMap(mapOf("a" to F(jpg), "solo" to F(jpg, edit = false), "heic" to F(jpg, "image/heif"), "corte" to F(jpg)))
        val puts = java.util.Collections.synchronizedList(mutableListOf<String>()); val scopes = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        val s = ServerSocket(0)
        fun sirve(c: java.net.Socket) = c.use {
            val inp = c.getInputStream().buffered(); val h = StringBuilder()
            while (!h.endsWith("\r\n\r\n")) { val n = inp.read(); if (n < 0) return@use; h.append(n.toChar()) }
            val uri = h.toString().split(' ')[1]; val p = uri.substringBefore('?')
            fun head(n: String) = h.lines().firstOrNull { it.startsWith("$n:", true) }?.substringAfter(':')?.trim()
            val body = ByteArray(head("Content-Length")?.toInt() ?: 0); var r = 0; while (r < body.size) r += inp.read(body, r, body.size - r)
            val id = p.substringAfterLast('/'); val f = files[id]
            val (code, out) = when {
                p == "/token" -> { val claims = String(java.util.Base64.getUrlDecoder().decode(String(body).substringAfter("assertion=").split('.')[1])); scopes += Regex("auth/([a-z.]+)").find(claims)!!.groupValues[1]; 200 to """{"access_token":"t","expires_in":3600}""".toByteArray() }
                f == null -> 404 to ByteArray(0)
                p.startsWith("/upload/") -> { puts += id + " " + head("X-HTTP-Method-Override"); f.data = body; 200 to """{"md5Checksum":"${DriveTurn.md5(body)}"}""".toByteArray() }
                "alt=media" in uri -> 200 to f.data
                else -> 200 to """{"name":"$id.jpg","mimeType":"${f.mime}","md5Checksum":"${DriveTurn.md5(f.data)}","capabilities":{"canEdit":${f.edit}}}""".toByteArray()
            }
            c.getOutputStream().apply { write("HTTP/1.1 $code X\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }
        }
        Thread { while (true) { val c = runCatching { s.accept() }.getOrNull() ?: break; Thread { runCatching { sirve(c) } }.start() } }.start()
        val url = "http://127.0.0.1:${s.localPort}"; Drive.google = url
        val k = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().private
        val sa = """{"client_email":"kittv@x.iam","private_key":"-----BEGIN PRIVATE KEY-----${java.util.Base64.getEncoder().encodeToString(k.encoded)}-----END PRIVATE KEY-----","token_uri":"$url/token"}"""
        val repo = Repository.get(app)
        Drive.ids = mapOf("gdrive/Album/a.jpg" to "a")
        val corte = DriveTurn.md5(jpg)
        repo.saveConfig(ServerConfig(driveSaJson = sa, photoTurn = mapOf("disco:gdrive/Album/a.jpg" to 90, "drive:solo" to 90, "drive:heic" to 180, "drive:corte" to 90, "disco:My Family/x.jpg" to 270), photoSaving = mapOf("drive:corte" to "90:$corte")))
        val said = mutableListOf<String>()
        val job = CoroutineScope(Dispatchers.Default).launch { DriveTurn(app, repo) { said += it }.run() }
        fun espera(ms: Long, ok: () -> Boolean) { val t = System.currentTimeMillis(); while (!ok() && System.currentTimeMillis() - t < ms) { Shadows.shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(50) } }
        espera(60_000) { repo.config.value.photoTurn.size == 3 }
        espera(20_000) { false }
        println("PASO estado=${DriveTurn.state.value}"); println("PASO quedan=${repo.config.value.photoTurn} guardadas=${repo.config.value.photoSaved.keys} saving=${repo.config.value.photoSaving} subidas=$puts permisos=$scopes dicho=$said estado=${DriveTurn.state.value}")
        assertEquals(mapOf("drive:solo" to 90, "drive:heic" to 180, "disco:My Family/x.jpg" to 270), repo.config.value.photoTurn)
        assertEquals(1, puts.size); assertTrue(puts[0].startsWith("a "))
        assertEquals(setOf("drive:a", "drive:corte"), repo.config.value.photoSaved.keys)
        fun grados() = ExifInterface(files["a"]!!.data.inputStream()).rotationDegrees
        assertEquals(90, grados())
        // Los píxeles no se recomprimen.
        val now = BitmapFactory.decodeByteArray(files["a"]!!.data, 0, files["a"]!!.data.size); val old = BitmapFactory.decodeByteArray(jpg, 0, jpg.size)
        assertTrue(now.sameAs(old))
        // Girarla otra vez se suma a lo que ya lleva.
        repo.saveConfig(repo.config.value.copy(photoTurn = mapOf("drive:a" to 270)))
        espera(40_000) { repo.config.value.photoTurn.isEmpty() }
        println("PASO segunda: grados=${grados()} subidas=$puts")
        assertEquals(0, grados()); assertEquals(2, puts.size)
        job.cancel(); s.close()
    }
}
