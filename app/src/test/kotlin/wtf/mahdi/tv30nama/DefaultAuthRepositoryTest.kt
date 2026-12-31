package wtf.mahdi.tv30nama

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
import wtf.mahdi.tv30nama.data.auth.BuiltInCredentials
import wtf.mahdi.tv30nama.data.auth.DefaultAuthRepository
import wtf.mahdi.tv30nama.domain.AppException
import wtf.mahdi.tv30nama.domain.AuthState
import wtf.mahdi.tv30nama.domain.Settings

class DefaultAuthRepositoryTest {
  private val server = MockWebServer()
  private val test: Pair<String, (okhttp3.mockwebserver.RecordedRequest) -> MockResponse> = "test" to { json("""{"success":true}""") }
  private val none = BuiltInCredentials("", "", "")
  private val account = """"user_id":3,"user_name":"Ada","user_expire":{"days":12},"user_allowed_to_download":1,"user_allowed_to_stream":"1""""

  @Before fun start() = server.start()

  @After fun stop() = runCatching { server.shutdown() }.let {}

  private fun preferences(token: String = "") = FakeApiPreferences(Settings(authToken = token, endpointUrl = server.endpoint))

  private fun repository(preferences: FakeApiPreferences, builtIn: BuiltInCredentials = none) =
    DefaultAuthRepository(testApi(preferences, server.endpoint), preferences, builtIn)

  @Test
  fun storedTokenSignsIn() = runBlocking {
    server.answer(test, "user" to { json("""{"success":true,"result":{$account}}""") })
    val state = repository(preferences("stored")).bootstrap() as AuthState.SignedIn
    assertEquals("Ada", state.user.name)
    assertEquals("12 days", state.user.expiry)
    assertTrue(state.user.canDownload && state.user.canStream)
  }

  @Test
  fun rejectedStoredTokenIsClearedAndTheBuiltInOneUsed() = runBlocking {
    server.answer(test, "user" to { if (it.getHeader("c-token") == "built") json("""{"success":true,"result":{$account}}""") else json("""{"success":false}""") })
    val prefs = preferences("stale")
    assertTrue(repository(prefs, BuiltInCredentials("built", "", "")).bootstrap() is AuthState.SignedIn)
    assertEquals("built", prefs.current().authToken)
  }

  @Test
  fun troubleOnTheWayKeepsTheStoredToken() = runBlocking {
    val troubles =
      listOf(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST), json("""{"success":false}""", 500), challenge(), json("oops"))
    troubles.forEach { trouble ->
      server.answer(test, "user" to { trouble })
      val prefs = preferences("stored")
      val repository = repository(prefs)
      assertTrue(runCatching { repository.bootstrap() }.exceptionOrNull() is AppException)
      assertEquals("stored", prefs.current().authToken)
      assertEquals(AuthState.Unknown, repository.state.value)
    }
  }

  @Test
  fun passwordLoginSendsAnEmptyRecaptchaAndStoresTheSession() = runBlocking {
    server.answer("login" to { json("""{"success":true,"result":{"user_session":"new",$account}}""") })
    val prefs = preferences("old")
    repository(prefs).login(" ada ", " pa ss ")
    val request = server.takeRequest()
    assertEquals(mapOf("user_login" to "ada", "user_password" to " pa ss ", "recaptcha_response" to ""), request.form())
    assertNull(request.getHeader("c-token"))
    assertEquals("new", prefs.current().authToken)
  }

  @Test
  fun loginShowsTheServersMessage() = runBlocking {
    server.answer("login" to { json("""{"success":false,"message":"<b>Captcha</b> is &quot;required&quot;"}""", 401) })
    val error = runCatching { repository(preferences()).login("a", "b") }.exceptionOrNull()
    assertTrue(error is AppException.Server)
    assertEquals("Captcha is \"required\"", error!!.message)
  }

  @Test
  fun builtInPasswordRefusedMeansGuest() = runBlocking {
    server.answer(test, "login" to { json("""{"success":false,"message":"no"}""") })
    assertEquals(AuthState.Guest, repository(preferences(), BuiltInCredentials("", "a", "b")).bootstrap())
  }

  @Test
  fun logoutIsNotUndoneByBuiltInCredentials() = runBlocking {
    server.answer(test, "user" to { json("""{"success":true,"result":{$account}}""") }, "logout" to { json("""{"success":true}""") })
    val prefs = preferences()
    val repository = repository(prefs, BuiltInCredentials("built", "", ""))
    assertTrue(repository.bootstrap() is AuthState.SignedIn)
    repository.logout()
    assertEquals("", prefs.current().authToken)
    // A new repository stands for the next app start.
    assertEquals(AuthState.Guest, repository(prefs, BuiltInCredentials("built", "", "")).bootstrap())
  }

  @Test
  fun qrLoginPollsUntilApproved() = runBlocking {
    var approved = false
    server.answer(
      "qrlogin_code" to { json("""{"success":true,"result":{"code":"c1","url":"https://30nama.example/qr/c1"}}""") },
      "qrlogin_login" to { json(if (approved) """{"success":true,"result":{"token":"qr"}}""" else """{"success":false,"result":""}""") },
      "user" to { json("""{"success":true,"result":{$account}}""") },
    )
    val prefs = preferences()
    val repository = repository(prefs)
    val qr = repository.startQrLogin()
    assertNull(repository.pollQrLogin(qr.authCode))
    approved = true
    assertEquals("3", repository.pollQrLogin(qr.authCode)!!.user.id)
    assertEquals("qr", prefs.current().authToken)
  }

  @Test
  fun unusableTokenIsRefusedWithoutBeingQuoted() = runBlocking {
    val error = runCatching { repository(preferences()).loginWithToken("bad\ntokén") }.exceptionOrNull()
    assertTrue(error is AppException.Unauthorized)
    assertFalse(error!!.message!!.contains("tok\u00e9n"))
    assertEquals(0, server.requestCount)
  }
}
