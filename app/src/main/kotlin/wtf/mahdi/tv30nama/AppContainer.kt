package wtf.mahdi.tv30nama

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import java.io.File
import okhttp3.OkHttpClient
import wtf.mahdi.tv30nama.data.api.EndpointDiscovery
import wtf.mahdi.tv30nama.data.api.ThirtyNamaApiClient
import wtf.mahdi.tv30nama.data.auth.DefaultAuthRepository
import wtf.mahdi.tv30nama.data.cache.JsonCache
import wtf.mahdi.tv30nama.data.guide.TvMazeClient
import wtf.mahdi.tv30nama.data.network.HttpClients
import wtf.mahdi.tv30nama.data.prefs.AppPreferences
import wtf.mahdi.tv30nama.data.repo.DefaultCatalogRepository
import wtf.mahdi.tv30nama.data.subtitles.SubDlClient
import wtf.mahdi.tv30nama.domain.AuthRepository
import wtf.mahdi.tv30nama.domain.CatalogRepository
import wtf.mahdi.tv30nama.domain.PreferencesStore
import wtf.mahdi.tv30nama.domain.SubtitleRepository

/** Hand-written dependency graph; one instance per process. */
class AppContainer(context: Context) {
  private val appContext = context.applicationContext

  val preferences: PreferencesStore = AppPreferences(appContext)
  val mediaHttpClient: OkHttpClient by lazy { HttpClients.media }

  private val api by lazy {
    ThirtyNamaApiClient(HttpClients.api, preferences, EndpointDiscovery(HttpClients.api, preferences))
  }
  private val catalogCache by lazy { JsonCache(File(appContext.filesDir, "catalog")) }
  val auth: AuthRepository by lazy { DefaultAuthRepository(api, preferences, cache = catalogCache) }
  val catalog: CatalogRepository by lazy { DefaultCatalogRepository(api, preferences, catalogCache) }
  val subtitles: SubtitleRepository by lazy { SubDlClient(appContext.cacheDir, HttpClients.api, preferences) }
  val episodeGuide: TvMazeClient by lazy { TvMazeClient(File(appContext.filesDir, "episode-guides"), HttpClients.api) }
}

val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer not provided") }
