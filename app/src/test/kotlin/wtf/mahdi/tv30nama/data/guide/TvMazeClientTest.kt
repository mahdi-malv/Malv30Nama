package wtf.mahdi.tv30nama.data.guide

import java.util.concurrent.TimeUnit
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import wtf.mahdi.tv30nama.domain.EpisodeRef
import wtf.mahdi.tv30nama.json
import wtf.mahdi.tv30nama.testHttpClient

class TvMazeClientTest {
  @get:Rule val folder = TemporaryFolder()
  private val server = MockWebServer()
  private var now = 1_798_700_000_000L // 2026-12-31

  private var lookup: () -> MockResponse = {
    MockResponse().setResponseCode(301).setHeader("Location", "https://api.tvmaze.com/shows/4201")
  }
  private var episodes: () -> MockResponse = { json(EPISODES) }

  @Before
  fun setUp() {
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest) =
          when (request.path) {
            "/lookup/shows?imdb=tt1" -> lookup()
            "/shows/4201/episodes" -> episodes()
            else -> MockResponse().setResponseCode(500)
          }
      }
    server.start()
  }

  @After fun tearDown() = server.shutdown()

  private fun client() =
    TvMazeClient(folder.root, testHttpClient, server.url("/").toString(), now = { now }, retryDelayMs = 1)

  @Test
  fun `counts aired regular episodes only and keeps every runtime`() = runBlocking {
    val guide = client().guide("tt1")!!
    assertEquals(2, guide.seasonCount)
    assertEquals(2, guide.episodeCount)
    assertEquals(25, guide.runtimeMinutes[EpisodeRef(1, 1)])
    assertEquals(26, guide.runtimeMinutes[EpisodeRef(2, 2)])
    assertNull(guide.runtimeMinutes[EpisodeRef(2, 1)])
  }

  @Test
  fun `the disk answers until it is too old, and still answers offline`() = runBlocking {
    client().guide("tt1")
    assertEquals(2, client().guide("tt1")!!.episodeCount)
    assertEquals(2, server.requestCount)

    now += TimeUnit.DAYS.toMillis(8)
    lookup = { MockResponse().setResponseCode(503) }
    // The third episode has aired meanwhile.
    assertEquals(3, client().guide("tt1")!!.episodeCount)
    assertEquals(3, server.requestCount)
  }

  @Test
  fun `an unknown series is remembered for a day`() = runBlocking {
    lookup = { MockResponse().setResponseCode(404) }
    assertNull(client().guide("tt1"))
    assertNull(client().guide("tt1"))
    assertEquals(1, server.requestCount)
    now += TimeUnit.DAYS.toMillis(2)
    client().guide("tt1")
    assertEquals(2, server.requestCount)
  }

  @Test
  fun `a rate limit is retried once and a failure is not hammered`() = runBlocking {
    var limited = true
    episodes = { if (limited) MockResponse().setResponseCode(429).also { limited = false } else json(EPISODES) }
    assertEquals(2, client().guide("tt1")!!.episodeCount)

    folder.root.listFiles()!!.forEach { it.delete() }
    episodes = { json("<html>") }
    val client = client()
    val before = server.requestCount
    assertNull(client.guide("tt1"))
    assertNull(client.guide("tt1"))
    assertEquals(before + 2, server.requestCount)
  }

  @Test
  fun `simultaneous callers share one load, which survives a cancelled caller`() = runBlocking {
    episodes = { json(EPISODES).setBodyDelay(200, TimeUnit.MILLISECONDS) }
    val client = client()
    val leaving = launch { client.guide("tt1") }
    val staying = List(5) { async { client.guide("tt1") } }
    // Off this thread, which the callers above still need to start.
    withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
    leaving.cancelAndJoin()
    assertTrue(staying.awaitAll().all { it?.episodeCount == 2 })
    assertEquals(2, server.requestCount)
    assertEquals(2, client.known("tt1")?.episodeCount)
  }

  @Test
  fun `something that is no id never leaves the device`() = runBlocking {
    assertNull(client().guide("nonsense"))
    assertEquals(0, server.requestCount)
  }

  @Test
  fun `the throttle holds back the caller over the limit`() = runBlocking {
    val throttle = Throttle(limit = 3, windowMs = 200)
    assertTrue(measureTimeMillis { repeat(3) { throttle.await() } } < 200)
    assertTrue(measureTimeMillis { throttle.await() } >= 100)
  }

  private companion object {
    const val EPISODES =
      """[
      {"season":1,"number":1,"type":"regular","airstamp":"2015-10-06T16:05:00+00:00","runtime":25,"name":"x"},
      {"season":1,"number":null,"type":"significant_special","airstamp":"2015-12-06T16:05:00+00:00","runtime":10},
      {"season":2,"number":1,"type":"regular","airstamp":"2019-04-09T16:35:00+00:00","runtime":null},
      {"season":2,"number":2,"type":"regular","airstamp":"2027-01-03T16:35:00+00:00","runtime":26},
      {"season":3,"number":1,"type":"regular","airstamp":null,"runtime":null}
      ]"""
  }
}
