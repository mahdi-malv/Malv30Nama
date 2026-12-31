@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package wtf.mahdi.tv30nama.player

import android.graphics.Bitmap
import android.net.Uri
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import wtf.mahdi.tv30nama.domain.AppException
import wtf.mahdi.tv30nama.domain.SubtitleRepository
import wtf.mahdi.tv30nama.domain.SubtitleTrack

data class SubtitleLine(val text: String, val top: Boolean, val slot: SubtitleSlot = SubtitleSlot.PRIMARY)

/** Position and size are fractions of the screen; [left] and [topEdge] name the upper-left corner. */
data class SubtitleImage(
  val bitmap: Bitmap,
  val left: Float,
  val topEdge: Float,
  val width: Float,
  /** Null keeps the bitmap's aspect ratio. */
  val height: Float?,
)

/** Everything on screen at one moment. */
data class SubtitleFrame(val lines: List<SubtitleLine> = emptyList(), val images: List<SubtitleImage> = emptyList()) {
  companion object {
    val Empty = SubtitleFrame()
  }
}

/**
 * Merges both slots into [frame]. A slot shows a sideloaded file or the player's own cues; only one of them
 * can have the latter. Main thread only.
 */
class SubtitleController(
  private val scope: CoroutineScope,
  private val repository: SubtitleRepository,
  private val positionMs: () -> Long,
  private val isPlaying: () -> Boolean,
) {
  private val _frame = MutableStateFlow(SubtitleFrame.Empty)
  val frame: StateFlow<SubtitleFrame> = _frame.asStateFlow()

  private class Sideloaded(val timeline: SubtitleTimeline, val offsetMs: Long = 0)

  private val files = mutableMapOf<SubtitleSlot, Sideloaded>()
  private var embeddedSlot: SubtitleSlot? = null
  private var embedded = SubtitleFrame.Empty
  private var ticker: Job? = null

  /** Downloads and parses; nothing changes on screen until [show]. */
  suspend fun load(track: SubtitleTrack): SubtitleTimeline {
    val file =
      if (track.url.startsWith("file:")) File(Uri.parse(track.url).path.orEmpty()) else repository.localCopy(track)
    val cues =
      withContext(Dispatchers.IO) {
        if (file.length() > MAX_FILE_BYTES) throw AppException.Server("The subtitle file is too large.")
        SubtitleParser.parse(file.readText())
      }
    if (cues.isEmpty()) throw AppException.Server("The subtitle file has no readable lines.")
    return SubtitleTimeline(cues)
  }

  fun show(slot: SubtitleSlot, timeline: SubtitleTimeline) {
    dropEmbedded(slot)
    files[slot] = Sideloaded(timeline)
    refresh()
  }

  /** Takes the player's cues away from the other slot. */
  fun showEmbedded(slot: SubtitleSlot) {
    files.remove(slot)
    embeddedSlot = slot
    embedded = SubtitleFrame.Empty
    refresh()
  }

  fun clear(slot: SubtitleSlot) {
    dropEmbedded(slot)
    files.remove(slot)
    refresh()
  }

  /** Positive values show the subtitles later. */
  fun setOffset(slot: SubtitleSlot, ms: Long) {
    files[slot] = Sideloaded(files[slot]?.timeline ?: return, ms)
    refresh()
  }

  /** Call after seeks and when playback starts or stops. */
  fun refresh() {
    ticker?.cancel()
    publish()
    if (files.isEmpty() || !isPlaying()) return
    ticker = scope.launch {
      while (true) {
        val now = positionMs()
        // Sleeps until the next change, but wakes every second in case the clock drifted.
        val wait = files.values.mapNotNull { it.timeline.nextChangeAfter(now - it.offsetMs)?.minus(now - it.offsetMs) }.minOrNull()
        delay((wait ?: MAX_WAIT_MS).coerceIn(MIN_WAIT_MS, MAX_WAIT_MS))
        publish()
        if (!isPlaying()) break
      }
    }
  }

  private fun publish() {
    val now = positionMs()
    val lines =
      SubtitleSlot.entries.flatMap { slot ->
        val file = files[slot]
        when {
          file != null -> file.timeline.activeAt(now - file.offsetMs).map { SubtitleLine(it.text, it.top, slot) }
          slot == embeddedSlot -> embedded.lines.map { it.copy(slot = slot) }
          else -> emptyList()
        }
      }
    _frame.value = SubtitleFrame(lines, embedded.images)
  }

  private fun dropEmbedded(slot: SubtitleSlot) {
    if (embeddedSlot != slot) return
    embeddedSlot = null
    embedded = SubtitleFrame.Empty
  }

  fun onEmbeddedCues(group: CueGroup) {
    if (embeddedSlot == null) return
    embedded =
      SubtitleFrame(
        lines =
          group.cues.mapNotNull { cue ->
            val text = cue.text?.toString()?.trim()
            if (text.isNullOrEmpty()) null else SubtitleLine(text, cue.isTop())
          },
        images = group.cues.mapNotNull { it.toImage() },
      )
    publish()
  }

  private fun Cue.isTop() =
    when {
      line == Cue.DIMEN_UNSET -> false
      lineType == Cue.LINE_TYPE_FRACTION -> line < 0.4f
      else -> line in 0f..4f
    }

  private fun Cue.toImage(): SubtitleImage? {
    val image = bitmap ?: return null
    val width = if (size == Cue.DIMEN_UNSET) 0.8f else size
    val height = bitmapHeight.takeIf { it != Cue.DIMEN_UNSET }
    val x = if (position == Cue.DIMEN_UNSET) (1 - width) / 2 else position - width * positionAnchor.share()
    val y = if (line == Cue.DIMEN_UNSET) 0.8f else line - (height ?: 0f) * lineAnchor.share()
    return SubtitleImage(image, x, y, width, height)
  }

  private fun Int.share() =
    when (this) {
      Cue.ANCHOR_TYPE_MIDDLE -> 0.5f
      Cue.ANCHOR_TYPE_END -> 1f
      else -> 0f
    }

  private companion object {
    const val MAX_FILE_BYTES = 5L * 1024 * 1024
    const val MIN_WAIT_MS = 30L
    const val MAX_WAIT_MS = 1_000L
  }
}
