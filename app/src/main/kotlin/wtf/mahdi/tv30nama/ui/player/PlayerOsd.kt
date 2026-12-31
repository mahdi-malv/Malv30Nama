package wtf.mahdi.tv30nama.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.flow.StateFlow
import wtf.mahdi.tv30nama.domain.SkipKind
import wtf.mahdi.tv30nama.player.PlayerPill
import wtf.mahdi.tv30nama.player.formatTime
import wtf.mahdi.tv30nama.ui.components.AppButton
import wtf.mahdi.tv30nama.ui.components.ScreenPadding
import wtf.mahdi.tv30nama.ui.theme.AppColors

/** The OSD buttons in order; the ones with a [drawer] open it. */
enum class OsdControl(val drawer: PlayerDrawer?) {
  PLAY(null),
  NEXT(null),
  EPISODES(PlayerDrawer.EPISODES),
  SOURCES(PlayerDrawer.SOURCES),
  AUDIO(PlayerDrawer.AUDIO),
  SUBTITLES(PlayerDrawer.SUBTITLES),
  STYLE(PlayerDrawer.STYLE),
}

private val topShade = Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent))
private val bottomShade = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)))

@Composable
fun PlayerOsd(
  state: PlayerUiState,
  progress: StateFlow<Progress>,
  pendingSeek: StateFlow<Long?>,
  /** False while Left and Right still seek. */
  controlsFocused: Boolean,
  requesters: Map<OsdControl, FocusRequester>,
  onControl: (OsdControl) -> Unit,
) {
  Box(Modifier.fillMaxSize()) {
    Column(
      Modifier.align(Alignment.TopStart).fillMaxWidth().drawBehind { drawRect(topShade) }.padding(ScreenPadding)
    ) {
      Text(
        state.title,
        style = MaterialTheme.typography.headlineSmall,
        color = AppColors.Text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      val details = listOfNotNull(state.episode?.label(), state.source?.label()).joinToString("  |  ")
      Text(details, style = MaterialTheme.typography.bodyMedium, color = AppColors.TextMuted, maxLines = 1)
    }
    Column(
      Modifier.align(Alignment.BottomStart)
        .fillMaxWidth()
        .drawBehind { drawRect(bottomShade) }
        .padding(ScreenPadding)
    ) {
      Timeline(progress, pendingSeek, playing = state.playing, highlighted = !controlsFocused)
      Spacer(Modifier.height(14.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OsdControl.entries.forEach { control ->
          val label = control.label(state) ?: return@forEach
          AppButton(label, { onControl(control) }, Modifier.focusRequester(requesters.getValue(control)))
        }
      }
    }
  }
}

/** Null hides the button. */
private fun OsdControl.label(state: PlayerUiState): String? =
  when (this) {
    OsdControl.PLAY -> if (state.playing) "Pause" else "Play"
    OsdControl.NEXT -> if (state.nextEpisode != null) "Next episode" else null
    OsdControl.EPISODES -> if (state.episodes.size > 1) "Episodes" else null
    OsdControl.SOURCES -> "Quality"
    OsdControl.AUDIO -> "Audio"
    OsdControl.SUBTITLES -> "Subtitles"
    OsdControl.STYLE -> "Style & timing"
  }

/** The only part of the OSD that follows the position. */
@Composable
private fun Timeline(
  progress: StateFlow<Progress>,
  pendingSeek: StateFlow<Long?>,
  playing: Boolean,
  highlighted: Boolean,
) {
  val current by progress.collectAsStateWithLifecycle()
  val pending by pendingSeek.collectAsStateWithLifecycle()
  val position = pending ?: current.positionMs
  Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(
      if (playing) Icons.Filled.PlayArrow else Icons.Filled.Pause,
      contentDescription = if (playing) "Playing" else "Paused",
      modifier = Modifier.size(24.dp),
      tint = AppColors.Text,
    )
    Spacer(Modifier.width(10.dp))
    Text(
      formatTime(position),
      style = MaterialTheme.typography.titleMedium,
      color = if (pending != null) AppColors.Accent else AppColors.Text,
    )
    Spacer(Modifier.width(14.dp))
    Box(
      Modifier.weight(1f).height(18.dp).drawBehind {
        val bar = (if (highlighted) 6.dp else 4.dp).toPx()
        val duration = current.durationMs.coerceAtLeast(1).toFloat()
        drawBar(1f, bar, Color.White.copy(alpha = 0.22f))
        drawBar(current.bufferedMs / duration, bar, Color.White.copy(alpha = 0.35f))
        drawBar(position / duration, bar, AppColors.Accent)
        if (highlighted) {
          val x = size.width * (position / duration).coerceIn(0f, 1f)
          drawCircle(AppColors.Accent, radius = 8.dp.toPx(), center = Offset(x, size.height / 2))
        }
      }
    )
    Spacer(Modifier.width(14.dp))
    Text(
      if (current.durationMs > 0) formatTime(current.durationMs) else "--:--",
      style = MaterialTheme.typography.titleMedium,
      color = AppColors.TextMuted,
    )
  }
}

private fun DrawScope.drawBar(fraction: Float, height: Float, color: Color) {
  drawRoundRect(
    color,
    topLeft = Offset(0f, (size.height - height) / 2),
    size = Size(size.width * fraction.coerceIn(0f, 1f), height),
    cornerRadius = CornerRadius(height / 2),
  )
}

@Composable
fun PillButton(pill: PlayerPill, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val label =
    when (pill) {
      is PlayerPill.Skip -> if (pill.kind == SkipKind.INTRO) "Skip intro" else "Skip recap"
      is PlayerPill.NextEpisode -> "Next episode: ${pill.episode.label()}"
    }
  AppButton(label, onClick, modifier, primary = true)
}

/** Waits out the frames in which the target is not attached yet. */
suspend fun FocusRequester.requestWhenReady() {
  repeat(20) {
    withFrameNanos {}
    val focused =
      try {
        requestFocus()
      } catch (_: IllegalStateException) {
        false
      }
    if (focused) return
  }
}
