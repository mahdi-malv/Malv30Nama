package wtf.mahdi.tv30nama.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import wtf.mahdi.tv30nama.domain.EpisodeGuide
import wtf.mahdi.tv30nama.domain.TitleSummary
import wtf.mahdi.tv30nama.domain.TitleType

class TitleMetaTest {
  private val series =
    TitleSummary("1", "One Punch Man", type = TitleType.SERIES, year = "2015", imdbRating = "8.7", seasons = 3)

  @Test
  fun `rating bands change exactly at their limits`() {
    val expected =
      mapOf(
        "5.4" to RatingBand.LOW, "5.5" to RatingBand.FAIR, "6.4" to RatingBand.FAIR, "6.5" to RatingBand.GOOD,
        "8" to RatingBand.GOOD, "8.1" to RatingBand.GREAT, "9" to RatingBand.GREAT,
        "0" to null, "N/A" to null, "" to null, "NaN" to null, null to null,
      )
    assertEquals(expected, expected.keys.associateWith(::ratingBand))
  }

  @Test
  fun `episodes appear in braces only once known`() {
    assertEquals("3", seasonsLabel(series, null))
    assertEquals("3 (36)", seasonsLabel(series, EpisodeGuide(3, 36)))
    assertEquals("2 (24)", seasonsLabel(series.copy(seasons = null), EpisodeGuide(2, 24)))
    assertNull(seasonsLabel(series.copy(seasons = null), null))
    assertNull(seasonsLabel(series.copy(type = TitleType.MOVIE), EpisodeGuide(3, 36)))
    assertEquals("1 season, 1 episode", seasonsText(series.copy(seasons = 1), EpisodeGuide(1, 1)))
  }

  @Test
  fun `the description says what the card shows`() {
    assertEquals(
      "One Punch Man, series, 2015, 3 seasons, 36 episodes, IMDb 8.7",
      cardDescription(series, EpisodeGuide(3, 36), null),
    )
    assertEquals("One Punch Man, series, S1 E3, IMDb 8.7", cardDescription(series, null, "S1 E3"))
  }
}
