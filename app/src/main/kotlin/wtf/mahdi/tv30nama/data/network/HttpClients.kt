package wtf.mahdi.tv30nama.data.network

import java.util.concurrent.TimeUnit
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import wtf.mahdi.tv30nama.BuildConfig

/** All clients share one connection pool. */
object HttpClients {
  const val USER_AGENT: String = "Tv30Nama/${BuildConfig.VERSION_NAME} (Android TV)"

  val api: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(15, TimeUnit.SECONDS)
      .writeTimeout(15, TimeUnit.SECONDS)
      .addInterceptor { chain ->
        chain.proceed(chain.request().newBuilder().header("User-Agent", USER_AGENT).build())
      }
      .build()
  }

  val image: OkHttpClient by lazy {
    api.newBuilder()
      // Own dispatcher: a fast D-pad scroll must not queue API calls behind posters.
      .dispatcher(
        Dispatcher().apply {
          maxRequests = 12
          maxRequestsPerHost = 4
        }
      )
      .build()
  }

  val media: OkHttpClient by lazy {
    api.newBuilder().readTimeout(30, TimeUnit.SECONDS).retryOnConnectionFailure(true).build()
  }
}
