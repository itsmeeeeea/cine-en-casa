package es.paco.cine

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache

class CineApp : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .allowRgb565(true)
            .crossfade(false)
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.20).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.resolve("img")).maxSizeBytes(250L * 1024 * 1024).build() }
            .respectCacheHeaders(false)
            .components {
                add(es.paco.cine.data.SmbImageKeyer())
                add(es.paco.cine.data.SmbFetcher.Factory(this@CineApp))
                add(es.paco.cine.data.VideoThumbKeyer())
                add(es.paco.cine.data.VideoThumbFetcher.Factory(this@CineApp))
            }
            .build()
}
