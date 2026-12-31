package wtf.mahdi.tv30nama

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import wtf.mahdi.tv30nama.data.auth.BuiltInCredentials
import wtf.mahdi.tv30nama.data.auth.DefaultAuthRepository
import wtf.mahdi.tv30nama.data.cache.JsonCache
import wtf.mahdi.tv30nama.data.repo.DefaultCatalogRepository
import wtf.mahdi.tv30nama.domain.AuthState
import wtf.mahdi.tv30nama.domain.Settings
import wtf.mahdi.tv30nama.domain.UserListType

class CatalogCacheTest {
  @get:Rule val folder = TemporaryFolder()
  private val server = MockWebServer()
  private val cache by lazy { JsonCache(File(folder.root, "catalog")) }
  private val prefs by lazy { FakeApiPreferences(Settings(authToken = "stored", endpointUrl = server.endpoint)) }
  private val catalog by lazy { DefaultCatalogRepository(testApi(prefs, server.endpoint), prefs, cache) }
  private val ok: (RecordedRequest) -> MockResponse = { json("""{"success":true,"result":""}""") }

  @Before fun start() = server.start()

  @After fun stop() = runCatching { server.shutdown() }.let {}

  private fun posts(vararg ids: Int) =
    json("""{"success":true,"result":{"page":1,"pages":2,"posts":[${ids.joinToString { """{"id":$it,"title":{"english":"T$it"}}""" }}]}}""")

  private fun auth(scope: CoroutineScope) =
    DefaultAuthRepository(testApi(prefs, server.endpoint), prefs, BuiltInCredentials("", "", ""), cache, scope)

  @Test
  fun listsAreRememberedAndLoseATitleThatWasTakenOff() = runBlocking {
    server.answer("user_list" to { if (it.form()["action"] == "add") ok(it) else posts(1, 2) })
    assertNull(catalog.cachedUserList(UserListType.WATCHLIST))
    catalog.userList(UserListType.WATCHLIST)
    catalog.userList(UserListType.WATCHLIST, page = 2)
    val known = catalog.cachedUserList(UserListType.WATCHLIST)!!
    assertEquals(listOf("1", "2"), known.items.map { it.id })
    assertTrue(known.hasMore)
    assertNull(catalog.cachedUserList(UserListType.FAVORITE))
    catalog.toggleUserList(UserListType.WATCHLIST, "1")
    assertEquals(listOf("2"), catalog.cachedUserList(UserListType.WATCHLIST)!!.items.map { it.id })
  }

  @Test
  fun dismissingForgetsTheTitle() = runBlocking {
    server.answer("continue_watching" to { posts(1, 2) }, "continue_watching_dismiss" to ok)
    catalog.continueWatching()
    catalog.dismissContinueWatching("2")
    assertEquals(listOf("1"), catalog.cachedContinueWatching()!!.map { it.id })
  }

  @Test
  fun aBadAnswerDoesNotReplaceAGoodOne() = runBlocking {
    var answer = """{"movies":{"posts":[{"id":1,"title":{"english":"T"}}]}}"""
    val reply: (RecordedRequest) -> MockResponse = { json("""{"success":true,"result":$answer}""") }
    server.answer("home" to reply, "home_stream" to reply)
    catalog.home()
    for (bad in listOf("{}", "null", "5")) {
      answer = bad
      runCatching { catalog.home() }
      assertEquals(1, catalog.cachedHome()!!.rows.size)
    }
  }

  @Test
  fun aKnownAccountStartsWithoutTheNetworkAndSurvivesAnOutage() = runBlocking {
    val account = """"user_id":3,"user_name":"Ada","user_session":"stored""""
    server.answer("test" to ok, "user" to { json("""{"success":true,"result":{$account}}""") })
    auth(this).bootstrap()
    assertTrue(File(folder.root, "catalog").listFiles()!!.none { "stored" in it.readText() })
    server.shutdown()
    val scope = CoroutineScope(Dispatchers.IO)
    val again = auth(scope)
    assertEquals("Ada", (again.bootstrap() as AuthState.SignedIn).user.name)
    scope.coroutineContext[kotlinx.coroutines.Job]!!.children.forEach { it.join() }
    assertTrue(again.state.value is AuthState.SignedIn)
    assertEquals("stored", prefs.current().authToken)
  }

  @Test
  fun aRefusedSessionEndsAfterTheStartAndLeavesNothingBehind() = runBlocking {
    var valid = true
    server.answer(
      "test" to ok,
      "user" to { json(if (valid) """{"success":true,"result":{"user_id":3}}""" else """{"success":false}""") },
      "continue_watching" to { posts(1) },
    )
    auth(this).bootstrap()
    catalog.continueWatching()
    valid = false
    val again = auth(CoroutineScope(Dispatchers.IO))
    assertTrue(again.bootstrap() is AuthState.SignedIn)
    withTimeout(5_000) { again.state.first { it == AuthState.Guest } }
    assertEquals("", prefs.current().authToken)
    assertEquals(0, File(folder.root, "catalog").list()!!.size)
  }
}
