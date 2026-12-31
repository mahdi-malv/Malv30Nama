package wtf.mahdi.tv30nama

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import wtf.mahdi.tv30nama.data.api.EndpointDiscovery
import wtf.mahdi.tv30nama.data.api.ThirtyNamaApiClient
import wtf.mahdi.tv30nama.domain.PreferencesStore
import wtf.mahdi.tv30nama.domain.Settings

internal class FakeApiPreferences(initial: Settings = Settings()) : PreferencesStore {
  override val settings = MutableStateFlow(initial)

  override suspend fun current() = settings.value

  override suspend fun update(transform: (Settings) -> Settings) {
    settings.value = transform(settings.value)
  }

  override suspend fun resumePosition(postId: String, season: Int?, episode: Int?) = 0L

  override suspend fun saveResumePosition(postId: String, season: Int?, episode: Int?, positionMs: Long, durationMs: Long) = Unit
}

internal val testHttpClient: OkHttpClient =
  OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).readTimeout(2, TimeUnit.SECONDS).build()

internal val MockWebServer.endpoint: String
  get() = url("/api/v2").toString()

/** Answers by action name; anything unknown is a 404. */
internal fun MockWebServer.answer(vararg answers: Pair<String, (RecordedRequest) -> MockResponse>) {
  val byAction = answers.toMap()
  dispatcher =
    object : Dispatcher() {
      override fun dispatch(request: RecordedRequest) =
        byAction[request.requestUrl!!.pathSegments.last()]?.invoke(request) ?: MockResponse().setResponseCode(404)
    }
}

internal fun json(body: String, status: Int = 200) =
  MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

internal fun challenge(withHeader: Boolean = true) =
  MockResponse()
    .setResponseCode(403)
    .setHeader("Content-Type", "text/html; charset=UTF-8")
    .setBody("<!DOCTYPE html><html><head><title>Just a moment...</title></head></html>")
    .apply { if (withHeader) setHeader("cf-mitigated", "challenge") }

internal fun RecordedRequest.form(): Map<String, String?> {
  val url = HttpUrl.Builder().scheme("http").host("form").encodedQuery(body.clone().readUtf8()).build()
  return url.queryParameterNames.associateWith { url.queryParameter(it) }
}

internal fun testDiscovery(preferences: PreferencesStore, default: String, sources: List<String> = emptyList()) =
  EndpointDiscovery(testHttpClient, preferences, sources, default, allowHttp = true)

internal fun testApi(preferences: PreferencesStore, default: String, sources: List<String> = emptyList()) =
  ThirtyNamaApiClient(testHttpClient, preferences, testDiscovery(preferences, default, sources), retryDelayMs = 1)
