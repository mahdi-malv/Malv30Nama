package wtf.mahdi.tv30nama.ui.images

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageRequest
import coil3.request.bitmapConfig
import coil3.request.crossfade
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import wtf.mahdi.tv30nama.data.network.HttpClients

private const val DISK_CACHE_BYTES = 60L * 1024 * 1024

/** Kept so that clearing caches does not have to build a loader first. */
@Volatile private var activeLoader: ImageLoader? = null

private fun imageCacheDir(context: Context) = File(context.cacheDir, "image_cache")

fun buildImageLoader(context: Context): ImageLoader {
  val appContext = context.applicationContext
  return ImageLoader.Builder(appContext)
    .components { add(OkHttpNetworkFetcherFactory(callFactory = { HttpClients.image })) }
    .memoryCache { MemoryCache.Builder().maxSizePercent(appContext, 0.12).build() }
    .diskCache {
      DiskCache.Builder().directory(imageCacheDir(appContext)).maxSizeBytes(DISK_CACHE_BYTES).build()
    }
    // Half the memory of ARGB_8888; images with alpha still decode to ARGB_8888.
    .bitmapConfig(Bitmap.Config.RGB_565)
    .crossfade(false)
    .build()
    .also { activeLoader = it }
}

@Suppress("UNUSED_PARAMETER")
fun clearImageMemoryCache(context: Context) {
  activeLoader?.memoryCache?.clear()
}

suspend fun imageCacheSize(context: Context): Long =
  withContext(Dispatchers.IO) {
    activeLoader?.diskCache?.size
      ?: imageCacheDir(context).walkTopDown().filter { it.isFile }.sumOf { it.length() }
  }

suspend fun clearImageDiskCache(context: Context) {
  withContext(Dispatchers.IO) {
    val cache = activeLoader?.diskCache
    try {
      if (cache != null) cache.clear() else imageCacheDir(context).deleteRecursively()
    } catch (_: IOException) {
      // A cache that can't be cleared now is evicted by its own size limit.
    }
  }
}

/** Decorative image decoded at exactly [width] x [height]; draws nothing while loading or on failure. */
@Composable
fun TvImage(
  url: String?,
  width: Dp,
  height: Dp,
  modifier: Modifier = Modifier,
  contentScale: ContentScale = ContentScale.Crop,
) {
  val sized = modifier.size(width, height)
  if (url.isNullOrBlank()) {
    Spacer(sized)
    return
  }
  val context = LocalContext.current
  val density = LocalDensity.current
  val request =
    remember(context, url, width, height, density) {
      val widthPx = with(density) { width.roundToPx() }.coerceAtLeast(1)
      val heightPx = with(density) { height.roundToPx() }.coerceAtLeast(1)
      ImageRequest.Builder(context).data(url).size(widthPx, heightPx).build()
    }
  AsyncImage(model = request, contentDescription = null, modifier = sized, contentScale = contentScale)
}
