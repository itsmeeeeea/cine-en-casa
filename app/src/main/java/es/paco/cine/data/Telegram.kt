package es.paco.cine.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Buzón para mandar torrents desde fuera de casa: un bot de Telegram propio del usuario.
 *
 * El Fire Stick pregunta a Telegram, así que no hay que abrir nada en el router. Telegram guarda los
 * mensajes 24 horas como mucho. Solo se hace caso a los chats que hayan entrado con el código de esta tele.
 */
class Telegram(
    private val config: () -> ServerConfig,
    private val save: (ServerConfig) -> Unit,
    private val torrents: () -> TorrentManager,
    private val base: String = "https://api.telegram.org",
) {
    private val json = Json { ignoreUnknownKeys = true }
    /** Magnets mandados por Telegram de los que aún no se sabe el contenido → chat. */
    private val waiting = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** Última vez que Telegram ha contestado. */
    @Volatile var lastOk = 0L
        private set
    /** Hay algo a medias (para no dejar que se duerma el Fire Stick). */
    val busy get() = waiting.isNotEmpty()

    /** Error que ha dado Telegram (no un fallo de la red). */
    class Refused(message: String) : IllegalStateException(message)

    private fun call(method: String, body: JsonObject = JsonObject(emptyMap()), token: String = config().tgToken, wait: Int = 0): JsonElement {
        val c = URL("$base/bot$token/$method").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 15_000
            c.readTimeout = 20_000 + wait * 1000
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code >= 500) throw IOException("Telegram no responde ($code)")
            val o = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: throw IOException("Telegram ha contestado algo raro")
            if (code !in 200..299) throw Refused(o.str("description") ?: "error $code")
            return o["result"] ?: throw IOException("Telegram ha contestado algo raro")
        } catch (e: IOException) {
            // El mensaje original puede llevar la dirección, y en ella la clave del bot.
            throw IOException("Telegram no responde")
        } finally {
            c.disconnect()
        }
    }

    private fun JsonObject.str(k: String) = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
    private fun JsonObject.obj(k: String) = this[k] as? JsonObject

    /** Comprueba la clave del bot y la guarda. Devuelve el nombre del bot. */
    fun connect(text: String): String {
        val token = Regex("\\d{5,}:[\\w-]{30,}").find(text)?.value ?: error("Eso no es la clave de un bot. Es algo como 123456789:AAE4…")
        val me = try { call("getMe", token = token).jsonObject } catch (e: Refused) { error("Telegram no reconoce esa clave. Cópiala otra vez de BotFather") }
        val name = me.str("username") ?: error("Esa clave no es de un bot")
        val old = config()
        save(old.copy(tgToken = token, tgBot = name, tgChats = if (old.tgBot == name) old.tgChats else emptyList()))
        return name
    }

    fun forget() { waiting.clear(); save(config().copy(tgToken = "", tgBot = "", tgChats = emptyList())) }

    private fun say(chat: Long, text: String, ask: String? = null) = call("sendMessage", buildJsonObject {
        put("chat_id", chat)
        put("text", text.take(3500))
        if (ask != null) putJsonObject("reply_markup") {
            putJsonArray("inline_keyboard") {
                addJsonArray {
                    addJsonObject { put("text", "Película"); put("callback_data", "d:movies:$ask") }
                    addJsonObject { put("text", "Serie"); put("callback_data", "d:series:$ask") }
                }
            }
        }
    })

    /** Contestar es un detalle: si falla, el torrent ya está añadido igual. */
    private fun tell(chat: Long, text: String, ask: String? = null) { runCatching { say(chat, text, ask) } }

    /** Pregunta a Telegram una vez, esperando hasta [wait] segundos a que llegue algo. */
    @Synchronized
    fun poll(wait: Int) {
        if (config().tgToken.isBlank()) return
        val w = if (waiting.isEmpty()) wait else minOf(wait, 3)
        var offset = 0L
        while (true) {
            val list = call("getUpdates", buildJsonObject {
                put("timeout", if (offset == 0L) w else 0)
                if (offset > 0) put("offset", offset)
                putJsonArray("allowed_updates") { add("message"); add("callback_query") }
            }, wait = w).jsonArray
            lastOk = System.currentTimeMillis()
            if (list.isEmpty()) break
            var fail: IOException? = null
            for (e in list) {
                val u = e.jsonObject
                // Si Telegram falla a medias, este mensaje no se da por leído y se repite.
                try { handle(u) } catch (x: IOException) { fail = x; break } catch (x: Exception) { /* un mensaje raro no para a los demás */ }
                offset = u["update_id"]!!.jsonPrimitive.longOrNull!! + 1
            }
            if (fail != null) {
                if (offset > 0) call("getUpdates", buildJsonObject { put("offset", offset); put("limit", 1); put("timeout", 0) })
                throw fail
            }
        }
        checkWaiting()
    }

    private fun handle(u: JsonObject) {
        u.obj("callback_query")?.let { answer(it); return }
        val m = u.obj("message") ?: return
        val chat = m.obj("chat")?.takeIf { it.str("type") == "private" }?.str("id")?.toLongOrNull() ?: return
        val text = m.str("text") ?: m.str("caption") ?: ""
        if (text.startsWith("/start")) {
            val ok = config().inboxCode.isNotBlank() && text.removePrefix("/start").trim() == config().inboxCode
            if (ok && chat !in config().tgChats) save(config().let { it.copy(tgChats = it.tgChats + chat) })
            if (chat in config().tgChats) tell(chat, "Conectado con KITTV. Mándame archivos .torrent o enlaces magnet y los descargará cuando la tele esté encendida.")
            else tell(chat, "Este bot es privado. Entra con el enlace que da KITTV.")
            return
        }
        if (chat !in config().tgChats) return
        val doc = m.obj("document")
        if (doc != null) {
            val name = doc.str("file_name").orEmpty()
            if (!name.endsWith(".torrent", true) && "bittorrent" !in doc.str("mime_type").orEmpty()) { tell(chat, "«$name» no es un archivo .torrent."); return }
            add(chat, name) { file(doc.str("file_id")!!) }
            return
        }
        val magnets = Regex("(?i)magnet:\\?\\S+").findAll(text).map { it.value }.toList()
        val links = if (magnets.isEmpty()) Regex("(?i)https?://\\S+").findAll(text).map { it.value }.toList() else emptyList()
        magnets.forEach { l -> add(chat, "Enlace") { l.toByteArray() } }
        links.forEach { l ->
            add(chat, "Enlace") {
                // Un fallo de esa web no es de Telegram: contarlo y no repetirlo.
                val (magnet, bytes) = try { TorrentSearch.open(FoundTorrent("", "", "", TorrentSearch.archiveTorrent(l) ?: l)) } catch (e: IOException) { error("esa web no contesta") }
                magnet?.toByteArray() ?: bytes!!
            }
        }
        if (magnets.isEmpty() && links.isEmpty()) tell(chat, "Mándame un archivo .torrent o un enlace magnet.")
    }

    private fun add(chat: Long, name: String, data: () -> ByteArray) {
        val r = try { torrents().receive(data(), null, down = true) } catch (e: IOException) { throw e } catch (e: Exception) {
            tell(chat, "$name: ${e.message ?: "no se ha podido añadir"}"); return
        }
        val t = torrents()
        when {
            t.item(r.id)?.pending == true && t.isAuto(r.id) -> { waiting[r.id] = chat; tell(chat, r.text) }
            t.asks(r.id) -> tell(chat, question(r.id), r.id)
            else -> tell(chat, r.text)
        }
    }

    private fun question(id: String) = "¿Es una película o una serie?\n${NameParser.printable(torrents().item(id)?.name.orEmpty())}"

    private fun file(id: String): ByteArray {
        val path = call("getFile", buildJsonObject { put("file_id", id) }).jsonObject.str("file_path") ?: error("Telegram no da ese archivo")
        val c = URL("$base/file/bot${config().tgToken}/$path").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 25_000
            if (c.responseCode != 200) error("Telegram no da ese archivo")
            return c.inputStream.use { i ->
                val out = java.io.ByteArrayOutputStream()
                val b = ByteArray(32 * 1024)
                while (true) { val n = i.read(b); if (n < 0) break; out.write(b, 0, n); check(out.size() <= 10_000_000) { "es demasiado grande" } }
                out.toByteArray()
            }
        } catch (e: IOException) { throw IOException("Telegram no responde") } finally { c.disconnect() }
    }

    /** Botón «Película» o «Serie». */
    private fun answer(q: JsonObject) {
        val msg = q.obj("message") ?: return
        val chat = msg.obj("chat")?.str("id")?.toLongOrNull() ?: return
        if (chat !in config().tgChats) return
        val (role, id) = Regex("^d:(movies|series):([0-9a-f]{40,64})$").find(q.str("data").orEmpty())?.destructured ?: return
        val t = torrents()
        val item = t.item(id)
        if (t.asks(id)) t.setDest(id, role)
        val text = if (item == null) "Ese torrent ya no está en KITTV." else "Descargando: ${NameParser.printable(item.name)}\nIrá a ${if (t.destOf(item) == "series") "Series" else "Películas"}."
        runCatching { call("answerCallbackQuery", buildJsonObject { put("callback_query_id", q.str("id")!!) }) }
        runCatching { call("editMessageText", buildJsonObject { put("chat_id", chat); put("message_id", msg.str("message_id")!!.toLong()); put("text", text) }) }
    }

    /** Magnets que ya se han leído (o que nadie comparte): contar en qué han quedado. */
    private fun checkWaiting() {
        val t = torrents()
        for ((id, chat) in waiting) {
            val item = t.item(id)
            if (item == null) { waiting.remove(id); continue }
            if (item.pending) {
                if (t.live.value[id]?.error == true) { waiting.remove(id); tell(chat, "Ahora nadie comparte «${NameParser.printable(item.name)}». Puedes volver a intentarlo en la tele, en Torrents.") }
                continue
            }
            waiting.remove(id)
            if (t.asks(id)) tell(chat, question(id), id)
            else if (item.videos.isEmpty()) tell(chat, "${NameParser.printable(item.name)} no trae ningún vídeo.")
            else tell(chat, "Descargando: ${NameParser.printable(item.name)}")
        }
    }

    // ---------- En marcha mientras KITTV esté vivo ----------

    private var thread: Thread? = null

    fun start() {
        if (thread?.isAlive == true) return
        thread = Thread({
            while (true) {
                val pause = if (config().tgToken.isBlank()) 5_000L else try { poll(50); 300L } catch (e: Exception) { 20_000L }
                Thread.sleep(pause)
            }
        }, "telegram").apply { isDaemon = true; start() }
    }
}
