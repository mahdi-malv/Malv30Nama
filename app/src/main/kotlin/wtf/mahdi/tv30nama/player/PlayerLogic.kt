package wtf.mahdi.tv30nama.player

import java.util.Locale
import kotlin.math.abs
import wtf.mahdi.tv30nama.domain.EpisodeRef
import wtf.mahdi.tv30nama.domain.PlayableSource
import wtf.mahdi.tv30nama.domain.PlaybackCatalog
import wtf.mahdi.tv30nama.domain.PlayerArgs
import wtf.mahdi.tv30nama.domain.SkipKind
import wtf.mahdi.tv30nama.domain.SourceKind

const val SUBTITLE_OFFSET_STEP_MS = 250L
const val SUBTITLE_OFFSET_MAX_MS = 5_000L
private const val NEXT_EPISODE_WINDOW_MS = 60_000L

/** Collects key presses into one target, so that holding a key causes a single seek at the end. */
class SeekAccumulator {
  var target: Long? = null
    private set

  private var holdStartMs = 0L
  private var lastStepMs = 0L

  fun press(forward: Boolean, repeat: Boolean, nowMs: Long, positionMs: Long, durationMs: Long): Long {
    val base = target ?: positionMs
    if (!repeat) holdStartMs = nowMs
    // Remotes repeat about 20 times a second; without this limit a short hold would jump minutes.
    else if (nowMs - lastStepMs < REPEAT_INTERVAL_MS) return base
    lastStepMs = nowMs
    val step = stepFor(if (repeat) nowMs - holdStartMs else 0)
    // Stops short of the end so that seeking never finishes the video by accident.
    val max = if (durationMs > 0) maxOf(base, durationMs - END_MARGIN_MS) else Long.MAX_VALUE
    return (if (forward) base + step else base - step).coerceIn(0, max).also { target = it }
  }

  fun take(): Long? = target.also { target = null }

  companion object {
    private const val REPEAT_INTERVAL_MS = 200L
    private const val END_MARGIN_MS = 5_000L

    fun stepFor(heldMs: Long): Long =
      when {
        heldMs < 1_500 -> 10_000
        heldMs < 4_000 -> 30_000
        else -> 60_000
      }
  }
}

/** The floating action shown over the video. */
sealed interface PlayerPill {
  data class Skip(val kind: SkipKind, val endMs: Long) : PlayerPill
  data class NextEpisode(val episode: EpisodeRef) : PlayerPill
}

fun pillAt(positionMs: Long, durationMs: Long, source: PlayableSource, next: EpisodeRef?): PlayerPill? {
  // Hidden in the last second of a range, where skipping would do nothing.
  source.skipRanges
    .firstOrNull { positionMs >= it.startMs && positionMs < it.endMs - 1_000 }
    ?.let { return PlayerPill.Skip(it.kind, it.endMs) }
  val nearEnd = durationMs > 2 * NEXT_EPISODE_WINDOW_MS && durationMs - positionMs <= NEXT_EPISODE_WINDOW_MS
  return if (next != null && nearEnd) PlayerPill.NextEpisode(next) else null
}

fun PlaybackCatalog.initialEpisode(args: PlayerArgs): EpisodeRef? {
  if (args.season != null && args.episode != null) return EpisodeRef(args.season, args.episode)
  sources
    .firstOrNull { it.id == args.sourceId }
    ?.let { s -> return if (s.season != null && s.episode != null) EpisodeRef(s.season, s.episode) else null }
  return episodes.firstOrNull { it.season == args.season } ?: episodes.firstOrNull()
}

fun PlaybackCatalog.episodeAfter(current: EpisodeRef?): EpisodeRef? =
  episodes.indexOf(current).takeIf { it >= 0 }?.let { episodes.getOrNull(it + 1) }

fun PlaybackCatalog.episodeBefore(current: EpisodeRef?): EpisodeRef? =
  episodes.getOrNull(episodes.indexOf(current) - 1)

/**
 * Keeps the viewer's quality when the episode changes; falls back to the best source. Stays within
 * [maxHeight] when any source does; 0 is no limit.
 */
fun closestSource(previous: PlayableSource?, candidates: List<PlayableSource>, maxHeight: Int = 0): PlayableSource? {
  val allowed = candidates.within(maxHeight)
  if (previous == null) return allowed.firstOrNull()
  return allowed.minWithOrNull(
    compareBy(
      { it.kind != previous.kind },
      { abs(it.height - previous.height) },
      { it.encoder != previous.encoder },
      { it.codec != previous.codec },
    )
  )
}

/** Without a source that fits, those of unknown height, and then the smallest. */
private fun List<PlayableSource>.within(maxHeight: Int): List<PlayableSource> {
  if (maxHeight <= 0) return this
  // The adaptive stream has height 0; the player limits it by itself.
  return filter { if (it.height == 0) it.kind == SourceKind.HLS else it.height <= maxHeight }
    .ifEmpty { filter { it.height == 0 } }
    .ifEmpty { filter { source -> source.height == minOf { it.height } } }
}

/** The next source worth trying after [current], in list order and then from the top. */
fun nextUntried(current: PlayableSource?, sources: List<PlayableSource>, failed: Set<String>): PlayableSource? {
  val start = sources.indexOfFirst { it.id == current?.id } + 1
  return (sources.drop(start) + sources.take(start)).firstOrNull { it.id != current?.id && it.id !in failed }
}

fun matchesLanguage(language: String?, label: String?, wanted: String): Boolean {
  val target = primaryLanguage(wanted)
  if (target.isEmpty()) return false
  if (!language.isNullOrBlank() && language != "und") return primaryLanguage(language) == target
  return label != null && languageNames[target].orEmpty().any { label.contains(it, ignoreCase = true) }
}

private val languageNames = mapOf("fa" to listOf("persian", "farsi", "فارسی"), "da" to listOf("danish", "dansk"))

private fun primaryLanguage(tag: String): String =
  when (val primary = tag.trim().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')) {
    "per", "fas", "persian", "farsi" -> "fa"
    "eng", "english" -> "en"
    "dan", "danish", "dansk" -> "da"
    "ara", "arabic" -> "ar"
    else -> primary
  }

fun formatTime(ms: Long): String {
  val total = ms.coerceAtLeast(0) / 1000
  val h = total / 3600
  val m = total / 60 % 60
  val s = total % 60
  return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
  else String.format(Locale.ROOT, "%d:%02d", m, s)
}

fun formatOffset(ms: Long): String =
  when {
    ms == 0L -> "In sync"
    else -> String.format(Locale.ROOT, "%.2f s %s", abs(ms) / 1000.0, if (ms > 0) "later" else "earlier")
  }
