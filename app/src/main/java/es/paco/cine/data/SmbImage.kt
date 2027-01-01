package es.paco.cine.data

import android.content.Context
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Buffer

/** Una foto del disco de red, para mostrarla con Coil. */
data class SmbImage(val path: String, /** Cambia si el archivo ha cambiado, para no usar la copia guardada. */ val version: String = "")

class SmbFetcher(private val context: Context, private val data: SmbImage) : Fetcher {
    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        val cfg = Repository.get(context).config.value
        val bytes = openSmb(cfg, data.path).use { it.readBytes() }
        SourceResult(
            source = ImageSource(Buffer().write(bytes), context),
            mimeType = null,
            dataSource = DataSource.NETWORK,
        )
    }

    class Factory(private val context: Context) : Fetcher.Factory<SmbImage> {
        override fun create(data: SmbImage, options: Options, imageLoader: ImageLoader): Fetcher = SmbFetcher(context, data)
    }
}

class SmbImageKeyer : Keyer<SmbImage> {
    override fun key(data: SmbImage, options: Options): String = "smb:" + data.path + data.version
}
