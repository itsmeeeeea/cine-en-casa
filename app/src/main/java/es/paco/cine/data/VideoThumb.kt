package es.paco.cine.data

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okio.buffer
import okio.source
import java.io.File

/** Miniatura (un fotograma) de un vídeo del disco de red, para el Álbum. */
data class SmbVideoThumb(val path: String)

/** Lee el vídeo por trozos desde el disco, sin bajarlo entero. */
private class SmbDataSource(private val raf: SmbRandomAccessFile) : MediaDataSource() {
    private val len = raf.length()
    override fun getSize(): Long = len
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= len) return -1
        synchronized(raf) {
            raf.seek(position)
            val n = raf.read(buffer, offset, minOf(size.toLong(), len - position).toInt())
            return if (n <= 0) -1 else n
        }
    }
    override fun close() = raf.close()
}

class VideoThumbFetcher(private val context: Context, private val data: SmbVideoThumb) : Fetcher {
    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "thumbs").apply { mkdirs() }
        val file = File(dir, Integer.toHexString(data.path.hashCode()) + "_" + data.path.length + ".jpg")
        if (!file.exists() || file.length() == 0L) {
            limit.withPermit { if (!file.exists() || file.length() == 0L) makeThumb(file) }
        }
        SourceResult(
            source = ImageSource(file.source().buffer(), context),
            mimeType = "image/jpeg",
            dataSource = DataSource.DISK,
        )
    }

    private fun makeThumb(out: File) {
        val cfg = Repository.get(context).config.value
        val mmr = MediaMetadataRetriever()
        var src: SmbDataSource? = null
        try {
            if (Drive.isDrive(data.path)) {
                mmr.setDataSource(Drive.url({ cfg }, data.path) ?: error("sin Drive"), emptyMap())
            } else {
                val smb = SmbFile("smb://${cfg.host}/${data.path}", SmbSource.buildContext(cfg.user, cfg.password))
                src = SmbDataSource(SmbRandomAccessFile(smb, "r"))
                mmr.setDataSource(src)
            }
            val dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            // Un fotograma al 10 % del vídeo (máx. 5 s) para evitar el negro del principio.
            val atUs = minOf(dur / 10, 5_000L) * 1000
            val bmp = mmr.getScaledFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 480, 480)
                ?: mmr.frameAtTime
                ?: error("sin fotograma")
            val tmp = File(out.path + ".tmp")
            tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
            bmp.recycle()
            tmp.renameTo(out)
        } finally {
            runCatching { mmr.release() }
            runCatching { src?.close() }
        }
    }

    class Factory(private val context: Context) : Fetcher.Factory<SmbVideoThumb> {
        override fun create(data: SmbVideoThumb, options: Options, imageLoader: ImageLoader): Fetcher = VideoThumbFetcher(context, data)
    }

    companion object {
        /** Pocas a la vez para no saturar el disco ni el Fire Stick. */
        private val limit = Semaphore(2)
    }
}

class VideoThumbKeyer : Keyer<SmbVideoThumb> {
    override fun key(data: SmbVideoThumb, options: Options): String = "vthumb:" + data.path
}
