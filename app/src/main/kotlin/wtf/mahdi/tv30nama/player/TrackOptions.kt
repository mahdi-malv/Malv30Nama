@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package wtf.mahdi.tv30nama.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import java.util.Locale

/** [key] is "group:track" within the current [Tracks]; see [PlayerEngine.selectTrack]. */
data class TrackOption(
  val key: String,
  val title: String,
  val detail: String?,
  val language: String?,
  val selected: Boolean,
  val supported: Boolean,
)

fun Tracks.options(type: Int): List<TrackOption> =
  groups.flatMapIndexed { groupIndex, group ->
    if (group.type != type) emptyList()
    else
      List(group.length) { i ->
        val format = group.getTrackFormat(i)
        TrackOption(
          key = "$groupIndex:$i",
          title = format.title(type),
          detail = format.detail(type),
          language = format.language,
          selected = group.isTrackSelected(i),
          supported = group.isTrackSupported(i, /* allowExceedsCapabilities = */ true),
        )
      }
  }

private fun Format.title(type: Int): String =
  when (type) {
    C.TRACK_TYPE_VIDEO -> if (height > 0) "${height}p" else "Unknown quality"
    else -> language?.let(::languageName) ?: label ?: "Unknown language"
  }

private fun Format.detail(type: Int): String? {
  val parts =
    when (type) {
      C.TRACK_TYPE_VIDEO ->
        listOf(if (bitrate > 0) String.format(Locale.ROOT, "%.1f Mbps", bitrate / 1_000_000f) else null)
      C.TRACK_TYPE_AUDIO -> listOf(label, codecName(sampleMimeType), channels(channelCount))
      else -> listOf(label, if (selectionFlags and C.SELECTION_FLAG_FORCED != 0) "Forced" else null)
    }
  return parts.filterNotNull().filter(String::isNotBlank).joinToString(" · ").ifEmpty { null }
}

fun languageName(tag: String): String? =
  if (tag.isBlank() || tag == C.LANGUAGE_UNDETERMINED) null
  else Locale.forLanguageTag(tag).getDisplayName(Locale.ENGLISH).ifBlank { tag }

private fun channels(count: Int): String? =
  when (count) {
    Format.NO_VALUE, 0 -> null
    1 -> "Mono"
    2 -> "Stereo"
    6 -> "5.1"
    8 -> "7.1"
    else -> "$count channels"
  }

private fun codecName(mimeType: String?): String? =
  when (mimeType) {
    null -> null
    MimeTypes.AUDIO_AAC -> "AAC"
    MimeTypes.AUDIO_AC3 -> "Dolby Digital"
    MimeTypes.AUDIO_E_AC3 -> "Dolby Digital+"
    MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Atmos"
    MimeTypes.AUDIO_TRUEHD -> "Dolby TrueHD"
    MimeTypes.AUDIO_DTS -> "DTS"
    MimeTypes.AUDIO_DTS_HD -> "DTS-HD"
    MimeTypes.AUDIO_MPEG -> "MP3"
    else -> mimeType.substringAfter('/').uppercase(Locale.ROOT)
  }
