package wtf.mahdi.tv30nama.data.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// The backend is PHP-like: a field can be missing, null, "", [] or a differently typed scalar.
// Nothing in here throws; a value of the wrong shape reads as null or empty.

internal val lenientJson = Json { isLenient = true }

internal operator fun JsonElement?.get(key: String): JsonElement? =
  (this as? JsonObject)?.get(key)?.takeUnless { it is JsonNull }

internal fun JsonElement?.at(vararg path: String): JsonElement? = path.fold(this) { element, key -> element[key] }

internal fun JsonElement?.first(vararg keys: String): JsonElement? = keys.firstNotNullOfOrNull { this[it] }

/** An array's items, or an object's values since PHP turns gappy arrays into objects. */
internal val JsonElement?.items: List<JsonElement>
  get() =
    when (this) {
      is JsonArray -> filterNot { it is JsonNull }
      is JsonObject -> values.filterNot { it is JsonNull }
      else -> emptyList()
    }

internal val JsonElement?.string: String?
  get() = (this as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

internal val JsonElement?.double: Double?
  get() = string?.toDoubleOrNull()?.takeIf { it.isFinite() }

/** The first whole number in a scalar, so "Season 2" and "02" both read as 2. */
internal val JsonElement?.int: Int?
  get() = string?.let { FIRST_NUMBER.find(it)?.value?.toIntOrNull() }

internal val JsonElement?.bool: Boolean
  get() = string?.lowercase() in TRUE_WORDS

/** Text of a plain scalar or of a { name | title | english | local | default } wrapper. */
internal val JsonElement?.text: String?
  get() =
    when (this) {
      is JsonObject -> TEXT_KEYS.firstNotNullOfOrNull { get(it).text }
      // Some plots arrive with their quotes still escaped.
      else -> string?.let { decodeEntities(it.replace("\\'", "'").replace("\\\"", "\"")) }
    }

internal val JsonElement?.webUrl: String?
  get() = string?.let { if (it.startsWith("//")) "https:$it" else it }?.takeIf { WEB_URL.containsMatchIn(it) }

internal fun decodeEntities(text: String): String =
  if ('&' !in text) text
  else
    ENTITY.replace(text) { match ->
      val body = match.groupValues[1]
      when {
        body.startsWith("#x", ignoreCase = true) -> body.drop(2).toIntOrNull(16).codePoint() ?: match.value
        body.startsWith("#") -> body.drop(1).toIntOrNull().codePoint() ?: match.value
        else -> NAMED_ENTITIES[body.lowercase()] ?: match.value
      }
    }

private fun Int?.codePoint(): String? =
  this?.takeIf { it > 0 && Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) }

private val FIRST_NUMBER = Regex("""\d+""")
private val WEB_URL = Regex("""^https?://[^\s/]+""", RegexOption.IGNORE_CASE)
private val ENTITY = Regex("""&(#[xX]?[0-9a-fA-F]+|[a-zA-Z]+);""")
private val TRUE_WORDS = setOf("true", "1", "yes")
private val TEXT_KEYS = listOf("name", "title", "english", "local", "default")
private val NAMED_ENTITIES =
  mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
    "ndash" to "–", "mdash" to "—", "hellip" to "…", "lsquo" to "‘", "rsquo" to "’",
    "ldquo" to "“", "rdquo" to "”", "laquo" to "«", "raquo" to "»", "zwnj" to "\u200c",
  )
