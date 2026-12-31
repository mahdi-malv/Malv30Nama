package wtf.mahdi.tv30nama

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import wtf.mahdi.tv30nama.data.api.ActionTransport
import wtf.mahdi.tv30nama.data.repo.DefaultCatalogRepository
import wtf.mahdi.tv30nama.domain.AppException
import wtf.mahdi.tv30nama.domain.PlayableSource
import wtf.mahdi.tv30nama.domain.Settings
import wtf.mahdi.tv30nama.domain.SourceKind
import wtf.mahdi.tv30nama.domain.UserListType

class ThirtyNamaApiClientTest {
  private val server = MockWebServer()
  private val prefs by lazy { FakeApiPreferences(Settings(authToken = "tok", endpointUrl = server.endpoint)) }
  private val api by lazy { testApi(prefs, server.endpoint) }
  private val catalog by lazy { DefaultCatalogRepository(api, prefs) }
  private val dropped = MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)

  @Before fun start() = server.start()

  @After fun stop() = runCatching { server.shutdown() }.let {}

  private suspend fun failure(block: suspend () -> Unit): Throwable? = runCatching { block() }.exceptionOrNull()

  @Test
  fun sendsTheDocumentedRequest() = runBlocking {
    server.answer("search" to { json("""{"success":true,"result":{"posts":[],"page":1,"pages":1}}""") })
    catalog.search(" matrix ", 2)
    val request = server.takeRequest()
    assertEquals("POST /api/v2/action/search HTTP/1.1", request.requestLine)
    assertEquals(mapOf("query" to "matrix", "streamonly" to "false", "page" to "2"), request.form())
    assertEquals("tok", request.getHeader("c-token"))
    assertEquals("1.0.0", request.getHeader("c-version-number"))
    assertEquals(ActionTransport.API_KEY, request.getHeader("c-api-key"))
    listOf("c-bypass-limits", "c-return-requests", "c-ssr-user-ip").forEach { assertNull(request.getHeader(it)) }
  }

  @Test
  fun challengeIsBlockedAndNotRetried() = runBlocking {
    listOf(true, false).forEach { withHeader ->
      server.answer("menu" to { challenge(withHeader) })
      val before = server.requestCount
      assertTrue(failure { catalog.menu() } is AppException.Blocked)
      assertEquals(before + 1, server.requestCount)
    }
  }

  @Test
  fun ordinaryForbiddenIsNotAChallenge() = runBlocking {
    server.answer("menu" to { json("""{"success":false,"message":"Subscription needed"}""", 403) })
    val error = failure { catalog.menu() }
    assertTrue("$error", error is AppException.Server)
    assertEquals("Subscription needed", error!!.message)
  }

  @Test
  fun readsAreRetriedTwice() = runBlocking {
    var calls = 0
    server.answer("menu" to { if (++calls < 3) dropped else json("""{"success":true,"result":{"genres":[{"slug":"drama","name":"Drama"}]}}""") })
    assertEquals("Drama", catalog.menu().single().title)
    assertEquals(3, calls)
  }

  @Test
  fun toggleIsNotRepeatedOnceSent() = runBlocking {
    var calls = 0
    server.answer("user_list" to { calls++; dropped })
    assertTrue(failure { catalog.toggleUserList(UserListType.FAVORITE, "7") } is AppException.Network)
    assertEquals(1, calls)
  }

  @Test
  fun toggleMovesToAnotherEndpointWhenItNeverLeft() = runBlocking {
    val gone = MockWebServer().apply { start() }
    val goneEndpoint = gone.endpoint
    gone.shutdown()
    val moved = FakeApiPreferences(Settings(authToken = "tok", endpointUrl = goneEndpoint))
    server.answer("test" to { json("""{"success":true}""") }, "user_list" to { json("""{"success":true}""") })
    DefaultCatalogRepository(testApi(moved, server.endpoint), moved).toggleUserList(UserListType.NOTIFY, "7")
    assertEquals(server.endpoint, moved.current().endpointUrl)
    server.takeRequest()
    assertEquals(mapOf("action" to "add", "group" to "notify", "post_id" to "7"), server.takeRequest().form())
  }

  @Test
  fun serverErrorsAreNotRetried() = runBlocking {
    server.answer("menu" to { MockResponse().setResponseCode(502).setBody("<html>Bad gateway</html>") })
    assertTrue(failure { catalog.menu() } is AppException.Server)
    assertEquals(1, server.requestCount)
  }

  @Test
  fun garbageIsMalformed() = runBlocking {
    listOf("not json", "[]", "{}", """{"success":true}""", """{"success":true,"result":null}""", """{"success":true,"result":5}""").forEach { body ->
      server.answer("menu" to { json(body) })
      val error = failure { catalog.menu() }
      assertTrue("$body -> $error", error is AppException.Malformed)
    }
  }

  @Test
  fun redirectsAreNotFollowed() = runBlocking {
    server.answer("menu" to { MockResponse().setResponseCode(302).setHeader("Location", server.url("/elsewhere")) })
    assertTrue(failure { catalog.menu() } is AppException.Server)
    assertEquals(1, server.requestCount)
  }

  @Test
  fun cancellationStopsTheCallPromptly() = runBlocking {
    server.answer("menu" to { json("{}").setHeadersDelay(1800, TimeUnit.MILLISECONDS) })
    val call = async(Dispatchers.Default) { catalog.menu() }
    server.takeRequest()
    val started = System.nanoTime()
    call.cancelAndJoin()
    assertTrue(call.isCancelled)
    assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 1000)
  }

  @Test
  fun playbackNeedsOnlyOneHalfAndIsCached() = runBlocking {
    server.answer(
      "download" to { json("""{"success":true,"result":[{"id":1,"quality":"1080p","link":"https://cdn.example/a.mkv"}]}""") },
      "stream" to { json("""{"success":false,"message":"no stream"}""") },
    )
    assertEquals(SourceKind.DIRECT, catalog.playback("5").sources.single().kind)
    catalog.playback("5")
    assertEquals(2, server.requestCount)
    catalog.playback("5", refresh = true)
    assertEquals(4, server.requestCount)
  }

  @Test
  fun playbackPrefersTheServersOwnMessage() = runBlocking {
    server.answer("download" to { challenge() }, "stream" to { json("""{"success":false,"message":"Buy a plan"}""") })
    assertEquals("Buy a plan", failure { catalog.playback("5") }!!.message)
  }

  @Test
  fun homeFallsBackToTheStreamHome() = runBlocking {
    server.answer(
      "home" to { json("""{"success":false}""") },
      "home_stream" to { json("""{"success":true,"result":{"movies":{"posts":[{"id":1,"title":{"english":"A"}}]}}}""") },
    )
    assertEquals("movies", catalog.home().rows.single().browseSlug)
  }

  @Test
  fun detailReadsListMembershipFromTheUsersLists() = runBlocking {
    server.answer(
      "single" to { json("""{"success":true,"result":{"id":5,"title":{"english":"A"}}}""") },
      "user_mylist" to { json("""{"success":true,"result":{"favorite":{"post":[4,5]},"watchlist":{"post":[]},"notify":""}}""") },
    )
    assertEquals(setOf(UserListType.FAVORITE), catalog.detail("5").lists)
  }

  @Test
  fun progressNeverThrowsAndNeedsAUser() = runBlocking {
    server.answer("observer" to { json("""{"success":false}""", 500) })
    val source = PlayableSource("x", SourceKind.HLS, "https://a/b.m3u8", quality = "Auto", fileId = "9", observerToken = "ot")
    catalog.reportProgress("5", source, 61_500, 120_000)
    assertEquals(0, server.requestCount)
    api.userId = "3"
    catalog.reportProgress("5", source, 61_500, 120_000)
    val expected = mapOf("post_id" to "5", "file_id" to "9", "user_id" to "3", "time" to "61", "duration" to "120", "token" to "ot")
    assertEquals(expected, server.takeRequest().form())
    assertFalse(prefs.current().authToken.isEmpty())
  }
}
