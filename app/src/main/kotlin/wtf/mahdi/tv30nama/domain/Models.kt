package wtf.mahdi.tv30nama.domain

import kotlinx.serialization.Serializable

enum class TitleType { MOVIE, SERIES }

/** URLs for one title's artwork. Use [ImageUrlSelector][wtf.mahdi.tv30nama.data.model.ImageUrlSelector] to pick one. */
data class ImageSet(
  val posterSmall: String? = null,
  val posterMedium: String? = null,
  val posterLarge: String? = null,
  val cover: String? = null,
)

data class TitleSummary(
  val id: String,
  /** English title when known, otherwise whatever the server sent. */
  val title: String,
  val localTitle: String? = null,
  val type: TitleType = TitleType.MOVIE,
  val year: String? = null,
  val plot: String? = null,
  val imdbRating: String? = null,
  val siteRating: String? = null,
  val genres: List<String> = emptyList(),
  val images: ImageSet = ImageSet(),
  /** How many seasons the server counts; null for movies or when unknown. */
  val seasons: Int? = null,
  /** "tt1234567" or null. */
  val imdbId: String? = null,
)

data class Person(val name: String, val role: String? = null, val imageUrl: String? = null)

data class TitleDetail(
  val summary: TitleSummary,
  /** "tt1234567" or null. */
  val imdbId: String? = null,
  val runtime: String? = null,
  val ageRating: String? = null,
  val countries: List<String> = emptyList(),
  val languages: List<String> = emptyList(),
  val cast: List<Person> = emptyList(),
  val crew: List<Person> = emptyList(),
  /** Lists the title is already in. */
  val lists: Set<UserListType> = emptySet(),
)

/** [browseSlug] is non-null when the row can be opened as a full grid. */
data class HomeRow(
  val id: String,
  val title: String,
  val items: List<TitleSummary>,
  val browseSlug: String? = null,
)

data class HomeFeed(val hero: List<TitleSummary>, val rows: List<HomeRow>)

data class ContinueItem(
  /** What the server expects for dismissing; the official app sends the title id. */
  val id: String,
  val title: TitleSummary,
  val season: Int? = null,
  val episode: Int? = null,
  /** Derived from a server-side percentage, so only [progress] is exact. */
  val positionMs: Long = 0,
  val durationMs: Long = 0,
) {
  val progress: Float
    get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

data class Page<T>(val items: List<T>, val page: Int, val hasMore: Boolean)

data class MenuEntry(val slug: String, val title: String)

enum class UserListType { WATCHLIST, FAVORITE, NOTIFY }

data class FilterOption(val title: String, val value: String)

/** One advanced-search parameter as the server describes it, e.g. key "genre". */
data class FilterGroup(
  val key: String,
  val title: String,
  val options: List<FilterOption>,
  /** Several choices narrow the result: a title must match all of them. */
  val multiSelect: Boolean = false,
)

data class UserAccount(
  val id: String,
  val name: String,
  val email: String? = null,
  /** Human-readable expiry exactly as the server gives it. */
  val expiry: String? = null,
  val canDownload: Boolean = false,
  val canStream: Boolean = false,
)

data class StreamServer(val id: String, val name: String)

data class QrLogin(val authCode: String, val url: String)

data class SubtitleTrack(
  val id: String,
  val label: String,
  /** BCP-47-ish language, e.g. "fa", "en". */
  val language: String,
  /** http(s) or file URL. */
  val url: String,
)

enum class SourceKind { DIRECT, HLS }

enum class SkipKind { INTRO, RECAP }

data class SkipRange(val kind: SkipKind, val startMs: Long, val endMs: Long)

data class PlayableSource(
  /** Stable for the same title across refetches; used in [PlayerArgs]. */
  val id: String,
  val kind: SourceKind,
  val url: String,
  /** Null for movies. */
  val season: Int? = null,
  val episode: Int? = null,
  /** Display label such as "2160p" or "Auto". */
  val quality: String,
  /** 2160, 1080...; 0 when unknown or adaptive. */
  val height: Int = 0,
  val hdr: Boolean = false,
  /** "HEVC", "H.264", "AV1" or null. */
  val codec: String? = null,
  val encoder: String? = null,
  val size: String? = null,
  val tags: List<String> = emptyList(),
  val persianSubtitle: Boolean = false,
  val subtitles: List<SubtitleTrack> = emptyList(),
  val skipRanges: List<SkipRange> = emptyList(),
  /** Progress-sync identity; only HLS sources have both. */
  val fileId: String? = null,
  val observerToken: String? = null,
  /** Server-side resume point, 0 when none. */
  val resumeMs: Long = 0,
)

data class EpisodeRef(val season: Int, val episode: Int)

/** What an outside episode database knows about a series; the 30nama API has neither counts nor runtimes. */
data class EpisodeGuide(
  /** Aired regular episodes and their seasons. */
  val seasonCount: Int,
  val episodeCount: Int,
  val runtimeMinutes: Map<EpisodeRef, Int> = emptyMap(),
)

/** Every playable source of one title, best first. */
data class PlaybackCatalog(val postId: String, val sources: List<PlayableSource>) {
  /** Ordered and distinct; empty for movies. */
  val episodes: List<EpisodeRef> =
    sources
      .mapNotNull { s -> if (s.season != null && s.episode != null) EpisodeRef(s.season, s.episode) else null }
      .distinct()
      .sortedWith(compareBy({ it.season }, { it.episode }))

  fun sourcesFor(episode: EpisodeRef?): List<PlayableSource> =
    if (episode == null) sources.filter { it.episode == null }
    else sources.filter { it.season == episode.season && it.episode == episode.episode }
}

/** [sourceId] null means "best source". */
@Serializable
data class PlayerArgs(
  val postId: String,
  val title: String,
  val season: Int? = null,
  val episode: Int? = null,
  val sourceId: String? = null,
)

data class OnlineSubtitle(
  val id: String,
  val releaseName: String,
  val language: String,
  val author: String? = null,
  /** Path or URL of the ZIP. */
  val url: String,
)

data class SubtitleQuery(
  val imdbId: String? = null,
  val title: String,
  val year: String? = null,
  val type: TitleType,
  val season: Int? = null,
  val episode: Int? = null,
)
