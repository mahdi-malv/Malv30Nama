package wtf.mahdi.tv30nama.data.api

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.EventListener
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import wtf.mahdi.tv30nama.domain.AppException

/** The connection broke before a whole answer arrived. */
internal class ConnectionFailure(
  /** True when the server may already have acted on the request. */
  val maybeSent: Boolean,
  cause: IOException,
) : IOException(cause)

/** The `{ success, result, message }` wrapper around every answer. */
internal class Envelope(val status: Int, val success: Boolean, val result: JsonElement?, val message: String?) {
  val isHttpSuccess: Boolean
    get() = status in 200..299
}

/** One HTTP exchange with the backend: headers, form body, bot-challenge detection, envelope. No retries. */
internal class ActionTransport(client: OkHttpClient) {
  // A redirected POST would turn into a GET and carry c-token to another host.
  private val actions: OkHttpClient =
    client
      .newBuilder()
      .followRedirects(false)
      .followSslRedirects(false)
      .eventListenerFactory { call -> call.request().tag(SentMarker::class.java) ?: EventListener.NONE }
      .build()
  private val files = client

  /** Throws [ConnectionFailure] or an [AppException]; null [params] values are left out. */
  suspend fun post(
    endpoint: String,
    action: String,
    params: Map<String, Any?> = emptyMap(),
    token: String = "",
    replayable: Boolean = true,
  ): Envelope {
    val form =
      FormBody.Builder().apply { params.forEach { (key, value) -> if (value != null) add(key, value.toString()) } }.build()
    val marker = SentMarker()
    val request =
      Request.Builder()
        .url("$endpoint/action/$action")
        .header("Accept", "application/json")
        .header("c-api-key", API_KEY)
        .header("c-version-number", API_CLIENT_VERSION)
        .header("c-language", LANGUAGE)
        .apply { if (token.isNotEmpty()) header("c-token", token) }
        .tag(SentMarker::class.java, marker)
        .post(if (replayable) form else OneShotBody(form))
        .build()
    val reply =
      try {
        actions.newCall(request).await()
      } catch (e: IOException) {
        throw ConnectionFailure(marker.sent, e)
      }
    return withContext(Dispatchers.Default) { parse(reply) }
  }

  /** A plain JSON file, or null when it can't be had for whatever reason. */
  suspend fun getJson(url: String): JsonElement? {
    val reply =
      try {
        files.newCall(Request.Builder().url(url).build()).await()
      } catch (_: IOException) {
        return null
      }
    return if (reply.status in 200..299) parseJson(reply.body) else null
  }

  private fun parse(reply: Reply): Envelope {
    if (reply.isBotChallenge) throw AppException.Blocked()
    val root = parseJson(reply.body) as? JsonObject
    if (root == null) {
      if (reply.status == 401) throw AppException.Unauthorized()
      if (reply.status !in 200..299) throw AppException.Server("The server answered with an error (HTTP ${reply.status}).")
      throw AppException.Malformed()
    }
    val message = serverMessage(root)
    val success = root["success"].takeUnless { it is JsonNull }
    if (success == null && "result" !in root && message == null && reply.status in 200..299) throw AppException.Malformed()
    return Envelope(
      status = reply.status,
      success = reply.status in 200..299 && if (success != null) success.bool else "result" in root,
      result = root["result"],
      message = message,
    )
  }

  private fun parseJson(body: String): JsonElement? =
    try {
      // PHP can put a byte order mark in front.
      lenientJson.parseToJsonElement(body.removePrefix("\uFEFF"))
    } catch (_: SerializationException) {
      null
    }

  internal companion object {
    /** Identifies the client, not the user; the same for every install. */
    const val API_KEY = "VdapnkLG9EHsSmF8yeKcb4253RAuN6YX"

    // The version of the API client, not of the app.
    const val API_CLIENT_VERSION = "1.0.0"
    const val LANGUAGE = "en"
  }
}

private class Reply(val status: Int, val cfMitigated: String?, val contentType: String?, val body: String) {
  val isBotChallenge: Boolean
    get() =
      (status == 403 || status == 503) &&
        (cfMitigated.equals("challenge", ignoreCase = true) ||
          (body.contains("Just a moment", ignoreCase = true) &&
            (contentType.orEmpty().contains("html", ignoreCase = true) || body.trimStart().startsWith("<"))))
}

private class SentMarker : EventListener() {
  @Volatile
  var sent = false
    private set

  override fun requestHeadersStart(call: Call) {
    sent = true
  }
}

/** Keeps OkHttp from silently resending the body on its own. */
private class OneShotBody(private val body: RequestBody) : RequestBody() {
  override fun contentType() = body.contentType()

  override fun contentLength() = body.contentLength()

  override fun writeTo(sink: BufferedSink) = body.writeTo(sink)

  override fun isOneShot() = true
}

private suspend fun Call.await(): Reply = suspendCancellableCoroutine { continuation ->
  continuation.invokeOnCancellation { cancel() }
  enqueue(
    object : Callback {
      override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

      override fun onResponse(call: Call, response: Response) {
        val reply =
          try {
            response.use { Reply(it.code, it.header("cf-mitigated"), it.header("Content-Type"), it.body?.string().orEmpty()) }
          } catch (e: IOException) {
            continuation.resumeWithException(e)
            return
          }
        continuation.resume(reply)
      }
    }
  )
}

/** Where an error text sits was never seen live, so every usual place is tried. */
private fun serverMessage(root: JsonObject): String? {
  val candidates =
    sequenceOf("message", "msg", "error", "errors").map { root[it] } +
      sequenceOf(root["result"].takeIf { it.string != null }, root["result"]["message"], root["result"]["error"])
  return candidates
    .firstNotNullOfOrNull { candidate ->
      val text = candidate.string ?: candidate["message"].string ?: candidate.items.firstNotNullOfOrNull { it.string ?: it["message"].string ?: it.items.firstOrNull().string }
      text?.let { decodeEntities(it.replace(HTML_TAG, " ")).replace(WHITESPACE, " ").trim().take(300) }
        ?.takeIf { it.isNotEmpty() && it.toDoubleOrNull() == null && it.lowercase() !in setOf("true", "false") }
    }
}

private val HTML_TAG = Regex("<[^>]*>")
private val WHITESPACE = Regex("""\s+""")
