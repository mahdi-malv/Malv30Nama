package wtf.mahdi.tv30nama.data.subtitles

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile
import wtf.mahdi.tv30nama.domain.AppException

/**
 * Finds the right subtitle in a downloaded ZIP. Entry names are only ever compared, never used as
 * output paths, so a hostile name can't escape the cache folder.
 */
internal class SubtitleArchive(
  private val maxEntryBytes: Int = 5 * 1024 * 1024,
  private val maxTotalBytes: Int = 15 * 1024 * 1024,
) {
  private class Candidate(val name: String, val score: Int)

  fun extract(zip: File, season: Int?, episode: Int?): PlayableSubtitle =
    try {
      // Latin-1 accepts any byte, while the UTF-8 default rejects archives with legacy-encoded names.
      ZipFile(zip, Charsets.ISO_8859_1).use { archive ->
        val names =
          archive.entries().asSequence().filter { !it.isDirectory }.map { it.name }.filter(::isSubtitle).toList()
        val candidates = rank(names, season, episode)
        if (candidates.isEmpty()) {
          throw AppException.Server(
            if (names.isEmpty()) "This download contains no subtitle the app can show."
            else "This download does not contain the episode you are watching."
          )
        }
        var budget = maxTotalBytes
        for (name in candidates) {
          // The declared size can lie, so the limit is applied to what really comes out.
          val limit = minOf(maxEntryBytes, budget)
          val entry = archive.getEntry(name) ?: continue
          val bytes = archive.getInputStream(entry).use { it.readAtMost(limit) }
          budget -= bytes?.size ?: limit
          if (bytes != null) SubtitleFormat.toPlayable(bytes)?.let { return@use it }
          if (budget <= 0) break
        }
        throw AppException.Malformed()
      }
    } catch (e: AppException) {
      throw e
    } catch (e: IOException) {
      throw AppException.Malformed(e)
    } catch (e: IllegalArgumentException) {
      // Thrown for entry names that are not valid text.
      throw AppException.Malformed(e)
    }

  /** Entry names worth trying, best first. */
  fun rank(names: List<String>, season: Int?, episode: Int?): List<String> {
    val order =
      compareByDescending<Candidate> { it.score }
        .thenBy { "forced" in it.name.lowercase() }
        .thenBy { EXTENSIONS.indexOf(extension(it.name)) }
    if (episode == null) return names.map { Candidate(it, 0) }.sortedWith(order).map { it.name }
    val matching =
      names.mapNotNull { name ->
        val score = EpisodeMatcher.score(name, season, episode)
        if (score > 0) Candidate(name, score) else null
      }
    if (matching.isNotEmpty()) return matching.sortedWith(order).map { it.name }
    // A lone file with an unhelpful name is what the search promised; a named other episode is not.
    return names.takeIf { it.size == 1 && EpisodeMatcher.score(it.first(), season, episode) == 0 }.orEmpty()
  }

  private fun isSubtitle(path: String): Boolean =
    extension(path) in EXTENSIONS && !path.startsWith("__MACOSX") && !baseName(path).startsWith(".")

  private companion object {
    val EXTENSIONS = listOf("srt", "vtt", "ass", "ssa")

    fun baseName(path: String) = path.substringAfterLast('/').substringAfterLast('\\')

    fun extension(path: String) = baseName(path).substringAfterLast('.', "").lowercase()
  }
}

/** Null when the stream holds more than [limit] bytes. */
internal fun InputStream.readAtMost(limit: Int): ByteArray? {
  val out = ByteArrayOutputStream()
  val buffer = ByteArray(8192)
  while (true) {
    val read = read(buffer)
    if (read < 0) return out.toByteArray()
    if (out.size() + read > limit) return null
    out.write(buffer, 0, read)
  }
}

internal object EpisodeMatcher {
  // S01E02, s1.e2, S01E01E02, S01E01-E02, S01E01-02 (but not S01E01-10bit or -720p)
  private val seasonEpisode =
    Regex("(?<![a-z0-9])s(\\d{1,2})[ ._-]*ep?[ ._-]?(\\d{1,3})(?!\\d)(?:-?e(\\d{1,3})|-(\\d{1,3}))?(?![a-z0-9])")
  private val seasonEpisodeStart = Regex("(?<![a-z0-9])s(\\d{1,2})[ ._-]*ep?[ ._-]?(\\d{1,3})(?!\\d)")
  private val cross = Regex("(?<![a-z0-9])(\\d{1,2})x(\\d{2,3})(?!\\d)")
  private val episodeOnly = Regex("(?<![a-z0-9])(?:episode|ep|e)[ ._-]*(\\d{1,3})(?!\\d)")
  private val seasonOnly = Regex("(?<![a-z0-9])(?:season[ ._-]*|s)(\\d{1,2})(?![a-z0-9])")
  private val numberOnly = Regex("\\d{1,3}")

  /** Above 0 for a match (higher is surer), 0 when the name says nothing usable, below 0 for another episode. */
  fun score(path: String, season: Int?, episode: Int): Int {
    val lower = path.lowercase().replace('\\', '/')
    val name = lower.substringAfterLast('/').substringBeforeLast('.')

    (seasonEpisode.find(name) ?: seasonEpisodeStart.find(name))?.let { match ->
      val first = match.groupValues[2].toInt()
      val last = match.groupValues.drop(3).firstNotNullOfOrNull { it.toIntOrNull() }?.takeIf { it > first } ?: first
      return if (sameSeason(match, season) && episode in first..last) EXACT else OTHER
    }
    cross.find(name)?.let { match ->
      return if (sameSeason(match, season) && match.groupValues[2].toInt() == episode) EXACT else OTHER
    }
    val statedSeason = (seasonOnly.find(name) ?: seasonOnly.find(lower))?.groupValues?.get(1)?.toInt()
    if (season != null && statedSeason != null && statedSeason != season) return OTHER
    // Without a season the number may be an absolute one, so a mismatch proves nothing.
    episodeOnly.find(name)?.let { return if (it.groupValues[1].toInt() == episode) LIKELY else 0 }
    return if (numberOnly.matches(name) && name.toInt() == episode) POSSIBLE else 0
  }

  private fun sameSeason(match: MatchResult, season: Int?) = season == null || match.groupValues[1].toInt() == season

  private const val EXACT = 3
  private const val LIKELY = 2
  private const val POSSIBLE = 1
  private const val OTHER = -1
}
