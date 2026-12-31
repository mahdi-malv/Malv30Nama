package wtf.mahdi.tv30nama.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import wtf.mahdi.tv30nama.domain.Settings
import wtf.mahdi.tv30nama.domain.SubtitlePosition
import wtf.mahdi.tv30nama.domain.SubtitleStyle
import wtf.mahdi.tv30nama.player.SubtitleLine
import wtf.mahdi.tv30nama.player.SubtitleSlot

/** Stands in for a picture that is neither dark nor bright. */
val SampleBackdrop = Color(0xFF3A4654)

/** What the player's drawer and the settings screen offer for each subtitle. */
object SubtitleStyleOptions {
  val positions = listOf(SubtitlePosition.TOP to "Top", SubtitlePosition.BOTTOM to "Bottom")
  val sizes = listOf(16 to "Tiny", 20 to "Small", 26 to "Normal", 32 to "Large", 40 to "Huge")
  val colors = listOf(0xFFFFFFFF to "White", 0xFFFFE066 to "Yellow", 0xFF8BE9FD to "Cyan")
  val backgrounds = listOf(0f to "None", 0.4f to "Light", 0.7f to "Dark", 1f to "Solid")

  /** The stored value may not be on the list, so the nearest one counts as chosen. */
  fun nearestSize(style: SubtitleStyle): Int = sizes.minBy { abs(it.first - style.fontSizeSp) }.first

  fun nearestBackground(style: SubtitleStyle): Float =
    backgrounds.minBy { abs(it.first - style.backgroundOpacity) }.first
}

fun Settings.withSubtitleStyle(slot: SubtitleSlot, change: (SubtitleStyle) -> SubtitleStyle): Settings =
  when (slot) {
    SubtitleSlot.PRIMARY -> copy(subtitleStyle = change(subtitleStyle))
    SubtitleSlot.SECOND -> copy(secondSubtitleStyle = change(secondSubtitleStyle))
  }

/** Null for [second] shows a single subtitle. */
@Composable
fun SubtitleSample(first: SubtitleStyle, second: SubtitleStyle?, modifier: Modifier = Modifier) {
  val lines = buildList {
    add(SubtitleLine("نمونهٔ زیرنویس", top = false))
    if (second != null) add(SubtitleLine("Second subtitle", top = false, SubtitleSlot.SECOND))
  }
  SubtitleLines(lines, first, second ?: first, modifier)
}
