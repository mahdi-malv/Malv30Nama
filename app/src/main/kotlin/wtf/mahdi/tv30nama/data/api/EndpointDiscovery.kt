package wtf.mahdi.tv30nama.data.api

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import wtf.mahdi.tv30nama.domain.AppException
import wtf.mahdi.tv30nama.domain.PreferencesStore

/** Finds a backend host that answers `action/test`, the way the official SDK does. */
class EndpointDiscovery(
  client: OkHttpClient,
  private val preferences: PreferencesStore,
  private val sourceUrls: List<String> = SOURCE_URLS,
  private val defaultEndpoint: String = DEFAULT_ENDPOINT,
  /** Tests only; the session token must never travel in clear text. */
  private val allowHttp: Boolean = false,
) {
  private val transport = ActionTransport(client.newBuilder().callTimeout(15, TimeUnit.SECONDS).build())
  private val mutex = Mutex()
  private var lastFailure: Pair<Long, AppException>? = null

  /** The cached endpoint, or the built-in one; not checked. */
  suspend fun current(): String = normalize(preferences.current().endpointUrl) ?: defaultEndpoint

  /** Checks the current endpoint and looks for another one when it doesn't answer. */
  suspend fun discover(): String = mutex.withLock { find(current(), testFirst = true) }

  /** For a request that just failed on [failed]. Callers failing together share one search. */
  suspend fun rediscover(failed: String): String =
    mutex.withLock {
      val now = current()
      if (now != failed) return now
      lastFailure?.let { (at, error) -> if (System.nanoTime() - at < COOL_DOWN_NANOS) throw error }
      find(failed, testFirst = false)
    }

  private suspend fun find(current: String, testFirst: Boolean): String {
    val failures = ConcurrentLinkedQueue<AppException>()
    val found =
      (if (testFirst && isHealthy(current, failures)) current else null)
        ?: search(current, alreadyTested = testFirst, failures)
    if (found == null) {
      // A challenge proves the host is up, which says more than another host being unreachable.
      val error = failures.firstOrNull { it is AppException.Blocked } ?: failures.firstOrNull() ?: AppException.Network()
      lastFailure = System.nanoTime() to error
      throw error
    }
    lastFailure = null
    if (found != preferences.current().endpointUrl) {
      try {
        preferences.update { it.copy(endpointUrl = found) }
      } catch (_: AppException) {
        // Only costs a new search next time.
      }
    }
    return found
  }

  private suspend fun search(current: String, alreadyTested: Boolean, failures: MutableCollection<AppException>): String? =
    coroutineScope {
      val winner = CompletableDeferred<String?>()
      val seen: MutableSet<String> = ConcurrentHashMap.newKeySet()
      if (alreadyTested) seen += current
      launch {
        coroutineScope {
          fun probe(endpoint: String) {
            if (seen.add(endpoint)) launch { if (isHealthy(endpoint, failures)) winner.complete(endpoint) }
          }
          probe(defaultEndpoint)
          sourceUrls.forEach { url -> launch { hosts(transport.getJson(freshUrl(url))).forEach(::probe) } }
          launch { hosts(askApi(current)).forEach(::probe) }
        }
        winner.complete(null)
      }
      winner.await().also { coroutineContext.cancelChildren() }
    }

  private suspend fun isHealthy(endpoint: String, failures: MutableCollection<AppException>): Boolean =
    try {
      // No token: the host is not trusted with it before it has answered.
      transport.post(endpoint, "test").success.also { if (!it) failures += AppException.Server("The server is not available right now.") }
    } catch (e: ConnectionFailure) {
      failures += AppException.Network(e.cause)
      false
    } catch (e: AppException) {
      failures += e
      false
    }

  private suspend fun askApi(endpoint: String): JsonElement? =
    try {
      transport.post(endpoint, "endpoint").result
    } catch (_: ConnectionFailure) {
      null
    } catch (_: AppException) {
      null
    }

  private fun hosts(list: JsonElement?): List<String> =
    (list["result"] ?: list).items.mapNotNull { normalize(it["host"].string ?: it.string) }.distinct()

  private fun normalize(url: String?): String? {
    val parsed = url?.trim()?.trimEnd('/')?.toHttpUrlOrNull() ?: return null
    return parsed.toString().trimEnd('/').takeIf { parsed.isHttps || allowHttp }
  }

  private fun freshUrl(url: String): String =
    url.toHttpUrlOrNull()?.newBuilder()?.setQueryParameter("t", System.currentTimeMillis().toString())?.build()?.toString() ?: url

  companion object {
    const val DEFAULT_ENDPOINT = "https://world.hana-api.com/api/v2"
    val SOURCE_URLS =
      listOf(
        "https://pub-ac69cf865ce145f8b4c1ed87dc2a9fb7.r2.dev/sdk-endpoint.json",
        "https://30update.s3.ir-thr-at1.arvanstorage.ir/sdk-endpoint.json",
      )
    private val COOL_DOWN_NANOS = TimeUnit.SECONDS.toNanos(10)
  }
}
