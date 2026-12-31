package wtf.mahdi.tv30nama.domain

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/** One file from `action/download`. [season] and [episode] are null for movies. */
data class DirectLink(
  val id: String?,
  val url: String,
  val season: Int? = null,
  val episode: Int? = null,
  val quality: String? = null,
  val encoder: String? = null,
  val size: String? = null,
  val tags: List<String> = emptyList(),
  val note: String? = null,
  val persianSubtitle: Boolean = false,
)

/** One playlist of an [HlsItem]; [audio] is "6ch", "2ch" or null for the default. */
data class HlsVariant(val label: String, val audio: String?, val url: String)

/** One movie or episode from `action/stream`. */
data class HlsItem(
  val fileId: String?,
  val token: String?,
  val season: Int? = null,
  val episode: Int? = null,
  val variants: List<HlsVariant>,
  val subtitles: List<SubtitleTrack> = emptyList(),
  val skipRanges: List<SkipRange> = emptyList(),
)

/** Where the server says the user stopped; [fileId] is an [HlsItem.fileId]. */
data class ResumePoint(val fileId: String?, val positionMs: Long)

/** Merges direct and HLS links into one list, best first. */
object SourceResolver {
  fun resolve(
    postId: String,
    direct: List<DirectLink>,
    hls: List<HlsItem>,
    resume: ResumePoint? = null,
  ): PlaybackCatalog {
    val resumed = resume?.let { point -> hls.firstOrNull { it.fileId == point.fileId } ?: hls.singleOrNull() }
    fun resumeFor(season: Int?, episode: Int?) =
      if (resumed != null && resumed.season == season && resumed.episode == episode) resume.positionMs else 0L

    val directSources =
      direct
        .filter { isPlayable(it.url) }
        .map { link ->
          // Direct links bring no subtitle files, so they borrow the stream's.
          val subtitles = hls.firstOrNull { it.season == link.season && it.episode == link.episode }?.subtitles.orEmpty()
          link.toRanked(resumeFor(link.season, link.episode), subtitles)
        }
        .sortedWith(BEST_FIRST)
        .map { it.source }
    val hlsSources =
      hls.flatMap { item ->
        item.variants
          .filter { isPlayable(it.url) }
          .map { it.toSource(item, resumeFor(item.season, item.episode)) }
          // Height 0 is the adaptive playlist.
          .sortedByDescending { if (it.height == 0) Int.MAX_VALUE else it.height }
      }
    return PlaybackCatalog(postId, withUniqueIds(directSources + hlsSources))
  }

  private class Ranked(val source: PlayableSource, val traits: Traits, val bytes: Double)

  private val BEST_FIRST: Comparator<Ranked> =
    compareByDescending<Ranked> { it.source.height }
      .thenByDescending { it.traits.dolbyVision || it.traits.hdr }
      .thenByDescending { it.traits.tenBit }
      .thenByDescending { it.source.codec == "HEVC" || it.source.codec == "AV1" }
      .thenByDescending { it.bytes }
      .thenByDescending { it.source.persianSubtitle }

  private fun DirectLink.toRanked(resumeMs: Long, subtitles: List<SubtitleTrack>): Ranked {
    val fileName = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
    val labels = (listOfNotNull(quality) + tags + listOfNotNull(encoder, note)).joinToString(" ")
    val traits = Traits.of("$labels $fileName")
    val height = height(quality) ?: height(tags.joinToString(" ")) ?: height(fileName) ?: 0
    val source =
      PlayableSource(
        // Links are signed and change, so the id is built from what describes the file.
        id = listOfNotNull("direct", id ?: slug(labels), episodeTag(season, episode)).joinToString(":"),
        kind = SourceKind.DIRECT,
        url = url,
        season = season,
        episode = episode,
        quality = if (height > 0) "${height}p" else quality ?: "Direct",
        height = height,
        hdr = traits.hdr || traits.dolbyVision,
        codec = traits.codec,
        encoder = encoder,
        size = size?.let(::readableSize),
        tags = (tags + traits.tags).distinctBy { it.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit) },
        persianSubtitle = persianSubtitle || subtitles.any { it.language == "fa" },
        subtitles = subtitles,
        resumeMs = resumeMs,
      )
    return Ranked(source, traits, bytes(size))
  }

  private fun HlsVariant.toSource(item: HlsItem, resumeMs: Long): PlayableSource {
    val height = height(label) ?: 0
    return PlayableSource(
      id = listOfNotNull("hls", item.fileId, episodeTag(item.season, item.episode), slug(label), audio).joinToString(":"),
      kind = SourceKind.HLS,
      url = url,
      season = item.season,
      episode = item.episode,
      quality = if (height > 0) "${height}p" else label,
      height = height,
      tags = listOfNotNull(audio),
      persianSubtitle = item.subtitles.any { it.language == "fa" },
      subtitles = item.subtitles,
      skipRanges = item.skipRanges,
      fileId = item.fileId,
      observerToken = item.token,
      resumeMs = resumeMs,
    )
  }

  private fun withUniqueIds(sources: List<PlayableSource>): List<PlayableSource> {
    val uses = mutableMapOf<String, Int>()
    return sources.map { source ->
      val use = uses.merge(source.id, 1, Int::plus)!!
      if (use == 1) source else source.copy(id = "${source.id}#$use")
    }
  }

  private fun episodeTag(season: Int?, episode: Int?) = if (episode == null) null else "s${season ?: 1}e$episode"

  private fun slug(text: String) = text.lowercase(Locale.ROOT).replace(NOT_WORD, "-").trim('-').ifEmpty { "file" }

  private fun isPlayable(url: String): Boolean =
    try {
      // Servers put raw spaces and brackets in file names, which URI rejects but players accept.
      val uri = URI(url.substringBefore('?').replace(UNSAFE, "_"))
      uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrEmpty()
    } catch (_: URISyntaxException) {
      false
    }

  /** 2160 for "2160p", "4K", "UHD" or "3840x1600"; null when the text names no resolution. */
  internal fun height(text: String?): Int? {
    val lower = text?.lowercase(Locale.ROOT) ?: return null
    LINES.find(lower)?.let { return it.groupValues[1].toInt() }
    if (FOUR_K.containsMatchIn(lower)) return 2160
    DIMENSIONS.find(lower)?.let { match ->
      val width = match.groupValues[1].toInt()
      return listOf(3800 to 2160, 2500 to 1440, 1900 to 1080, 1200 to 720).firstOrNull { width >= it.first }?.second ?: match.groupValues[2].toInt()
    }
    lower.trim().toIntOrNull()?.let { if (it in 144..4320) return it }
    return when {
      FULL_HD.containsMatchIn(lower) -> 1080
      PLAIN_HD.containsMatchIn(lower) -> 720
      else -> null
    }
  }

  private fun bytes(size: String?): Double {
    val match = SIZE.find(size?.lowercase(Locale.ROOT).orEmpty()) ?: return 0.0
    val value = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return 0.0
    return value * when (match.groupValues[2]) {
      "t" -> 1e12
      "g" -> 1e9
      "m" -> 1e6
      "k" -> 1e3
      else -> 1.0
    }
  }

  private fun readableSize(size: String): String {
    val bytes = size.toLongOrNull()?.takeIf { it >= 1_000_000 } ?: return size
    return if (bytes >= 1_000_000_000) String.format(Locale.ROOT, "%.1f GB", bytes / 1e9) else "${bytes / 1_000_000} MB"
  }

  private class Traits(val hdr: Boolean, val dolbyVision: Boolean, val tenBit: Boolean, val codec: String?) {
    val tags = listOfNotNull("Dolby Vision".takeIf { dolbyVision }, "HDR".takeIf { hdr }, "10-bit".takeIf { tenBit })

    companion object {
      fun of(text: String): Traits {
        val lower = text.lowercase(Locale.ROOT)
        return Traits(
          hdr = HDR.containsMatchIn(lower),
          dolbyVision = DOLBY_VISION.containsMatchIn(lower),
          tenBit = TEN_BIT.containsMatchIn(lower),
          codec =
            when {
              HEVC.containsMatchIn(lower) -> "HEVC"
              AV1.containsMatchIn(lower) -> "AV1"
              AVC.containsMatchIn(lower) -> "H.264"
              else -> null
            },
        )
      }
    }
  }

  // File names separate words with dots and underscores, so \b is not enough.
  private fun word(pattern: String) = Regex("(?<![a-z0-9])(?:$pattern)(?![a-z0-9])")

  private val FOUR_K = word("4k|uhd|2160")
  private val LINES = Regex("""(?<!\d)(\d{3,4})[pi](?![a-z0-9])""")
  private val DIMENSIONS = Regex("""(?<!\d)(\d{3,4})\s?[x×]\s?(\d{3,4})(?!\d)""")
  private val FULL_HD = word("full ?hd|fhd")
  private val PLAIN_HD = word("hd")
  private val HDR = word("""hdr(?:10)?(?:\+|plus)?|hlg""")
  private val DOLBY_VISION = word("dv|dovi|dolby[ ._-]?vision")
  private val TEN_BIT = word("10[ ._-]?bits?")
  private val HEVC = word("[xh][ ._]?265|hevc")
  private val AVC = word("[xh][ ._]?264|avc")
  private val AV1 = word("av1")
  private val SIZE = Regex("""(\d+(?:[.,]\d+)?)\s*([tgmk]?)""")
  private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")
  private val UNSAFE = Regex("""[^A-Za-z0-9:/._~%@-]""")
}
