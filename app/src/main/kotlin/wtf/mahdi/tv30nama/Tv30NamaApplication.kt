package wtf.mahdi.tv30nama

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import wtf.mahdi.tv30nama.ui.images.buildImageLoader
import wtf.mahdi.tv30nama.ui.images.clearImageMemoryCache

class Tv30NamaApplication : Application(), SingletonImageLoader.Factory {
  val container by lazy { AppContainer(this) }

  override fun newImageLoader(context: PlatformContext): ImageLoader = buildImageLoader(context)

  override fun onTrimMemory(level: Int) {
    super.onTrimMemory(level)
    if (level >= TRIM_MEMORY_UI_HIDDEN) clearImageMemoryCache(this)
  }
}
