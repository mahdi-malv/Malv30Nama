package wtf.mahdi.tv30nama

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import wtf.mahdi.tv30nama.domain.AppException
import wtf.mahdi.tv30nama.domain.Settings

class EndpointDiscoveryTest {
  private val dead = MockWebServer()
  private val blocked = MockWebServer()
  private val healthy = MockWebServer()
  private val files = MockWebServer()
  private val ok = """{"success":true,"result":{}}"""

  @Before
  fun start() {
    listOf(dead, blocked, healthy, files).forEach { it.start() }
    blocked.answer("test" to { challenge() }, "endpoint" to { challenge() })
    healthy.answer("test" to { json(ok) })
  }

  @After
  fun stop() {
    listOf(dead, blocked, healthy, files).forEach { runCatching { it.shutdown() } }
  }

  private fun list(vararg hosts: String) =
    json(hosts.joinToString(",", "[", "]") { """{"location":"X","host":"$it"}""" })

  @Test
  fun healthyCachedEndpointIsKeptWithoutAskingTheSources() = runTest {
    val prefs = FakeApiPreferences(Settings(endpointUrl = healthy.endpoint, authToken = "secret"))
    assertEquals(healthy.endpoint, testDiscovery(prefs, blocked.endpoint, listOf(files.url("/a.json").toString())).discover())
    assertEquals(0, files.requestCount)
    assertNull("a probe must not carry the session", healthy.takeRequest(1, TimeUnit.SECONDS)!!.getHeader("c-token"))
  }

  @Test
  fun fallsBackToTheSecondSourceAndStoresTheResult() = runTest {
    val deadEndpoint = dead.endpoint
    dead.shutdown()
    files.answer("a.json" to { MockResponse().setResponseCode(500) }, "b.json" to { list(deadEndpoint, healthy.endpoint + "/") })
    val prefs = FakeApiPreferences(Settings(endpointUrl = deadEndpoint))
    val sources = listOf("/a.json", "/b.json").map { files.url(it).toString() }
    assertEquals(healthy.endpoint, testDiscovery(prefs, deadEndpoint, sources).discover())
    assertEquals(healthy.endpoint, prefs.current().endpointUrl)
  }

  @Test
  fun asksTheApiItselfForEndpoints() = runTest {
    dead.answer(
      "test" to { json("""{"success":false}""") },
      "endpoint" to { json("""{"success":true,"result":[{"location":"IR","host":"${healthy.endpoint}"}]}""") },
    )
    assertEquals(healthy.endpoint, testDiscovery(FakeApiPreferences(), dead.endpoint).discover())
  }

  @Test
  fun oneHangingCandidateDoesNotDelayAHealthyOne() = runTest {
    dead.answer("test" to { json(ok).setHeadersDelay(1500, TimeUnit.MILLISECONDS) })
    files.answer("a.json" to { list(dead.endpoint, healthy.endpoint) })
    val started = System.nanoTime()
    assertEquals(healthy.endpoint, testDiscovery(FakeApiPreferences(), blocked.endpoint, listOf(files.url("/a.json").toString())).discover())
    assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 1400)
  }

  @Test
  fun allChallengedIsBlocked() = runTest {
    files.answer("a.json" to { list(blocked.endpoint) })
    val prefs = FakeApiPreferences()
    val error = runCatching { testDiscovery(prefs, blocked.endpoint, listOf(files.url("/a.json").toString())).discover() }.exceptionOrNull()
    assertTrue("$error", error is AppException.Blocked)
    assertEquals("", prefs.current().endpointUrl)
  }

  @Test
  fun allUnreachableIsNetwork() = runTest {
    val endpoint = dead.endpoint
    dead.shutdown()
    val error = runCatching { testDiscovery(FakeApiPreferences(), endpoint).discover() }.exceptionOrNull()
    assertTrue("$error", error is AppException.Network)
  }
}
