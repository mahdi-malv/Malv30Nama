package wtf.mahdi.tv30nama.data.guide

import java.io.File
import java.io.IOException
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import wtf.mahdi.tv30nama.domain.EpisodeGuide
import wtf.mahdi.tv30nama.domain.EpisodeGuideRepository
import wtf.mahdi.tv30nama.domain.EpisodeRef

/**
 * Episode counts and runtimes from tvmaze.com, which needs no key and allows 20 requests per 10 seconds.
 * It is only told IMDb ids. Answers are kept in [directory].
 */
class TvMazeClient(
  private val directory: File,
  client: OkHttpClient,
  baseUrl: String = "https://api.tvmaze.com/",
  private val now: () -> Long = System::currentTimeMillis,
  private val retryDelayMs: Long = WINDOW_MS,
) : EpisodeGuideRepository {
  private val baseUrl = baseUrl.toHttpUrl()
  // The lookup answers with a redirect whose target is all it has to say, so following it wastes a request.
  private val client = client.newBuilder().followRedirects(false).callTimeout(15, TimeUnit.SECONDS).build()
  private val throttle = Throttle(MAX_REQUESTS, WINDOW_MS)

  // Outlives the callers: a card that scrolls away shouldn't throw away an answer that is on its way.
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val inFlight = HashMap<String, Deferred<EpisodeGuide?>>()
  private val memory = ConcurrentHashMap<String, Entry>()
  private val failedAt = ConcurrentHashMap<String, Long>()

  /** What is already in memory, without waiting. */
  fun known(imdbId: String): EpisodeGuide? = memory[imdbId]?.guide

  override suspend fun guide(imdbId: String): EpisodeGuide? {
    if (!IMDB_ID.matches(imdbId)) return null
    memory[imdbId]?.takeIf { it.isFresh() }?.let { return it.guide }
    val load =
      synchronized(inFlight) {
        inFlight.getOrPut(imdbId) {
          scope.async {
            try {
              load(imdbId)
            } finally {
              synchronized(inFlight) { inFlight.remove(imdbId) }
            }
          }
        }
      }
    return load.await()
  }

  private suspend fun load(imdbId: String): EpisodeGuide? {
    val old = memory[imdbId] ?: read(imdbId)?.let(::Entry)?.also { memory[imdbId] = it }
    if (old != null && old.isFresh()) return old.guide
    failedAt[imdbId]?.let { if (now() - it in 0 until FAILURE_PAUSE_MS) return old?.guide }
    return try {
      val fresh = Stored(now(), fetch(imdbId))
      write(imdbId, fresh)
      failedAt.remove(imdbId)
      Entry(fresh).also { memory[imdbId] = it }.guide
    } catch (_: IOException) {
      failedAt[imdbId] = now()
      old?.guide
    } catch (_: SerializationException) {
      failedAt[imdbId] = now()
      old?.guide
    }
  }

  /** Null when TVmaze doesn't have the series. */
  private suspend fun fetch(imdbId: String): List<StoredEpisode>? {
    val lookup = get(baseUrl.newBuilder().addPathSegments("lookup/shows").addQueryParameter("imdb", imdbId).build())
    if (lookup.code == 404) return null
    val show =
      lookup.location?.let { SHOW_IN_URL.find(it)?.groupValues?.get(1) }
        ?: if (lookup.code == 200) json.decodeFromString<Show>(lookup.body).id.toString() else null
    if (show == null) throw IOException("lookup answered ${lookup.code}")
    val episodes = get(baseUrl.newBuilder().addPathSegments("shows/$show/episodes").build())
    if (episodes.code == 404) return null
    if (episodes.code != 200) throw IOException("episodes answered ${episodes.code}")
    return json.decodeFromString<List<Episode>>(episodes.body).mapNotNull(::stored)
  }

  private fun stored(episode: Episode): StoredEpisode? {
    val number = episode.number ?: return null
    // Specials are numbered inside a season too, but nobody counts them.
    if (episode.type != "regular") return null
    return StoredEpisode(episode.season, number, episode.runtime, episode.airstamp?.let(::millis))
  }

  private suspend fun get(url: HttpUrl): Answer {
    val answer = send(url)
    if (answer.code != 429) return answer
    delay(retryDelayMs)
    return send(url)
  }

  private suspend fun send(url: HttpUrl): Answer {
    throttle.await()
    return suspendCancellableCoroutine { continuation ->
      val call = client.newCall(Request.Builder().url(url).build())
      continuation.invokeOnCancellation { call.cancel() }
      call.enqueue(
        object : Callback {
          override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

          override fun onResponse(call: Call, response: Response) {
            val answer =
              try {
                response.use { Answer(it.code, it.header("Location"), it.body?.string().orEmpty()) }
              } catch (e: IOException) {
                return continuation.resumeWithException(e)
              }
            continuation.resume(answer)
          }
        }
      )
    }
  }

  private fun file(imdbId: String) = File(directory, "$imdbId.json")

  private fun read(imdbId: String): Stored? =
    try {
      file(imdbId).takeIf { it.exists() }?.let { json.decodeFromString<Stored>(it.readText()) }
    } catch (_: IOException) {
      null
    } catch (_: SerializationException) {
      null
    }

  private fun write(imdbId: String, stored: Stored) {
    try {
      directory.mkdirs()
      val temp = File(directory, "$imdbId.tmp")
      temp.writeText(json.encodeToString(stored))
      if (!temp.renameTo(file(imdbId))) temp.delete()
      val files = directory.listFiles().orEmpty()
      if (files.size > MAX_FILES) files.sortedBy { it.lastModified() }.take(files.size - MAX_FILES).forEach { it.delete() }
    } catch (_: IOException) {
      // Only costs a new request after the next start.
    }
  }

  private inner class Entry(private val stored: Stored) {
    /** Counts what had aired when this was loaded; a refresh catches up. */
    val guide: EpisodeGuide? = stored.episodes?.let { guideOf(it, now()) }

    fun isFresh(): Boolean {
      val age = now() - stored.fetchedAt
      return age in 0 until if (stored.episodes == null) UNKNOWN_TTL_MS else KNOWN_TTL_MS
    }
  }

  private class Answer(val code: Int, val location: String?, val body: String)

  @Serializable private class Show(val id: Int)

  @Serializable
  private class Episode(
    val season: Int,
    val number: Int? = null,
    val type: String? = null,
    val airstamp: String? = null,
    val runtime: Int? = null,
  )

  @Serializable private class Stored(val fetchedAt: Long, val episodes: List<StoredEpisode>?)

  private companion object {
    const val MAX_REQUESTS = 18
    const val WINDOW_MS = 10_000L
    const val MAX_FILES = 400
    const val KNOWN_TTL_MS = 7L * 24 * 60 * 60 * 1000
    const val UNKNOWN_TTL_MS = 24L * 60 * 60 * 1000
    const val FAILURE_PAUSE_MS = 60_000L
    val IMDB_ID = Regex("""tt\d+""")
    val SHOW_IN_URL = Regex("""/shows/(\d+)""")
    val json = Json { ignoreUnknownKeys = true }
  }
}

@Serializable
internal class StoredEpisode(val season: Int, val number: Int, val runtime: Int? = null, val airedAt: Long? = null)

internal fun guideOf(episodes: List<StoredEpisode>, now: Long): EpisodeGuide {
  val aired = episodes.filter { it.airedAt != null && it.airedAt <= now }
  return EpisodeGuide(
    seasonCount = aired.distinctBy { it.season }.size,
    episodeCount = aired.size,
    runtimeMinutes =
      episodes.mapNotNull { e -> e.runtime?.takeIf { it > 0 }?.let { EpisodeRef(e.season, e.number) to it } }.toMap(),
  )
}

/** "2015-10-06T16:05:00+00:00"; java.time needs a newer Android than the app supports. */
private fun millis(airstamp: String): Long? =
  try {
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT).parse(airstamp)?.time
  } catch (_: ParseException) {
    null
  }

/** Lets at most [limit] callers through in any [windowMs]. */
internal class Throttle(private val limit: Int, private val windowMs: Long) {
  private val mutex = Mutex()
  private val passes = ArrayDeque<Long>()

  suspend fun await() =
    mutex.withLock {
      if (passes.size == limit) {
        val elapsed = (System.nanoTime() - passes.removeFirst()) / 1_000_000
        // One extra millisecond makes up for the rounding.
        if (elapsed <= windowMs) delay(windowMs - elapsed + 1)
      }
      passes.addLast(System.nanoTime())
    }
}
