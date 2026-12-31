package wtf.mahdi.tv30nama

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import wtf.mahdi.tv30nama.data.model.ImageUrlSelector
import wtf.mahdi.tv30nama.domain.ImageSet

class ImageUrlSelectorTest {
  @Test
  fun cardsPreferMediumAndNeverStartWithTheBiggest() {
    assertEquals("m", ImageUrlSelector.poster(ImageSet("s", "m", "l", "c")))
    assertEquals("s", ImageUrlSelector.poster(ImageSet("s", " ", "l", "c")))
    assertEquals("l", ImageUrlSelector.poster(ImageSet(posterLarge = "l", cover = "c")))
    assertEquals("c", ImageUrlSelector.poster(ImageSet(cover = "c")))
  }

  @Test
  fun backdropsPreferTheCoverThenTheBiggestPoster() {
    assertEquals("c", ImageUrlSelector.backdrop(ImageSet("s", "m", "l", "c")))
    assertEquals("l", ImageUrlSelector.backdrop(ImageSet("s", "m", "l", "")))
    assertEquals("s", ImageUrlSelector.backdrop(ImageSet("s")))
  }

  @Test
  fun nothingToShow() {
    assertNull(ImageUrlSelector.poster(ImageSet()))
    assertNull(ImageUrlSelector.backdrop(ImageSet(cover = "")))
  }
}
