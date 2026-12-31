package wtf.mahdi.tv30nama.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import wtf.mahdi.tv30nama.data.model.ImageUrlSelector
import wtf.mahdi.tv30nama.domain.TitleDetail
import wtf.mahdi.tv30nama.domain.UserListType
import wtf.mahdi.tv30nama.player.formatTime
import wtf.mahdi.tv30nama.ui.browse.SavedFocus
import wtf.mahdi.tv30nama.ui.browse.savedFocus
import wtf.mahdi.tv30nama.ui.components.AppButton
import wtf.mahdi.tv30nama.ui.components.ChoiceChip
import wtf.mahdi.tv30nama.ui.components.ImdbBadge
import wtf.mahdi.tv30nama.ui.components.PosterHeight
import wtf.mahdi.tv30nama.ui.components.PosterWidth
import wtf.mahdi.tv30nama.ui.components.seasonsText
import wtf.mahdi.tv30nama.ui.images.TvImage
import wtf.mahdi.tv30nama.ui.theme.AppColors

private val BackdropWidth = 640.dp
private val BackdropHeight = 360.dp

private val SideScrim = Brush.horizontalGradient(0f to AppColors.Background, 1f to AppColors.Background.copy(alpha = 0.35f))
private val BottomScrim = Brush.verticalGradient(0.4f to Color.Transparent, 1f to AppColors.Background)

@Composable
internal fun DetailHeader(
  detail: TitleDetail,
  state: DetailUiState,
  focus: SavedFocus,
  onPlay: () -> Unit,
  onRetrySources: () -> Unit,
  onToggleList: (UserListType) -> Unit,
  modifier: Modifier = Modifier,
) {
  val title = detail.summary
  Box(modifier.fillMaxWidth()) {
    // Smaller than the screen on purpose: a full-screen bitmap costs twice the memory.
    Box(Modifier.align(Alignment.TopEnd).size(BackdropWidth, BackdropHeight)) {
      TvImage(ImageUrlSelector.backdrop(title.images), BackdropWidth, BackdropHeight)
      Box(Modifier.matchParentSize().background(SideScrim).background(BottomScrim))
    }
    Column(Modifier.padding(start = 48.dp, end = 48.dp, top = 40.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
      Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        TvImage(
          ImageUrlSelector.poster(title.images),
          PosterWidth,
          PosterHeight,
          Modifier.clip(RoundedCornerShape(8.dp)).background(AppColors.SurfaceHigh),
        )
        Column(Modifier.widthIn(max = 620.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            title.title,
            style = MaterialTheme.typography.headlineLarge,
            color = AppColors.Text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            ImdbBadge(title.imdbRating)
            val facts =
              listOfNotNull(
                title.year,
                seasonsText(title, state.guide),
                title.siteRating?.let { "30nama $it" },
                detail.runtime,
                detail.ageRating,
              )
            MutedLine(facts.filter { it.isNotBlank() }.joinToString("  ·  "), color = AppColors.Text)
          }
          MutedLine(title.genres.joinToString())
          if (!title.plot.isNullOrBlank()) {
            Text(
              title.plot,
              style = MaterialTheme.typography.bodyMedium,
              color = AppColors.Text,
              maxLines = 4,
              overflow = TextOverflow.Ellipsis,
            )
          }
          if (detail.cast.isNotEmpty()) MutedLine("Cast: " + detail.cast.take(6).joinToString { it.name })
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // One button for every source state, so focus never loses its place.
        val canPlay = state.currentSources.isNotEmpty()
        AppButton(
          state.playLabel(),
          onClick = { if (canPlay) onPlay() else onRetrySources() },
          modifier = Modifier.savedFocus(focus, "play", wanted = focus.wants("play", isDefault = true)),
          primary = canPlay,
        )
        ListChip("Watchlist", "In watchlist", UserListType.WATCHLIST, state, focus, onToggleList)
        ListChip("Favorite", "In favorites", UserListType.FAVORITE, state, focus, onToggleList)
        ListChip("Notify me", "Notifications on", UserListType.NOTIFY, state, focus, onToggleList)
      }
      if (state.listMessage != null) {
        Text(state.listMessage, style = MaterialTheme.typography.bodyMedium, color = AppColors.Error)
      }
    }
  }
}

@Composable
private fun MutedLine(text: String, color: Color = AppColors.TextMuted) {
  if (text.isBlank()) return
  Text(text, style = MaterialTheme.typography.bodyMedium, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun ListChip(
  offLabel: String,
  onLabel: String,
  type: UserListType,
  state: DetailUiState,
  focus: SavedFocus,
  onToggle: (UserListType) -> Unit,
) {
  val isIn = type in state.lists
  ChoiceChip(
    if (isIn) onLabel else offLabel,
    selected = isIn,
    onClick = { onToggle(type) },
    modifier = Modifier.savedFocus(focus, "list:${type.name}"),
  )
}

private fun DetailUiState.playLabel(): String {
  if (sources == SourcesState.Loading) return "Loading sources"
  if (sources is SourcesState.Failed) return "Reload sources"
  if (currentSources.isEmpty()) return "Check again"
  val verb = if (resumeMs > 0) "Resume" else "Play"
  val what = episode?.let { "$verb season ${it.season}, episode ${it.episode}" } ?: verb
  return if (resumeMs > 0) "$what at ${formatTime(resumeMs)}" else what
}
