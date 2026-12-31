package wtf.mahdi.tv30nama.data.subtitles

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import wtf.mahdi.tv30nama.domain.AppException
import wtf.mahdi.tv30nama.domain.OnlineSubtitle
import wtf.mahdi.tv30nama.domain.SubtitleQuery
import wtf.mahdi.tv30nama.domain.TitleType

/** The SubDL v1 search protocol without any I/O. */
internal object SubDlSearch {
  class Item(
    val subtitle: OnlineSubtitle,
    /** SubDL's own code, e.g. "FA". */
    val languageCode: String,
    private val season: Int?,
    private val episode: Int?,
    private val episodeFrom: Int?,
    private val episodeEnd: Int?,
    private val fullSeason: Boolean,
  ) {
    fun covers(wantedSeason: Int, wantedEpisode: Int): Boolean =
      when {
        season != null && season != wantedSeason -> false
        fullSeason -> true
        episodeFrom != null && episodeEnd != null -> wantedEpisode in episodeFrom..episodeEnd
        else -> episode == null || episode == wantedEpisode
      }
  }

  // SubDL refuses names with these; a space matches its index where deleting would not.
  private val unsafeInTitle = Regex("[<>{}\\[\\]'\"`\u00B4\u2019;\\\\/]")
  private val spaces = Regex("\\s+")
  private val imdbId = Regex("tt\\d+")
  private val firstYear = Regex("\\d{4}")

  /** SubDL codes, the user's languages first. */
  fun languages(vararg preferred: String): List<String> =
    (preferred.map { it.trim().substringBefore('-').substringBefore('_').uppercase() }.filter { it.length == 2 } + "FA" + "EN")
      .distinct()

  fun parameters(query: SubtitleQuery, language: String, withEpisode: Boolean): Map<String, String> =
    buildMap {
      val imdb = query.imdbId?.trim()?.takeIf(imdbId::matches)
      if (imdb != null) {
        put("imdb_id", imdb)
      } else {
        put("film_name", query.title.replace(unsafeInTitle, " ").replace(spaces, " ").trim())
        query.year?.let(firstYear::find)?.let { put("year", it.value) }
      }
      put("type", if (query.type == TitleType.SERIES) "tv" else "movie")
      if (query.type == TitleType.SERIES) {
        query.season?.let { put("season_number", it.toString()) }
        if (withEpisode) query.episode?.let { put("episode_number", it.toString()) }
      }
      put("languages", language)
      put("subs_per_page", "30")
    }

  /** Error texts are our own: the server's could echo the request, which contains the key. */
  fun parse(code: Int, body: String): List<Item> {
    when (code) {
      401, 403 -> throw AppException.Server("SubDL refused the API key. Check it in Settings.")
      429 -> throw AppException.Server(SubDlClient.LIMIT_REACHED)
      in 500..599 -> throw AppException.Server("SubDL is not available right now. Try again later.")
    }
    val root =
      try {
        Json.parseToJsonElement(body) as? JsonObject
      } catch (_: SerializationException) {
        // The parser's message quotes the input.
        null
      }
    if (root == null) {
      throw if (code in 200..299) AppException.Malformed() else AppException.Server("SubDL search failed (error $code).")
    }
    if (root.text("status") == "false") {
      val nothingFound = "can't find" in "${root.text("error")} ${root.text("message")}".lowercase()
      if (nothingFound) return emptyList()
      throw AppException.Server("SubDL could not run this search.")
    }
    if (code !in 200..299) throw AppException.Server("SubDL search failed (error $code).")
    return (root["subtitles"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::item) }
  }

  private fun item(json: JsonObject): Item? {
    // The server adds the caller's API key as a query; it is put back only for the download.
    val url = json.text("url")?.substringBefore('?') ?: return null
    val language = languageCode(json) ?: return null
    val release =
      json.text("release_name")
        ?: (json["releases"] as? JsonArray)?.firstNotNullOfOrNull { (it as? JsonPrimitive)?.contentOrNull }
        ?: json.text("name")
        ?: return null
    return Item(
      subtitle =
        OnlineSubtitle(
          id = json.text("n_id") ?: url,
          releaseName = release,
          language = language.lowercase(),
          author = json.text("author"),
          url = url,
        ),
      languageCode = language,
      // SubDL writes 0 where it knows no number.
      season = json.number("season"),
      episode = json.number("episode"),
      episodeFrom = json.number("episode_from"),
      episodeEnd = json.number("episode_end"),
      fullSeason = json.text("full_season").let { it == "true" || it == "1" },
    )
  }

  private fun languageCode(json: JsonObject): String? {
    json.text("language")?.let { return it.uppercase() }
    val name = json.text("lang")?.lowercase() ?: return null
    return when {
      "farsi" in name || "persian" in name -> "FA"
      name == "english" -> "EN"
      name == "danish" -> "DA"
      name.length == 2 -> name.uppercase()
      else -> null
    }
  }

  private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

  private fun JsonObject.number(key: String): Int? = text(key)?.toIntOrNull()?.takeIf { it > 0 }
}
