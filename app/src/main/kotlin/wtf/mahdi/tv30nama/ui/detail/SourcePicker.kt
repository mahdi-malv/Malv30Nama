package wtf.mahdi.tv30nama.ui.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import wtf.mahdi.tv30nama.domain.EpisodeRef
import wtf.mahdi.tv30nama.domain.PlayableSource
import wtf.mahdi.tv30nama.ui.browse.SavedFocus
import wtf.mahdi.tv30nama.ui.browse.savedFocus
import wtf.mahdi.tv30nama.ui.components.ChoiceChip
import wtf.mahdi.tv30nama.ui.theme.AppColors

private val RowPadding = PaddingValues(horizontal = 48.dp, vertical = 6.dp)
private val CardShape = RoundedCornerShape(8.dp)

@Composable
internal fun EpisodePicker(
  episodes: List<EpisodeRef>,
  selected: EpisodeRef?,
  durationOf: (EpisodeRef) -> String?,
  onSelectSeason: (Int) -> Unit,
  onSelectEpisode: (EpisodeRef) -> Unit,
) {
  val seasons = remember(episodes) { episodes.map { it.season }.distinct() }
  val season = selected?.season ?: seasons.first()
  val inSeason = remember(episodes, season) { episodes.filter { it.season == season } }
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val seasonState = rememberLazyListState(seasons.indexOf(season).coerceAtLeast(0))
    LazyRow(
      Modifier.focusRestorer(),
      state = seasonState,
      contentPadding = RowPadding,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      items(seasons, key = { it }) { ChoiceChip("Season $it", selected = it == season, onClick = { onSelectSeason(it) }) }
    }
    // A new list state per season, opened at the selected episode.
    key(season) {
      val episodeState = rememberLazyListState(inSeason.indexOf(selected).coerceAtLeast(0))
      LazyRow(
        Modifier.focusRestorer(),
        state = episodeState,
        contentPadding = RowPadding,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        items(inSeason, key = { it.episode }) {
          Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ChoiceChip("Episode ${it.episode}", selected = it == selected, onClick = { onSelectEpisode(it) })
            durationOf(it)?.let { duration ->
              Text(duration, style = MaterialTheme.typography.labelSmall, color = AppColors.TextMuted, maxLines = 1)
            }
          }
        }
      }
    }
  }
}

@Composable
internal fun SourceRow(
  title: String,
  hint: String,
  sources: List<PlayableSource>,
  focus: SavedFocus,
  onPlay: (PlayableSource) -> Unit,
) {
  Column {
    Row(
      Modifier.padding(horizontal = 48.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(title, style = MaterialTheme.typography.titleMedium, color = AppColors.Text)
      Text(hint, style = MaterialTheme.typography.bodySmall, color = AppColors.TextMuted)
    }
    LazyRow(
      Modifier.focusRestorer(),
      contentPadding = RowPadding,
      horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      items(sources, key = { it.id }, contentType = { "source" }) { source ->
        SourceCard(source, onClick = { onPlay(source) }, modifier = Modifier.savedFocus(focus, "source:${source.id}"))
      }
    }
  }
}

@Composable
private fun SourceCard(source: PlayableSource, onClick: () -> Unit, modifier: Modifier) {
  Card(
    onClick = onClick,
    modifier = modifier.size(228.dp, 112.dp),
    shape = CardDefaults.shape(CardShape),
    scale = CardDefaults.scale(focusedScale = 1.03f),
    border = CardDefaults.border(focusedBorder = Border(BorderStroke(3.dp, AppColors.Accent), shape = CardShape)),
    colors =
      CardDefaults.colors(
        containerColor = AppColors.Surface,
        focusedContainerColor = AppColors.SurfaceHigh,
        pressedContainerColor = AppColors.SurfaceHigh,
      ),
  ) {
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.SpaceBetween) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(source.quality, style = MaterialTheme.typography.titleLarge, color = AppColors.Text, maxLines = 1)
        if (source.hdr) Badge("HDR", AppColors.Accent)
      }
      val facts = listOfNotNull(source.codec, source.size, source.encoder).filter { it.isNotBlank() }
      Text(
        facts.ifEmpty { source.tags }.joinToString("  ·  "),
        style = MaterialTheme.typography.bodySmall,
        color = AppColors.TextMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (source.persianSubtitle) Badge("Persian subtitles", AppColors.Text)
    }
  }
}

@Composable
private fun Badge(text: String, color: Color) {
  Text(
    text,
    modifier = Modifier.background(color.copy(alpha = 0.14f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
    style = MaterialTheme.typography.labelSmall,
    color = color,
    maxLines = 1,
  )
}
