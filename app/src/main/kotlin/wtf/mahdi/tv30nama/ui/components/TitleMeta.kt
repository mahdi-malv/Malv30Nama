package wtf.mahdi.tv30nama.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import wtf.mahdi.tv30nama.LocalAppContainer
import wtf.mahdi.tv30nama.domain.EpisodeGuide
import wtf.mahdi.tv30nama.domain.TitleSummary
import wtf.mahdi.tv30nama.domain.TitleType
import wtf.mahdi.tv30nama.ui.theme.AppColors

/** Long enough that posters passing by in a fast scroll never ask for their guide. */
private const val GUIDE_DELAY_MS = 400L

enum class RatingBand { LOW, FAIR, GOOD, GREAT }

/** Null when there is no usable rating. */
fun ratingBand(rating: String?): RatingBand? {
  val value = rating?.trim()?.toDoubleOrNull()?.takeIf { it > 0 && it <= 10 } ?: return null
  return when {
    value < 5.5 -> RatingBand.LOW
    value < 6.5 -> RatingBand.FAIR
    value <= 8.0 -> RatingBand.GOOD
    else -> RatingBand.GREAT
  }
}

private val RatingBand.color: Color
  get() =
    when (this) {
      RatingBand.LOW -> AppColors.RatingLow
      RatingBand.FAIR -> AppColors.RatingFair
      RatingBand.GOOD -> AppColors.RatingGood
      RatingBand.GREAT -> AppColors.RatingGreat
    }

/** Draws nothing without a rating. [compact] leaves out the name, to cover less of a poster. */
@Composable
fun ImdbBadge(rating: String?, modifier: Modifier = Modifier, compact: Boolean = false) {
  val band = ratingBand(rating) ?: return
  Text(
    if (compact) rating.orEmpty() else "IMDb $rating",
    modifier = modifier.background(band.color, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp),
    style = MaterialTheme.typography.labelSmall,
    fontWeight = FontWeight.Bold,
    color = AppColors.Background,
    maxLines = 1,
  )
}

/** "3 (36)": seasons and, once the guide is there, episodes. Null for movies and when nothing is known. */
fun seasonsLabel(title: TitleSummary, guide: EpisodeGuide?): String? {
  if (title.type != TitleType.SERIES) return null
  val seasons = title.seasonCount(guide) ?: return null
  return if (guide != null && guide.episodeCount > 0) "$seasons (${guide.episodeCount})" else "$seasons"
}

/** "3 seasons, 36 episodes", for screens with room and for screen readers. */
fun seasonsText(title: TitleSummary, guide: EpisodeGuide?): String? {
  if (title.type != TitleType.SERIES) return null
  fun count(number: Int, noun: String) = if (number == 1) "1 $noun" else "$number ${noun}s"
  return listOfNotNull(
      title.seasonCount(guide)?.let { count(it, "season") },
      guide?.episodeCount?.takeIf { it > 0 }?.let { count(it, "episode") },
    )
    .joinToString()
    .ifEmpty { null }
}

private fun TitleSummary.seasonCount(guide: EpisodeGuide?): Int? = seasons ?: guide?.seasonCount?.takeIf { it > 0 }

/** Everything a card shows, in words. */
internal fun cardDescription(title: TitleSummary, guide: EpisodeGuide?, subtitle: String?): String =
  listOfNotNull(
      title.title,
      if (title.type == TitleType.SERIES) "series" else "movie",
      subtitle ?: title.year,
      if (subtitle == null) seasonsText(title, guide) else null,
      title.imdbRating?.takeIf { ratingBand(it) != null }?.let { "IMDb $it" },
    )
    .filter { it.isNotBlank() }
    .joinToString()

/** Null for movies, and for series until the guide is known. */
@Composable
internal fun rememberEpisodeGuide(title: TitleSummary): EpisodeGuide? {
  val id = title.imdbId.takeIf { title.type == TitleType.SERIES } ?: return null
  val guides = LocalAppContainer.current.episodeGuide
  var guide by remember(id) { mutableStateOf(guides.known(id)) }
  LaunchedEffect(id) {
    delay(GUIDE_DELAY_MS)
    guides.guide(id)?.let { guide = it }
  }
  return guide
}
