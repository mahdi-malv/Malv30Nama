package wtf.mahdi.tv30nama.data.subtitles

import java.util.Locale

/** Subtitle text ready for the player; [extension] is "srt" or "vtt". */
internal class PlayableSubtitle(val text: String, val extension: String)

internal object SubtitleFormat {
  private val assTime = Regex("(\\d+):(\\d{1,2}):(\\d{1,2})[.:](\\d{1,3})")
  private val assDrawing = Regex("\\{[^}]*\\\\p[1-9][^}]*\\}")
  private val assOverride = Regex("\\{[^}]*\\}")
  private val defaultAssFields =
    listOf("layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text")

  /** Goes by content because file extensions lie. Null when the text is no known subtitle format. */
  fun toPlayable(bytes: ByteArray): PlayableSubtitle? {
    val text = SubtitleEncoding.normalize(bytes)
    return when {
      text.trimStart().startsWith("WEBVTT") -> PlayableSubtitle(text.trimStart(), "vtt")
      text.lineSequence().any { it.startsWith("Dialogue:") } ->
        assToSrt(text).takeIf { it.isNotEmpty() }?.let { PlayableSubtitle(it, "srt") }
      "-->" in text -> PlayableSubtitle(text, "srt")
      else -> null
    }
  }

  private class Cue(val startMs: Long, val endMs: Long, val text: String)

  fun assToSrt(ass: String): String {
    var fields = defaultAssFields
    var inEvents = false
    val cues = mutableListOf<Cue>()
    for (line in ass.lineSequence()) {
      when {
        line.startsWith("[") -> inEvents = line.trim().equals("[Events]", ignoreCase = true)
        inEvents && line.startsWith("Format:") ->
          fields = line.removePrefix("Format:").split(',').map { it.trim().lowercase(Locale.ROOT) }
        line.startsWith("Dialogue:") -> parseCue(line.removePrefix("Dialogue:"), fields)?.let(cues::add)
      }
    }
    cues.sortBy { it.startMs }
    return buildString {
      cues.forEachIndexed { index, cue ->
        append(index + 1).append('\n')
        append(srtTime(cue.startMs)).append(" --> ").append(srtTime(cue.endMs)).append('\n')
        append(cue.text).append("\n\n")
      }
    }
  }

  private fun parseCue(line: String, fields: List<String>): Cue? {
    // Text is the last field and may itself contain commas.
    val values = line.split(",", limit = fields.size)
    fun value(name: String) = values.getOrNull(fields.indexOf(name))
    val start = parseAssTime(value("start")) ?: return null
    val end = parseAssTime(value("end")) ?: return null
    val raw = value("text") ?: return null
    if (end <= start || assDrawing.containsMatchIn(raw)) return null
    val text =
      raw.replace(assOverride, "")
        .replace("\\N", "\n")
        .replace("\\n", "\n")
        .replace("\\h", " ")
        .lines()
        .map { it.trim() }
        // An empty line would end the SRT cue early.
        .filter { it.isNotEmpty() }
        .joinToString("\n")
    // Punctuation is repaired again because "\N" hid the real line starts the first time.
    return if (text.isEmpty()) null else Cue(start, end, SubtitleEncoding.fixRtlPunctuation(text))
  }

  private fun parseAssTime(value: String?): Long? {
    val (h, m, s, fraction) = assTime.matchEntire(value?.trim() ?: return null)?.destructured ?: return null
    val hours = h.toLongOrNull()?.takeIf { it < 100 } ?: return null
    return (hours * 3600 + m.toLong() * 60 + s.toLong()) * 1000 + fraction.padEnd(3, '0').toLong()
  }

  private fun srtTime(ms: Long): String =
    String.format(Locale.ROOT, "%02d:%02d:%02d,%03d", ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
}
