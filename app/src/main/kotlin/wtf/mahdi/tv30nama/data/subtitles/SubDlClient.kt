package wtf.mahdi.tv30nama.data.subtitles

import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import wtf.mahdi.tv30nama.BuildConfig
import wtf.mahdi.tv30nama.domain.AppException
import wtf.mahdi.tv30nama.domain.OnlineSubtitle
import wtf.mahdi.tv30nama.domain.PreferencesStore
import wtf.mahdi.tv30nama.domain.SubtitleQuery
import wtf.mahdi.tv30nama.domain.SubtitleRepository
import wtf.mahdi.tv30nama.domain.SubtitleTrack
import wtf.mahdi.tv30nama.domain.TitleType

/**
 * SubDL search and download, plus the local cache for every subtitle the player loads.
 * The API key travels in the search and download URLs, so those must never reach a log or an error message.
 */
class SubDlClient(
  cacheDir: File,
  private val client: OkHttpClient,
  private val preferences: PreferencesStore,
  searchUrl: String = "https://api.subdl.com/api/v1/subtitles",
  downloadUrl: String = "https://dl.subdl.com",
  private val defaultApiKey: String = BuildConfig.SUBDL_API_KEY,
) : SubtitleRepository {
  private val searchUrl = searchUrl.toHttpUrl()
  private val downloadUrl = downloadUrl.toHttpUrl()
  private val directory = File(cacheDir, "subtitles")
  private val archive = SubtitleArchive()

  override suspend fun isConfigured(): Boolean = apiKey().isNotEmpty()

  private suspend fun apiKey(): String =
    preferences.current().subDlApiKey.trim().ifEmpty { defaultApiKey.trim() }

  override suspend fun search(query: SubtitleQuery): List<OnlineSubtitle> {
    val key = apiKey()
    if (key.isEmpty()) throw AppException.Server("Online subtitles need a SubDL API key. Add one in Settings.")
    val settings = preferences.current()
    val languages = SubDlSearch.languages(settings.subtitleLanguage, settings.secondSubtitleLanguage)
    // One request each: SubDL fills a joint answer with English and drops most of the rest.
    val answers = coroutineScope {
      languages
        .map { language ->
          async {
            try {
              Result.success(searchLanguage(key, query, language))
            } catch (e: AppException) {
              Result.failure(e)
            }
          }
        }
        .awaitAll()
    }
    val found = answers.flatMap { it.getOrNull().orEmpty() }.distinctBy { it.url }
    if (found.isEmpty()) answers.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { throw it }
    return found
  }

  private suspend fun searchLanguage(key: String, query: SubtitleQuery, language: String): List<OnlineSubtitle> {
    val exact = request(key, query, language, withEpisode = true)
    val items =
      if (exact.isNotEmpty() || query.type != TitleType.SERIES || query.season == null || query.episode == null) exact
      // An episode search can leave out season packs, which are often all there is in Persian.
      else request(key, query, language, withEpisode = false).filter { it.covers(query.season, query.episode) }
    return items.map { it.subtitle }
  }

  private suspend fun request(
    key: String,
    query: SubtitleQuery,
    language: String,
    withEpisode: Boolean,
  ): List<SubDlSearch.Item> {
    val url = searchUrl.newBuilder()
    SubDlSearch.parameters(query, language, withEpisode).forEach { (name, value) ->
      url.addQueryParameter(name, value)
    }
    url.addQueryParameter("api_key", key)
    val (code, body) =
      fetch(url.build()) { response ->
        val bytes = response.body?.byteStream()?.readAtMost(MAX_JSON_BYTES)
        response.code to (bytes ?: throw AppException.Malformed())
      }
    return withContext(Dispatchers.Default) { SubDlSearch.parse(code, body.toString(Charsets.UTF_8)).filter { it.languageCode == language } }
  }

  override suspend fun download(subtitle: OnlineSubtitle, query: SubtitleQuery): SubtitleTrack {
    val url = downloadUrl.resolve(subtitle.url)?.takeIf(::isDownloadHost) ?: throw AppException.Malformed()
    val name = cacheName("${url}|${query.season}|${query.episode}")
    val file = cached(name) ?: fetchSubtitle(withKey(url), name, query.season, query.episode)
    return SubtitleTrack(
      id = "subdl:${subtitle.id}",
      label = subtitle.releaseName,
      language = subtitle.language,
      url = "file://" + file.toURI().rawPath,
    )
  }

  private suspend fun withKey(url: HttpUrl): HttpUrl {
    val key = apiKey()
    return if (key.isEmpty()) url else url.newBuilder().setQueryParameter("api_key", key).build()
  }

  private fun isDownloadHost(url: HttpUrl): Boolean =
    url.host == downloadUrl.host || url.host == "subdl.com" || url.host.endsWith(".subdl.com")

  override suspend fun localCopy(track: SubtitleTrack): File {
    if (track.url.startsWith("file:")) return localFile(track.url)
    val url = track.url.toHttpUrlOrNull() ?: throw AppException.Malformed()
    val name = cacheName(track.url)
    return cached(name) ?: fetchSubtitle(url, name, season = null, episode = null)
  }

  private suspend fun localFile(url: String): File =
    storage {
      val source =
        try {
          File(URI(url).path)
        } catch (e: Exception) {
          throw AppException.Malformed(e)
        }
      // Files in the cache folder were normalised when they were written.
      if (source.canonicalFile.parentFile == directory.canonicalFile) return@storage source
      val bytes = source.inputStream().use { it.readAtMost(MAX_TEXT_BYTES) }
      val subtitle = bytes?.let(SubtitleFormat::toPlayable) ?: throw AppException.Malformed()
      store(cacheName("$url|${source.lastModified()}"), subtitle)
    }

  private suspend fun fetchSubtitle(url: HttpUrl, name: String, season: Int?, episode: Int?): File {
    val temp = storage {
      directory.mkdirs()
      File.createTempFile("download", TEMP_SUFFIX, directory)
    }
    try {
      fetch(url) { response ->
        when (response.code) {
          in 200..299 -> Unit
          429 -> throw AppException.Server(LIMIT_REACHED)
          else -> throw AppException.Server("The subtitle could not be downloaded (error ${response.code}).")
        }
        val body = response.body ?: throw AppException.Malformed()
        temp.outputStream().use { out ->
          val buffer = ByteArray(8192)
          val input = body.byteStream()
          var total = 0
          while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_ARCHIVE_BYTES) throw AppException.Server("This subtitle download is too large.")
            out.write(buffer, 0, read)
          }
        }
      }
      return storage {
        val subtitle =
          if (isZip(temp)) archive.extract(temp, season, episode)
          else temp.inputStream().use { it.readAtMost(MAX_TEXT_BYTES) }?.let(SubtitleFormat::toPlayable)
        store(name, subtitle ?: throw AppException.Malformed())
      }
    } finally {
      temp.delete()
    }
  }

  private fun isZip(file: File): Boolean =
    file.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }

  private suspend fun cached(name: String): File? =
    withContext(Dispatchers.IO) {
      listOf("srt", "vtt")
        .map { File(directory, "$name.$it") }
        .find { it.length() > 0 }
        // Marks it as recently used for prune().
        ?.also { it.setLastModified(System.currentTimeMillis()) }
    }

  private fun store(name: String, subtitle: PlayableSubtitle): File {
    directory.mkdirs()
    val target = File(directory, "$name.${subtitle.extension}")
    val temp = File.createTempFile("write", TEMP_SUFFIX, directory)
    try {
      temp.writeText(subtitle.text)
      if (!temp.renameTo(target)) throw IOException("rename failed")
    } finally {
      temp.delete()
    }
    prune(keep = target)
    return target
  }

  private fun prune(keep: File) {
    val (temporary, finished) = directory.listFiles().orEmpty().partition { it.name.endsWith(TEMP_SUFFIX) }
    finished
      .filter { it != keep }
      .sortedByDescending { it.lastModified() }
      .drop(MAX_FILES - 1)
      .forEach { it.delete() }
    // Left behind when the process died during a download.
    val stale = System.currentTimeMillis() - STALE_TEMP_MS
    temporary.filter { it.lastModified() < stale }.forEach { it.delete() }
  }

  override suspend fun cacheSizeBytes(): Long =
    withContext(Dispatchers.IO) { directory.listFiles().orEmpty().sumOf { it.length() } }

  override suspend fun clearCache() {
    withContext(Dispatchers.IO) { directory.listFiles().orEmpty().forEach { it.delete() } }
  }

  private suspend fun <T> storage(block: () -> T): T =
    withContext(Dispatchers.IO) {
      try {
        block()
      } catch (e: AppException) {
        throw e
      } catch (_: IOException) {
        throw AppException.Server("Couldn't save the subtitle. The device may be out of storage.")
      }
    }

  /** Runs [read] on OkHttp's thread; cancelling the coroutine aborts the transfer. */
  private suspend fun <T> fetch(url: HttpUrl, read: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
      val call = client.newCall(Request.Builder().url(url).build())
      continuation.invokeOnCancellation { call.cancel() }
      call.enqueue(
        object : Callback {
          override fun onFailure(call: Call, e: IOException) =
            continuation.resumeWithException(AppException.Network(e))

          override fun onResponse(call: Call, response: Response) {
            val result =
              runCatching { response.use(read) }
                .recoverCatching { throw if (it is IOException && it !is AppException) AppException.Network(it) else it }
            continuation.resumeWith(result)
          }
        }
      )
    }

  private fun cacheName(source: String): String =
    MessageDigest.getInstance("SHA-256")
      .digest(source.toByteArray())
      .take(16)
      .joinToString("") { "%02x".format(it) }

  internal companion object {
    const val MAX_FILES = 20
    const val LIMIT_REACHED = "The subtitle service's request limit is reached. Try again later."
    private const val TEMP_SUFFIX = ".tmp"
    private const val STALE_TEMP_MS = 60L * 60 * 1000
    private const val MAX_JSON_BYTES = 4 * 1024 * 1024
    private const val MAX_TEXT_BYTES = 5 * 1024 * 1024
    private const val MAX_ARCHIVE_BYTES = 10 * 1024 * 1024
  }
}
