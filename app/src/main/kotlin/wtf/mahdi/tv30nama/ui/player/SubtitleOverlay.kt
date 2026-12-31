package wtf.mahdi.tv30nama.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow
import wtf.mahdi.tv30nama.domain.SubtitlePosition
import wtf.mahdi.tv30nama.domain.SubtitleStyle
import wtf.mahdi.tv30nama.player.SubtitleFrame
import wtf.mahdi.tv30nama.player.SubtitleImage
import wtf.mahdi.tv30nama.player.SubtitleLine
import wtf.mahdi.tv30nama.player.SubtitleSlot
import wtf.mahdi.tv30nama.player.isRtlText
import wtf.mahdi.tv30nama.ui.theme.UnscaledUi
import wtf.mahdi.tv30nama.ui.theme.Vazirmatn

@Composable
fun SubtitleOverlay(
  frames: StateFlow<SubtitleFrame>,
  style: SubtitleStyle,
  secondStyle: SubtitleStyle,
  /** Room kept free for the title and the controls. */
  topPadding: Dp,
  bottomPadding: Dp,
  modifier: Modifier = Modifier,
) {
  val frame by frames.collectAsStateWithLifecycle()
  Box(modifier.fillMaxSize()) {
    frame.images.forEach { SubtitlePicture(it) }
    if (frame.lines.isNotEmpty()) {
      SubtitleLines(
        frame.lines,
        style,
        secondStyle,
        Modifier.fillMaxSize().padding(top = topPadding, bottom = bottomPadding),
      )
    }
  }
}

/** Each subtitle in its own style, at its own end of the space given by [modifier]. */
@Composable
internal fun SubtitleLines(
  lines: List<SubtitleLine>,
  style: SubtitleStyle,
  secondStyle: SubtitleStyle,
  modifier: Modifier = Modifier,
) {
  val styled = lines.map { it to if (it.slot == SubtitleSlot.SECOND) secondStyle else style }
  val (top, bottom) = styled.partition { (line, lineStyle) -> line.isAtTop(lineStyle) }
  Box(modifier) {
    LineStack(top, Modifier.align(Alignment.TopCenter))
    LineStack(bottom, Modifier.align(Alignment.BottomCenter))
  }
}

/** A line that the file itself puts at the top, such as a translated sign, stays there. */
internal fun SubtitleLine.isAtTop(style: SubtitleStyle): Boolean = top || style.position == SubtitlePosition.TOP

@Composable
private fun LineStack(lines: List<Pair<SubtitleLine, SubtitleStyle>>, modifier: Modifier) {
  Column(
    modifier,
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    lines.forEach { (line, style) -> UnscaledUi { SubtitleText(line.text, style) } }
  }
}

@Composable
fun SubtitleText(text: String, style: SubtitleStyle, modifier: Modifier = Modifier) {
  val density = LocalDensity.current
  val fill =
    remember(style, text) {
      TextStyle(
        fontFamily = Vazirmatn,
        fontSize = style.fontSizeSp.sp,
        lineHeight = (style.fontSizeSp * 1.45f).sp,
        color = Color(style.textColor),
        textAlign = TextAlign.Center,
        textDirection = if (isRtlText(text)) TextDirection.Rtl else TextDirection.Ltr,
      )
    }
  // Keeps the text readable over bright scenes, even when it is tiny or has no background.
  val outlineWidth = with(density) { (style.fontSizeSp * 0.14f).sp.toPx() }
  val outline =
    remember(fill, outlineWidth) {
      fill.copy(color = Color.Black, drawStyle = Stroke(outlineWidth, join = StrokeJoin.Round))
    }
  Box(
    modifier
      .widthIn(max = 800.dp)
      .background(Color.Black.copy(alpha = style.backgroundOpacity.coerceIn(0f, 1f)), RoundedCornerShape(4.dp))
      .padding(horizontal = 12.dp, vertical = 2.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(text, Modifier.clearAndSetSemantics {}.widenedBy(outlineWidth.roundToInt()), style = outline)
    Text(text, style = fill)
  }
}

/** Text is cut off at its measured width, which leaves out the outline of the longest line. */
private fun Modifier.widenedBy(px: Int) = layout { measurable, constraints ->
  val width = (measurable.maxIntrinsicWidth(constraints.maxHeight) + px).coerceIn(constraints.minWidth, constraints.maxWidth)
  val placeable = measurable.measure(constraints.copy(minWidth = width))
  layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** PGS and DVB subtitles come as pictures, placed relative to the full 16:9 frame. */
@Composable
private fun SubtitlePicture(image: SubtitleImage) {
  val bitmap = remember(image.bitmap) { image.bitmap.asImageBitmap() }
  Canvas(Modifier.fillMaxSize()) {
    val width = size.width * image.width
    val height = image.height?.let { size.height * it } ?: (width * bitmap.height / bitmap.width)
    drawImage(
      bitmap,
      dstOffset = IntOffset((size.width * image.left).roundToInt(), (size.height * image.topEdge).roundToInt()),
      dstSize = IntSize(width.roundToInt().coerceAtLeast(1), height.roundToInt().coerceAtLeast(1)),
      filterQuality = FilterQuality.Low,
    )
  }
}
