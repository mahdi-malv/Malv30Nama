package wtf.mahdi.tv30nama.data.api

import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import okhttp3.OkHttpClient
import wtf.mahdi.tv30nama.domain.AppException
import wtf.mahdi.tv30nama.domain.PreferencesStore

/** When a request that hit a connection failure may be sent again. */
internal enum class Retry {
  /** Reads: always. */
  SAFE,

  /** State changes: only when the request certainly never left. */
  IF_UNSENT,

  NEVER,
}

/** Calls `POST {endpoint}/action/{name}` with the stored session, retrying and moving to another host when needed. */
class ThirtyNamaApiClient(
  client: OkHttpClient,
  private val preferences: PreferencesStore,
  private val discovery: EndpointDiscovery,
  private val retryDelayMs: Long = 500,
) {
  private val transport = ActionTransport(client)

  /** Id of the signed-in user, needed by `action/observer`. */
  @Volatile internal var userId: String? = null

  /** Makes sure some endpoint answers. */
  suspend fun connect() {
    discovery.discover()
  }

  /** The `result` of a successful answer, [JsonNull] when it has none. */
  internal suspend fun call(
    action: String,
    params: Map<String, Any?> = emptyMap(),
    token: String? = null,
    retry: Retry = Retry.SAFE,
  ): JsonElement {
    val envelope = exchange(action, params, token, retry)
    if (envelope.status == 401) throw AppException.Unauthorized()
    if (!envelope.success) throw AppException.Server(envelope.message ?: "The server refused the request.")
    return envelope.result ?: JsonNull
  }

  /** Like [call], but leaves a refusal by the server to the caller. */
  internal suspend fun exchange(
    action: String,
    params: Map<String, Any?> = emptyMap(),
    token: String? = null,
    retry: Retry = Retry.SAFE,
  ): Envelope {
    val session = token ?: preferences.current().authToken
    val endpoint = discovery.current()
    suspend fun send(host: String) = transport.post(host, action, params, session, replayable = retry == Retry.SAFE)

    var attempt = 0
    while (true) {
      try {
        return send(endpoint)
      } catch (e: ConnectionFailure) {
        if (!retry.allows(e)) throw AppException.Network(e.cause)
        if (attempt == MAX_RETRIES) break
        delay(retryDelayMs shl attempt)
        attempt++
      }
    }
    val fresh = discovery.rediscover(endpoint)
    try {
      return send(fresh)
    } catch (e: ConnectionFailure) {
      throw AppException.Network(e.cause)
    }
  }

  private fun Retry.allows(failure: ConnectionFailure): Boolean =
    when (this) {
      Retry.SAFE -> true
      Retry.IF_UNSENT -> !failure.maybeSent
      Retry.NEVER -> false
    }

  private companion object {
    const val MAX_RETRIES = 2
  }
}
