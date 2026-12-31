package wtf.mahdi.tv30nama.data.subtitles

import java.io.File
import java.net.URI
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import wtf.mahdi.tv30nama.domain.AppException
import wtf.mahdi.tv30nama.domain.OnlineSubtitle
import wtf.mahdi.tv30nama.domain.PreferencesStore
import wtf.mahdi.tv30nama.domain.Settings
import wtf.mahdi.tv30nama.domain.SubtitleQuery
import wtf.mahdi.tv30nama.domain.SubtitleTrack
import wtf.mahdi.tv30nama.domain.TitleType

class SubDlClientTest {
  @get:Rule val folder = TemporaryFolder()
  private val server = MockWebServer()
  private val preferences = FakePreferences(Settings(subDlApiKey = KEY))

  private val movie = SubtitleQuery(imdbId = "tt1375666", title = "Inception", type = TitleType.MOVIE)
  private val episode =
    SubtitleQuery(title = "Grey's Anatomy", year = "2005-", type = TitleType.SERIES, season = 1, episode = 2)
  private val srt = "1\n00:00:01,000 --> 00:00:02,000\nHello\n"

  @Before fun start() = server.start()

  @After fun stop() = server.shutdown()

  private fun client(defaultKey: String = "") =
    SubDlClient(
      folder.root, OkHttpClient(), preferences,
      searchUrl = server.url("/api/v1/subtitles").toString(),
      downloadUrl = server.url("/").toString(),
      defaultApiKey = defaultKey,
    )

  /** Answers searches by "LANGUAGE" or, without an episode number, "LANGUAGE pack"; the rest finds nothing. */
  private fun answerByLanguage(vararg answers: Pair<String, String>) {
    val bodies = answers.toMap()
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val url = request.requestUrl!!
          val pack = url.queryParameter("type") == "tv" && url.queryParameter("episode_number") == null
          val body = bodies[url.queryParameter("languages") + if (pack) " pack" else ""]
          if (body == "fail") return MockResponse().setResponseCode(500)
          return MockResponse().setBody(body ?: """{"status":true,"subtitles":[]}""")
        }
      }
  }

  private fun requests() = List(server.requestCount) { server.takeRequest().requestUrl!! }

  private fun json(body: String, code: Int = 200) = server.enqueue(MockResponse().setResponseCode(code).setBody(body))

  @Test
  fun searchesEachLanguageOnItsOwnPreferredFirst() = runBlocking<Unit> {
    preferences.settings.value = Settings(subDlApiKey = KEY, subtitleLanguage = "en", secondSubtitleLanguage = "da")
    answerByLanguage(
      "EN" to """{"status":true,"subtitles":[{"release_name":"En.Release","language":"EN","author":"bob","url":"/subtitle/1-1.zip?api_key=$KEY"}]}""",
      "DA" to """{"status":true,"subtitles":[{"release_name":"Da.Release","lang":"danish","url":"/subtitle/1-3.zip"}, {"release_name":"no url"}]}""",
      "FA" to """{"status":true,"subtitles":[{"release_name":"Fa.Release","lang":"farsi_persian","url":"/subtitle/1-2.zip"}]}""",
    )
    val result = client().search(movie)

    assertEquals(listOf("En.Release", "Da.Release", "Fa.Release"), result.map { it.releaseName })
    assertEquals(listOf("en", "da", "fa"), result.map { it.language })
    assertEquals("bob", result.first().author)
    assertFalse(result.any { KEY in it.toString() })
    val urls = requests()
    assertEquals(setOf("EN", "DA", "FA"), urls.map { it.queryParameter("languages") }.toSet())
    assertEquals("tt1375666", urls.first().queryParameter("imdb_id"))
    assertNull(urls.first().queryParameter("film_name"))
    assertEquals("movie", urls.first().queryParameter("type"))
    assertEquals(KEY, urls.first().queryParameter("api_key"))
  }

  @Test
  fun oneFailingLanguageDoesNotLoseTheOthers() = runBlocking<Unit> {
    answerByLanguage(
      "FA" to "fail",
      "EN" to """{"status":true,"subtitles":[{"release_name":"E","language":"EN","url":"/e.zip"}]}""",
    )
    assertEquals(listOf("E"), client().search(movie).map { it.releaseName })
    answerByLanguage("FA" to "fail")
    assertTrue(failure { client().search(movie) } is AppException.Server)
  }

  @Test
  fun seriesSearchFallsBackToPacksThatCoverTheEpisode() = runBlocking<Unit> {
    answerByLanguage(
      "EN" to """{"status":true,"subtitles":[{"release_name":"E","language":"EN","url":"/e.zip","season":1,"episode":2}]}""",
      "FA pack" to
        """{"status":true,"subtitles":[
        {"release_name":"Pack","language":"FA","url":"/p.zip","season":1,"full_season":true},
        {"release_name":"Range","language":"FA","url":"/r.zip","season":1,"episode_from":1,"episode_end":5},
        {"release_name":"Late","language":"FA","url":"/l.zip","season":1,"episode_from":6,"episode_end":9},
        {"release_name":"E3","language":"FA","url":"/3.zip","season":1,"episode":3}]}""",
    )
    assertEquals(listOf("Pack", "Range", "E"), client().search(episode).map { it.releaseName })

    val urls = requests()
    // Only Persian needed the second look.
    assertEquals(listOf("FA"), urls.filter { it.queryParameter("episode_number") == null }.map { it.queryParameter("languages") })
    val first = urls.first { it.queryParameter("episode_number") != null }
    assertEquals("Grey s Anatomy", first.queryParameter("film_name"))
    assertEquals("2005", first.queryParameter("year"))
    assertEquals("tv", first.queryParameter("type"))
    assertEquals("1", first.queryParameter("season_number"))
    assertEquals("2", first.queryParameter("episode_number"))
  }

  @Test
  fun nothingFoundIsAnEmptyList() = runBlocking<Unit> {
    repeat(2) { json("""{"status":false,"error":"can't find movie or tv"}""") }
    assertTrue(client().search(movie).isEmpty())
  }

  @Test
  fun failuresAreAppExceptionsWithoutTheKey() {
    for ((code, body) in
      listOf(
        403 to """{"status":false,"message":"bad key $KEY"}""",
        429 to "{}",
        500 to "oops $KEY",
        200 to "<html>$KEY</html>",
        200 to """{"status":false,"error":"$KEY"}""",
      )) {
      repeat(2) { json(body, code) }
      val error = failure { client().search(movie) }
      assertFalse(generateSequence<Throwable>(error) { it.cause }.any { KEY in it.toString() })
    }
  }

  @Test
  fun withoutAnyKeyItIsNotConfigured() = runBlocking<Unit> {
    preferences.settings.value = Settings()
    assertFalse(client().isConfigured())
    assertTrue(client(defaultKey = "built-in").isConfigured())
    assertTrue(failure { client().search(movie) } is AppException.Server)
    assertEquals(0, server.requestCount)
  }

  @Test
  fun downloadUnpacksTheEpisodeAndCachesIt() = runBlocking<Unit> {
    server.enqueue(
      MockResponse().setBody(Buffer().write(zipBytes("S01E01.srt" to "1\nx --> y\nNo", "S01E02.srt" to srt)))
    )
    val subtitle = OnlineSubtitle("7", "Pack", "fa", url = "/subtitle/7.zip")
    val track = client().download(subtitle, episode)
    val again = client().download(subtitle, episode)

    assertEquals(track, again)
    assertEquals(1, server.requestCount)
    assertTrue(track.url.startsWith("file:///"))
    assertEquals(srt, File(URI(track.url)).readText())
    val request = server.takeRequest()
    assertEquals("/subtitle/7.zip?api_key=$KEY", request.path)
    assertFalse(KEY in track.toString())
    assertEquals(File(URI(track.url)).canonicalFile, client().localCopy(track).canonicalFile)
  }

  @Test
  fun downloadRefusesForeignHosts() {
    val error = failure { client().download(OnlineSubtitle("1", "x", "fa", url = "https://example.com/a.zip"), movie) }
    assertTrue(error is AppException.Malformed)
  }

  @Test
  fun localCopyNormalisesRemoteAndLocalTracks() = runBlocking<Unit> {
    server.enqueue(MockResponse().setBody(Buffer().write(srt.toByteArray(Charsets.UTF_16LE))))
    val remote = client().localCopy(SubtitleTrack("1", "x", "fa", server.url("/a.srt").toString()))
    assertEquals(srt, remote.readText())

    val source = folder.newFile("own.vtt").apply { writeText("\uFEFFWEBVTT\r\n\r\nx") }
    val local = client().localCopy(SubtitleTrack("2", "x", "fa", source.toURI().toString()))
    assertEquals("vtt", local.extension)
    assertEquals("WEBVTT\n\nx", local.readText())
  }

  @Test
  fun failedDownloadLeavesNoFiles() = runBlocking<Unit> {
    server.enqueue(MockResponse().setResponseCode(404))
    server.enqueue(MockResponse().setBody("<html></html>"))
    val track = SubtitleTrack("1", "x", "fa", server.url("/a.srt").toString())
    assertTrue(failure { client().localCopy(track) } is AppException.Server)
    assertTrue(failure { client().localCopy(track) } is AppException.Malformed)
    assertEquals(0, File(folder.root, "subtitles").listFiles()!!.size)
  }

  @Test
  fun cacheIsPrunedAndCleared() = runBlocking<Unit> {
    val client = client()
    repeat(SubDlClient.MAX_FILES + 3) {
      server.enqueue(MockResponse().setBody(srt))
      client.localCopy(SubtitleTrack("$it", "x", "fa", server.url("/$it.srt").toString()))
    }
    assertEquals(SubDlClient.MAX_FILES, File(folder.root, "subtitles").listFiles()!!.size)
    assertEquals(SubDlClient.MAX_FILES * srt.length.toLong(), client.cacheSizeBytes())
    client.clearCache()
    assertEquals(0L, client.cacheSizeBytes())
  }

  private fun failure(block: suspend () -> Unit): AppException {
    try {
      runBlocking { block() }
    } catch (e: AppException) {
      return e
    }
    fail("expected an AppException")
    error("unreachable")
  }

  private class FakePreferences(initial: Settings) : PreferencesStore {
    override val settings = MutableStateFlow(initial)
    override suspend fun current(): Settings = settings.value
    override suspend fun update(transform: (Settings) -> Settings) { settings.value = transform(settings.value) }
    override suspend fun resumePosition(postId: String, season: Int?, episode: Int?): Long = 0
    override suspend fun saveResumePosition(
      postId: String, season: Int?, episode: Int?, positionMs: Long, durationMs: Long,
    ) = Unit
  }

  private companion object {
    const val KEY = "secret-key-123"
  }
}
