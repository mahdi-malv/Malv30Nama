package wtf.mahdi.tv30nama.data.api

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import wtf.mahdi.tv30nama.domain.AppException
import wtf.mahdi.tv30nama.domain.ContinueItem
import wtf.mahdi.tv30nama.domain.DirectLink
import wtf.mahdi.tv30nama.domain.FilterGroup
import wtf.mahdi.tv30nama.domain.FilterOption
import wtf.mahdi.tv30nama.domain.HlsItem
import wtf.mahdi.tv30nama.domain.HlsVariant
import wtf.mahdi.tv30nama.domain.HomeFeed
import wtf.mahdi.tv30nama.domain.HomeRow
import wtf.mahdi.tv30nama.domain.ImageSet
import wtf.mahdi.tv30nama.domain.MenuEntry
import wtf.mahdi.tv30nama.domain.Page
import wtf.mahdi.tv30nama.domain.Person
import wtf.mahdi.tv30nama.domain.QrLogin
import wtf.mahdi.tv30nama.domain.ResumePoint
import wtf.mahdi.tv30nama.domain.SkipKind
import wtf.mahdi.tv30nama.domain.SkipRange
import wtf.mahdi.tv30nama.domain.StreamServer
import wtf.mahdi.tv30nama.domain.SubtitleTrack
import wtf.mahdi.tv30nama.domain.TitleDetail
import wtf.mahdi.tv30nama.domain.TitleSummary
import wtf.mahdi.tv30nama.domain.TitleType
import wtf.mahdi.tv30nama.domain.UserAccount
import wtf.mahdi.tv30nama.domain.UserListType

// Maps `result` elements to the domain. Field names come from the official app's code; no live
// answer was available, so items that lack the essentials are skipped and only an unusable top level is an error.

/** [this] when it can hold data. PHP sends "" or [] for "nothing", which is fine; null or a number is not. */
internal fun JsonElement.orMalformed(): JsonElement =
  if (this is JsonObject || this is JsonArray || (this is JsonPrimitive && this !is JsonNull && string == null)) this
  else throw AppException.Malformed()

// region Titles

internal val JsonElement?.posts: List<JsonElement>
  get() = if (this is JsonArray) items else first("posts", "post", "items").items

internal val JsonElement?.isFreeToStream: Boolean
  get() = at("options", "free_stream").bool

internal fun titleSummary(json: JsonElement?): TitleSummary? {
  val id = json.first("id", "post_id").string ?: return null
  val info = json["info"]
  val year = info["year"].string ?: json["year"].string
  val names = json["title"]
  val local = names["local"].text
  val title = (names["english"].text ?: local ?: names.text)?.withoutYear(year) ?: return null
  return TitleSummary(
    id = id,
    title = title,
    localTitle = local?.takeIf { it != title },
    type = titleType(json, info["seasons"]),
    year = year,
    plot = json["plot"].let { it["english"].text ?: it["local"].text ?: it.text },
    imdbRating = rating(json.at("score", "imdb")),
    siteRating = rating(json.at("score", "30nama")),
    genres = names(json["genre"]),
    images = imageSet(json["image"]),
    seasons = (info["seasons"].int ?: info["seasons"].items.size).takeIf { it > 0 },
    imdbId = titleImdbId(json),
  )
}

private fun titleImdbId(json: JsonElement?): String? =
  listOf("imdb_id", "imdb", "info", "score", "seo").firstNotNullOfOrNull { imdbId(json[it]) }

/** The backend appends the year to English titles; cards show it separately. */
private fun String.withoutYear(year: String?): String {
  if (year == null) return this
  val name = substringBeforeLast(' ', "")
  return if (name.isNotBlank() && substringAfterLast(' ').trim('(', ')') == year) name.trimEnd() else this
}

private fun titleType(json: JsonElement?, seasons: JsonElement?): TitleType {
  // Anime can be either, so the explicit flag wins over any type name.
  json.at("options", "is_series")?.let { return if (it.bool) TitleType.SERIES else TitleType.MOVIE }
  val type = (json.at("options", "title_type") ?: json["post_type"]).string.orEmpty().lowercase()
  val series = "series" in type || "serial" in type || type == "tv" || (seasons.int ?: seasons.items.size) > 0
  return if (series) TitleType.SERIES else TitleType.MOVIE
}

/** Ratings are `{ score }` objects; 0 means "not rated". */
private fun rating(json: JsonElement?): String? {
  val value = (json["score"] ?: json).string ?: return null
  return value.takeIf { it.toDoubleOrNull() != 0.0 }
}

private fun names(json: JsonElement?): List<String> =
  (if (json is JsonObject && json.text != null) listOfNotNull(json.text) else json.items.mapNotNull { it.text }.ifEmpty { listOfNotNull(json.string) })
    .distinct()

internal fun imageSet(json: JsonElement?): ImageSet {
  val poster = json["poster"]
  // The Android build of the official app reads the webp branch.
  fun size(name: String) = poster.at("webp", name).webUrl ?: poster.at("jpg", name).webUrl ?: poster[name].webUrl
  return ImageSet(
    posterSmall = size("small") ?: size("thumb"),
    posterMedium = size("medium"),
    posterLarge = size("large") ?: size("full") ?: poster["webp"].webUrl ?: poster["jpg"].webUrl ?: poster.webUrl,
    cover = json["cover"].let { anyUrl(it["webp"]) ?: anyUrl(it["jpg"]) ?: anyUrl(it) },
  )
}

private fun anyUrl(json: JsonElement?): String? =
  json.webUrl ?: listOf("large", "full", "medium", "small", "thumb").firstNotNullOfOrNull { json[it].webUrl }

internal fun titlePage(json: JsonElement, requestedPage: Int): Page<JsonElement> {
  val posts = json.orMalformed().posts
  val page = json["page"].int ?: requestedPage
  val pages = json["pages"].int
  // Without a page count, a short page is taken for the last one.
  val hasMore = posts.isNotEmpty() && if (pages != null) page < pages else json is JsonObject && posts.size >= 10
  return Page(posts, page, hasMore)
}

internal fun titleDetail(json: JsonElement, postId: String): TitleDetail {
  if (json !is JsonObject) throw AppException.Malformed()
  val summary = titleSummary(if (json.first("id", "post_id").string == null) JsonObject(json + ("id" to JsonPrimitive(postId))) else json)
  val info = json["info"]
  return TitleDetail(
    summary = summary ?: throw AppException.Malformed(),
    imdbId = titleImdbId(json),
    runtime = info["time"].let { it["default"].string ?: it.string }?.let { if (it.toDoubleOrNull() != null) "$it min" else it }?.takeIf { it != "0 min" },
    ageRating = info["age"].text,
    countries = names(json["country"]),
    languages = json["language"].let { if (it["primary"] != null) it.items.flatMap(::names).distinct() else names(it) },
    cast = json["cast"].items.mapNotNull { person(it, it["as"].text) },
    crew = crew(json["crew"]),
  )
}

private fun imdbId(json: JsonElement?): String? =
  when (json) {
    is JsonObject, is JsonArray -> json.items.firstNotNullOfOrNull(::imdbId)
    else -> json.string?.let { IMDB_ID.find(it)?.value }
  }

private fun person(json: JsonElement?, role: String?): Person? {
  val name = json.text ?: return null
  val images = imageSet(json["image"])
  return Person(name, role, images.posterMedium ?: images.posterSmall ?: images.posterLarge ?: anyUrl(json["image"]))
}

/** `{ director: [..], creator: [..] }`, or a plain list. */
private fun crew(json: JsonElement?): List<Person> =
  if (json is JsonObject)
    json.entries.flatMap { (role, people) ->
      val label = role.humanized()
      if (people is JsonObject && people.text != null) listOfNotNull(person(people, label)) else people.items.mapNotNull { person(it, label) }
    }
  else json.items.mapNotNull { person(it, it.first("as", "role", "job").text) }

private fun String.humanized(): String = replace('_', ' ').replace('-', ' ').trim().replaceFirstChar { it.uppercase() }

/** `action/user_mylist`: every list carries the ids of its titles in `post`. */
internal fun listsContaining(postId: String, myList: JsonElement): Set<UserListType> =
  UserListType.entries.filterTo(mutableSetOf()) { type ->
    myList[type.group].let { it.first("post", "posts") ?: it }.items.any { (it.string ?: it.first("id", "post_id").string) == postId }
  }

internal val UserListType.group: String
  get() =
    when (this) {
      UserListType.WATCHLIST -> "watchlist"
      UserListType.FAVORITE -> "favorite"
      UserListType.NOTIFY -> "notify"
    }

// endregion

// region Home, menu, filters, account

private class RowSpec(val key: String, val title: String, val slug: String?)

private val HOME_ROWS =
  listOf(
    RowSpec("new_releases", "New releases", "new-releases"),
    RowSpec("suggested", "Suggested", "suggested"),
    RowSpec("top_10", "Top 10", null),
    RowSpec("movies", "Movies", "movies"),
    RowSpec("series", "Series", "series"),
    RowSpec("anime", "Anime", "anime"),
  )

internal fun homeFeed(json: JsonElement): HomeFeed {
  val home = json.orMalformed()
  return HomeFeed(
    hero = home["hero_header"].posts.mapNotNull(::titleSummary).distinctBy { it.id },
    rows =
      HOME_ROWS.mapNotNull { row ->
        // Compose keys rows by id, so a title may appear once per row.
        val items = home[row.key].posts.mapNotNull(::titleSummary).distinctBy { it.id }
        if (items.isEmpty()) null else HomeRow(row.key, row.title, items, row.slug)
      },
  )
}

internal fun menuEntries(json: JsonElement): List<MenuEntry> {
  val menu = json.orMalformed()
  return (menu["categories"].items + menu["genres"].items)
    .mapNotNull { entry ->
      val slug = entry["slug"].string ?: return@mapNotNull null
      // Announced titles have nothing to play; the official app hides the entry as well.
      if (slug == "coming-soon") null else MenuEntry(slug, entry.text ?: slug.humanized())
    }
    .distinctBy { it.slug }
}

internal fun continueItem(json: JsonElement): ContinueItem? {
  val title = titleSummary(json) ?: return null
  val data = json["data"]
  // The server only tells a percentage. Without a runtime the times are nominal and just carry it.
  val runtimeMs = json.at("info", "time").let { it["default"] ?: it }.double?.takeIf { it > 0 }?.let { (it * 60_000).toLong() }
  val durationMs = runtimeMs ?: 100_000L
  val percent = (data["progress"].string?.trimEnd('%')?.toDoubleOrNull() ?: 0.0).coerceIn(0.0, 100.0)
  return ContinueItem(
    id = title.id,
    title = title,
    season = data["season"].int?.takeIf { it > 0 },
    episode = data["episode"].int?.takeIf { it > 0 },
    positionMs = (durationMs * percent / 100).toLong(),
    durationMs = if (percent > 0) durationMs else 0,
  )
}

/** Each key holds scalars (`age`, `encoder`) or `{ name, value }` objects. */
internal fun filterGroups(json: JsonElement): List<FilterGroup> {
  val parameters = (json.orMalformed() as? JsonObject).orEmpty()
  val groups = (parameters - IGNORED_FILTERS).mapNotNull { (key, values) -> filterGroup(key, values) }
  val year = parameters["max_year"].int?.let(::yearFilter)
  return (groups + listOfNotNull(year)).sortedBy { group -> FILTER_ORDER.indexOf(group.key).let { if (it < 0) FILTER_ORDER.size else it } }
}

/** The server gives only the range, and takes `min_year` as a single value. */
private fun yearFilter(latest: Int): FilterGroup {
  val starts = (listOf(latest, latest - 1, latest - 4) + (latest / 10 * 10 downTo 1980 step 10)).distinct().sortedDescending()
  return FilterGroup("min_year", "Year", starts.map { FilterOption(if (it == latest) "$it" else "$it or later", "$it") })
}

private fun filterGroup(key: String, values: JsonElement): FilterGroup? {
  val options =
    values.items.mapNotNull { option ->
      if (option is JsonPrimitive) option.text?.let { FilterOption(it, option.string ?: it) }
      else {
        val value = option.first("value", "slug", "id")
        // "All" comes with an empty value and means the same as choosing nothing.
        if (value != null && value.string == null) null
        else option.text?.let { title -> FilterOption(title, value.string ?: title) }
      }
    }
  if (options.isEmpty()) return null
  return FilterGroup(key, FILTER_TITLES[key] ?: key.humanized(), options.distinctBy { it.value }, multiSelect = key == "genre")
}

/**
 * `parameters` of `action/advanced_search`. Observed live: genre and type only work as lists, all
 * other keys only as single values; the wrong form is ignored or finds nothing.
 */
internal fun filterParameters(chosen: Map<String, List<String>>): JsonObject =
  JsonObject(
    chosen.filterValues { it.isNotEmpty() }.mapValues { (key, values) ->
      if (key in LIST_FILTERS) JsonArray(values.map(::JsonPrimitive)) else JsonPrimitive(values.first())
    }
  )

private val LIST_FILTERS = setOf("genre", "type")
// Offered by the server, but changes nothing in either form.
private val IGNORED_FILTERS = setOf("quality")
private val FILTER_ORDER = listOf("genre", "type", "min_year", "imdb_rate", "country", "language", "age", "stream", "x265", "3D", "channel", "encoder")
private val FILTER_TITLES = mapOf("imdb_rate" to "IMDb rating", "age" to "Age rating", "stream" to "Streaming available", "x265" to "x265", "3D" to "3D")

internal fun userAccount(json: JsonElement): UserAccount? {
  val id = json["user_id"].string ?: return null
  val expire = json["user_expire"]
  return UserAccount(
    id = id,
    name = json["user_name"].text ?: json["user_email"].string ?: "User $id",
    email = json["user_email"].string,
    expiry = expire["days"].string?.let { if (it == "1") "1 day" else "$it days" } ?: expire.text,
    canDownload = json["user_allowed_to_download"].bool,
    canStream = json["user_allowed_to_stream"].bool,
  )
}

/** Password login is an SDK `User` with `user_session`; QR login answers with `token`. */
internal fun sessionToken(json: JsonElement?): String? = json.first("user_session", "token").string

internal fun qrLogin(json: JsonElement): QrLogin? {
  val code = json["code"].string ?: return null
  return QrLogin(authCode = code, url = json["url"].webUrl ?: return null)
}

internal fun streamServers(json: JsonElement): List<StreamServer> =
  json.orMalformed().let { it["servers"] ?: it }.let { list ->
    if (list is JsonObject) list.entries.mapNotNull { (key, server) -> streamServer(server, key) } else list.items.mapNotNull { streamServer(it, null) }
  }.distinctBy { it.id }

private fun streamServer(json: JsonElement, key: String?): StreamServer? {
  val name = json.text
  val id = json.first("id", "slug", "value", "key", "host").string ?: key ?: name ?: return null
  return StreamServer(id, name ?: id)
}

// endregion

// region Playback

internal fun resumePoint(stream: JsonElement): ResumePoint? {
  val point = stream["continue_watching"]
  val seconds = point["time"].let { clockMs(it.string) } ?: return null
  return ResumePoint(point["file_id"].string, seconds).takeIf { seconds > 0 }
}

internal fun hlsItems(stream: JsonElement): List<HlsItem> {
  val hls = stream.orMalformed()["hls"]
  val entries = if (hls["file"] != null) listOf(hls) else hls.items
  return entries.mapNotNull { entry ->
    val info = entry["info"]
    val options = entry["options"]
    val file = entry["file"]
    val variants = hlsVariants(file["m3u8"])
    if (variants.isEmpty()) return@mapNotNull null
    val episode = (info["episode_number"] ?: info["episode"]).int?.takeIf { it > 0 }
    HlsItem(
      fileId = info["file_id"].string,
      token = options["token"].string,
      season = if (episode == null) null else info["season"].int ?: 1,
      episode = episode,
      variants = variants,
      subtitles = subtitles(file["subtitle"], info["file_id"].string),
      skipRanges =
        listOfNotNull(
          skipRange(SkipKind.RECAP, options["previously_start"], options["previously_end"]),
          skipRange(SkipKind.INTRO, options["intro_start"], options["intro_end"]),
        ),
    )
  }
}

/** `[{ label: "Auto", default: url, "6ch": url, "2ch": url }]`. */
private fun hlsVariants(json: JsonElement?): List<HlsVariant> {
  json.webUrl?.let { return listOf(HlsVariant("Auto", null, it)) }
  return json.items
    .flatMap { quality ->
      val label = quality["label"].string ?: "Auto"
      if (quality is JsonObject) {
        val audio = quality.keys.sortedBy { it != "default" }
        audio.mapNotNull { key -> quality[key].webUrl?.let { HlsVariant(label, key.takeIf { it in AUDIO_LAYOUTS }, it) } }
      } else listOfNotNull(quality.webUrl?.let { HlsVariant(label, null, it) })
    }
    .distinctBy { it.url }
}

/** `{ fa: url, en: url }`, WebVTT. */
private fun subtitles(json: JsonElement?, fileId: String?): List<SubtitleTrack> {
  val tracks =
    if (json is JsonObject) json.entries.map { (language, value) -> language to value }
    else json.items.mapNotNull { item -> item.first("language", "lang", "code").string?.let { it to item } }
  return tracks.mapNotNull { (language, value) ->
    val url = value.webUrl ?: value.first("url", "file", "src").webUrl ?: return@mapNotNull null
    val code = language.lowercase()
    SubtitleTrack(
      id = "${fileId.orEmpty()}:$code",
      label = value["label"].string ?: LANGUAGE_NAMES[code] ?: language,
      language = code,
      url = url,
    )
  }
}

private fun skipRange(kind: SkipKind, start: JsonElement?, end: JsonElement?): SkipRange? {
  val from = clockMs(start.string) ?: return null
  val to = clockMs(end.string) ?: return null
  return if (to > from) SkipRange(kind, from, to) else null
}

/** "HH:MM:SS", "MM:SS" or plain seconds. */
internal fun clockMs(text: String?): Long? {
  val parts = text?.split(':')?.map { it.trim().toDoubleOrNull() ?: return null } ?: return null
  if (parts.size > 3 || parts.any { !it.isFinite() || it < 0 }) return null
  return (parts.fold(0.0) { total, part -> total * 60 + part } * 1000).toLong()
}

/**
 * Finds every object that carries a link, however deep. The official TV app never calls
 * `action/download`, so only the SDK's field names are certain; children inherit scalars such as
 * the season or quality of the objects around them.
 */
internal fun directLinks(download: JsonElement): List<DirectLink> {
  download.orMalformed()
  val found = mutableListOf<DirectLink>()
  fun visit(json: JsonElement, inherited: Map<String, JsonElement>) {
    when (json) {
      is JsonArray -> json.forEach { visit(it, inherited) }
      is JsonObject -> {
        val scalars = inherited + json.filterValues { it is JsonPrimitive && it !is JsonNull } + json.filterKeys { it == "tags" }
        // A lone "url" could be a web page, so it only counts next to something that describes a file.
        val keys = if (FILE_KEYS.any { it in scalars }) LINK_KEYS + "url" else LINK_KEYS
        val key = keys.firstOrNull { json[it].items.isNotEmpty() || json[it].webUrl != null }
        if (key != null) found += rowLinks(JsonObject(scalars), json[key])
        json.forEach { (name, child) -> if (name != key && name !in NON_LINK_KEYS) visit(child, scalars) }
      }
      else -> Unit
    }
  }
  visit(download, emptyMap())
  return found.distinctBy { it.url }
}

private class LinkRef(val url: String, val key: String?, val index: Int, val siblings: Int, val season: Int?, val episode: Int?)

private fun rowLinks(row: JsonObject, link: JsonElement?): List<DirectLink> {
  val rowSeason = (row["season_int"].int ?: row["season"].int ?: row["season_name"].int)?.takeIf { it > 0 }
  val first = row["first_episode"].int
  val last = row["last_episode"].int
  return linkRefs(link).mapNotNull { ref ->
    val inUrl = EPISODE_IN_URL.find(ref.url)
    val season = ref.season ?: rowSeason ?: inUrl?.groupValues?.get(1)?.toIntOrNull()
    val episode =
      ref.episode
        ?: row.first("episode", "episode_number").int
        ?: inUrl?.groupValues?.get(2)?.toIntOrNull()
        ?: ref.key?.toIntOrNull()?.takeIf { first != null && last != null && it in first..last && first > 0 }
        ?: if (first != null && last != null && ref.siblings == last - first + 1) first + ref.index else null
    val isSeries = season != null || episode != null || first != null && first > 0
    // A season pack that can't be told apart would only play the wrong episode.
    if (isSeries && (episode == null || episode <= 0)) return@mapNotNull null
    DirectLink(
      id = row["id"].string,
      url = ref.url,
      season = if (isSeries) season ?: 1 else null,
      episode = episode.takeIf { isSeries },
      quality = row["quality"].text,
      encoder = row["encoder"].text,
      size = row["size"].string,
      tags = names(row["tags"]).flatMap { it.split(',', '|') }.map { it.trim() }.filter { it.isNotEmpty() },
      note = row["note"].text,
      persianSubtitle = row["persian_subtitle"].bool,
    )
  }
}

private fun linkRefs(link: JsonElement?): List<LinkRef> =
  when (link) {
    is JsonArray, is JsonObject -> {
      val own = URL_KEYS.firstNotNullOfOrNull { link[it].webUrl }
      if (own != null) listOf(ref(link, own, null, 0, 1))
      else {
        val children =
          if (link is JsonObject) link.entries.map { (key, value) -> key to value } else link.items.map { null to it }
        children.flatMapIndexed { index, (key, child) ->
          val url = child.webUrl ?: URL_KEYS.firstNotNullOfOrNull { child[it].webUrl }
          if (url != null) listOf(ref(child, url, key, index, children.size)) else linkRefs(child)
        }
      }
    }
    else -> listOfNotNull(link.webUrl?.let { ref(null, it, null, 0, 1) })
  }

private fun ref(json: JsonElement?, url: String, key: String?, index: Int, siblings: Int) =
  LinkRef(url, key, index, siblings, json.first("season_int", "season").int, json.first("episode_number", "episode", "episode_int").int)

private val IMDB_ID = Regex("""\btt\d{6,10}\b""")
private val EPISODE_IN_URL = Regex("""(?<![a-z0-9])s(\d{1,2})[ ._-]?e(\d{1,4})(?!\d)""", RegexOption.IGNORE_CASE)
private val AUDIO_LAYOUTS = setOf("6ch", "2ch")
private val LANGUAGE_NAMES = mapOf("fa" to "Persian", "en" to "English")
private val LINK_KEYS = listOf("link", "links", "src")
private val FILE_KEYS = listOf("quality", "encoder", "size", "episode")
private val URL_KEYS = listOf("url", "link", "src", "file", "href", "download")
private val NON_LINK_KEYS = setOf("image", "info", "seo", "subtitle", "post", "vast2")

// endregion
