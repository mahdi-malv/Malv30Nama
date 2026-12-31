package wtf.mahdi.tv30nama.data.prefs

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Resume points as one JSON object, least recently saved first. */
internal object ResumePositions {
  const val MAX_ENTRIES = 300
  private const val WATCHED_FRACTION = 0.95

  fun key(postId: String, season: Int?, episode: Int?): String = "$postId|${season ?: ""}|${episode ?: ""}"

  fun decode(text: String?): Map<String, Long> =
    if (text.isNullOrEmpty()) emptyMap()
    else
      try {
        Json.decodeFromString<Map<String, Long>>(text)
      } catch (_: SerializationException) {
        emptyMap()
      } catch (_: IllegalArgumentException) {
        emptyMap()
      }

  fun encode(positions: Map<String, Long>): String = Json.encodeToString(positions)

  fun save(positions: Map<String, Long>, key: String, positionMs: Long, durationMs: Long): Map<String, Long> {
    val result = LinkedHashMap(positions)
    // Removed first so that a new save moves the entry to the recent end.
    result.remove(key)
    val finished = durationMs > 0 && positionMs >= durationMs * WATCHED_FRACTION
    if (positionMs > 0 && !finished) result[key] = positionMs
    val oldest = result.keys.iterator()
    while (result.size > MAX_ENTRIES) {
      oldest.next()
      oldest.remove()
    }
    return result
  }
}
