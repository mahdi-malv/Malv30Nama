package wtf.mahdi.tv30nama.player

import java.net.URLDecoder
import java.util.Locale
import wtf.mahdi.tv30nama.domain.OnlineSubtitle
import wtf.mahdi.tv30nama.domain.PlayableSource
import wtf.mahdi.tv30nama.domain.SubtitleTrack

/** Where a subtitle shows. [SECOND] sits below [PRIMARY]. */
enum class SubtitleSlot { PRIMARY, SECOND }

val SubtitleSlot.other: SubtitleSlot
  get() = if (this == SubtitleSlot.PRIMARY) SubtitleSlot.SECOND else SubtitleSlot.PRIMARY

sealed interface SubtitlePick {
  /** [key] names a [TrackOption]. */
  data class Embedded(val key: String) : SubtitlePick
  data class Separate(val track: SubtitleTrack) : SubtitlePick
}

/**
 * Fills as many slots as the source allows. The player decodes one embedded track at a time, so with two
 * languages one may have to come from a file. [preferEmbedded] is for direct files, whose own tracks fit
 * their timing. Slots nothing fits are left out.
 */
fun planSubtitles(
  wanted: Map<SubtitleSlot, String>,
  embedded: List<TrackOption>,
  separate: List<SubtitleTrack>,
  preferEmbedded: Boolean,
): Map<SubtitleSlot, SubtitlePick> {
  fun picks(language: String): List<SubtitlePick?> {
    val matching = embedded.filter { it.supported && matchesLanguage(it.language, it.detail, language) }
    // Forced tracks translate only signs and foreign speech.
    val inside = (matching.firstOrNull { it.detail?.contains("Forced") != true } ?: matching.firstOrNull())
      ?.let { SubtitlePick.Embedded(it.key) }
    val file = separate.firstOrNull { matchesLanguage(it.language, it.label, language) }?.let(SubtitlePick::Separate)
    return (if (preferEmbedded) listOfNotNull(inside, file) else listOfNotNull(file, inside)) + null
  }
  val first = wanted[SubtitleSlot.PRIMARY]?.let(::picks) ?: listOf(null)
  val second = wanted[SubtitleSlot.SECOND]?.let(::picks) ?: listOf(null)
  // Best choices come first, and maxBy keeps the first of equals.
  val (primary, below) =
    first
      .flatMap { a -> second.map { b -> a to b } }
      .filterNot { (a, b) -> a is SubtitlePick.Embedded && b is SubtitlePick.Embedded }
      .maxBy { (a, b) -> listOfNotNull(a, b).size }
  return buildMap {
    primary?.let { put(SubtitleSlot.PRIMARY, it) }
    below?.let { put(SubtitleSlot.SECOND, it) }
  }
}

/** Everything about the file that a release name could mention. */
fun PlayableSource.releaseHints(): String {
  val file = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
  val name = try { URLDecoder.decode(file, "UTF-8") } catch (_: IllegalArgumentException) { file }
  return (listOfNotNull(encoder, quality, codec, name) + tags).joinToString(" ")
}

/**
 * Picks one subtitle per slot whose release best fits the playing file ([source]), the subtitle already
 * showing ([partner]) and, for two slots, each other: the same release means the same timing.
 */
fun pickReleases(
  candidates: Map<SubtitleSlot, List<OnlineSubtitle>>,
  source: String,
  partner: String? = null,
  title: String = "",
): Map<SubtitleSlot, OnlineSubtitle> {
  val ignored = releaseTokens(title)
  val sourceTokens = releaseTokens(source) - ignored
  val partnerTokens = partner?.let { releaseTokens(it) - ignored }.orEmpty()

  class Candidate(val item: OnlineSubtitle) {
    val tokens = releaseTokens(item.releaseName) - ignored
    val score = similarity(tokens, sourceTokens) + similarity(tokens, partnerTokens)
  }
  val first = candidates[SubtitleSlot.PRIMARY].orEmpty().map(::Candidate)
  val second = candidates[SubtitleSlot.SECOND].orEmpty().map(::Candidate)
  if (first.isEmpty() || second.isEmpty()) {
    val slot = if (second.isEmpty()) SubtitleSlot.PRIMARY else SubtitleSlot.SECOND
    return (first + second).maxByOrNull { it.score }?.let { mapOf(slot to it.item) }.orEmpty()
  }
  val (a, b) =
    first.flatMap { a -> second.map { b -> a to b } }.maxBy { (a, b) -> a.score + b.score + similarity(a.tokens, b.tokens) }
  return mapOf(SubtitleSlot.PRIMARY to a.item, SubtitleSlot.SECOND to b.item)
}

private fun similarity(a: Set<String>, b: Set<String>): Int {
  val shared = a.intersect(b).sumOf { token ->
    when {
      token in media -> MEDIA_WEIGHT
      token in codecs || resolution.matches(token) -> 1
      else -> 2
    }
  }
  // A broadcast and a disc are cut differently, so two names that disagree are worse than one that is silent.
  val mediaA = a.intersect(media)
  val mediaB = b.intersect(media)
  val conflict = mediaA.isNotEmpty() && mediaB.isNotEmpty() && mediaA.intersect(mediaB).isEmpty()
  return if (conflict) shared - MEDIA_WEIGHT else shared
}

private fun releaseTokens(name: String): Set<String> =
  name.lowercase(Locale.ROOT).split(separators).filter { it.isNotEmpty() && it !in noise }.mapTo(HashSet()) { synonyms[it] ?: it }

private const val MEDIA_WEIGHT = 4
private val separators = Regex("[^\\p{L}\\p{N}]+")
private val resolution = Regex("\\d{3,4}p")
private val media = setOf("bluray", "web", "hdtv", "dvd")
private val codecs = setOf("avc", "hevc", "av1")
private val noise = setOf("mkv", "mp4", "m3u8", "srt", "zip", "dl", "h", "x", "the", "a", "ray", "auto", "master", "index", "playlist")
private val synonyms =
  mapOf(
    "blu" to "bluray", "brrip" to "bluray", "bdrip" to "bluray", "bd" to "bluray", "bdremux" to "bluray",
    "webdl" to "web", "webrip" to "web", "dvdrip" to "dvd", "hdtvrip" to "hdtv",
    "x264" to "avc", "h264" to "avc", "264" to "avc", "x265" to "hevc", "h265" to "hevc", "265" to "hevc",
  )
