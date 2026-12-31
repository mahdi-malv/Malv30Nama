package wtf.mahdi.tv30nama.player

/** One line of dialogue. [top] is true when the file asks for the upper part of the picture. */
data class SubtitleCue(val startMs: Long, val endMs: Long, val text: String, val top: Boolean = false)

/** Lenient SRT and WebVTT parser: broken cues are dropped, the rest of the file stays usable. */
object SubtitleParser {
  private const val TIME = """(?:(\d+):)?(\d{1,2}):(\d{1,2})(?:[.,](\d{1,3}))?"""
  private val timing = Regex("""^\s*$TIME\s*-->\s*$TIME(.*)$""")
  private val tag = Regex("""</?[a-zA-Z][^<>]*>|<[\d:.]+>""")
  private val assTag = Regex("""\{\\[^}]*\}""")
  private val topAlignment = Regex("""\{\\an[789]\}""")
  private val linePercent = Regex("""\bline:(\d+(?:\.\d+)?)%""")
  private val lineNumber = Regex("""\bline:([0-4])(?![\d.%])""")

  fun parse(content: String): List<SubtitleCue> {
    val lines = content.removePrefix("\uFEFF").lineSequence().iterator()
    val cues = ArrayList<SubtitleCue>()
    var header: MatchResult? = null
    val body = ArrayList<String>()

    fun flush() {
      header?.let { toCue(it, body) }?.let(cues::add)
      header = null
      body.clear()
    }
    while (lines.hasNext()) {
      val line = lines.next()
      val match = if ("-->" in line) timing.find(line) else null
      when {
        match != null -> {
          // Some files omit the blank line, which leaves the next cue's number in this cue's text.
          if (header != null && body.lastOrNull()?.trim()?.toIntOrNull() != null) body.removeAt(body.lastIndex)
          flush()
          header = match
        }
        line.isBlank() -> flush()
        header != null -> body.add(line)
      }
    }
    flush()
    return cues.sortedBy { it.startMs }
  }

  private fun toCue(header: MatchResult, body: List<String>): SubtitleCue? {
    val g = header.groupValues
    val start = millis(g[1], g[2], g[3], g[4])
    val end = millis(g[5], g[6], g[7], g[8])
    if (end <= start) return null
    val raw = body.joinToString("\n")
    val text =
      unescape(raw.replace(assTag, "").replace(tag, ""))
        .lineSequence()
        .map(String::trim)
        .filter(String::isNotEmpty)
        .joinToString("\n")
    if (text.isEmpty()) return null
    val settings = g[9]
    val top =
      topAlignment.containsMatchIn(raw) ||
        lineNumber.containsMatchIn(settings) ||
        (linePercent.find(settings)?.groupValues?.get(1)?.toFloatOrNull() ?: 100f) < 50f
    return SubtitleCue(start, end, text, top)
  }

  private fun millis(h: String, m: String, s: String, fraction: String): Long =
    ((h.toLongOrNull() ?: 0L) * 3600 + m.toLong() * 60 + s.toLong()) * 1000 +
      fraction.padEnd(3, '0').toLong()

  // "&amp;" goes last so that "&amp;lt;" stays the literal "&lt;".
  private fun unescape(text: String): String =
    if ('&' !in text) text
    else
      text
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .replace("&lrm;", "\u200E")
        .replace("&rlm;", "\u200F")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&amp;", "&")
}

/** Position lookup over cues sorted by start; handles overlapping cues. */
class SubtitleTimeline(private val cues: List<SubtitleCue>) {
  /** Latest end among cues 0..i, so the backwards walk can stop early. */
  private val maxEnd = LongArray(cues.size).also { ends ->
    var max = Long.MIN_VALUE
    cues.forEachIndexed { i, cue ->
      max = maxOf(max, cue.endMs)
      ends[i] = max
    }
  }

  fun activeAt(timeMs: Long): List<SubtitleCue> {
    var i = firstAfter(timeMs) - 1
    val active = ArrayList<SubtitleCue>(2)
    while (i >= 0 && maxEnd[i] > timeMs) {
      if (cues[i].endMs > timeMs) active.add(cues[i])
      i--
    }
    active.reverse()
    return active
  }

  /** When the set of active cues next changes, or null when it never does. */
  fun nextChangeAfter(timeMs: Long): Long? {
    val nextStart = cues.getOrNull(firstAfter(timeMs))?.startMs
    val nextEnd = activeAt(timeMs).minOfOrNull { it.endMs }
    return listOfNotNull(nextStart, nextEnd).minOrNull()
  }

  private fun firstAfter(timeMs: Long): Int {
    var low = 0
    var high = cues.size
    while (low < high) {
      val mid = (low + high) ushr 1
      if (cues[mid].startMs <= timeMs) low = mid + 1 else high = mid
    }
    return low
  }
}

/**
 * Any Hebrew or Arabic-script letter makes the cue right-to-left. The usual first-strong rule breaks
 * Persian lines that begin with a Latin name.
 */
fun isRtlText(text: CharSequence): Boolean =
  text.any {
    when (Character.getDirectionality(it)) {
      Character.DIRECTIONALITY_RIGHT_TO_LEFT,
      Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> it.isLetter()
      else -> false
    }
  }
