package wtf.mahdi.tv30nama.ui.player

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import wtf.mahdi.tv30nama.data.prefs.SubtitleStyleKeys
import wtf.mahdi.tv30nama.domain.Settings
import wtf.mahdi.tv30nama.domain.SubtitlePosition
import wtf.mahdi.tv30nama.domain.SubtitleStyle
import wtf.mahdi.tv30nama.player.SubtitleLine
import wtf.mahdi.tv30nama.player.SubtitleSlot

class SubtitleStyleTest {
  private val settings = Settings()

  @Test
  fun `the two subtitles start at opposite ends`() {
    assertEquals(SubtitlePosition.BOTTOM, settings.subtitleStyle.position)
    assertEquals(SubtitlePosition.TOP, settings.secondSubtitleStyle.position)
  }

  @Test
  fun `changing one style leaves the other alone`() {
    val second = settings.withSubtitleStyle(SubtitleSlot.SECOND) { it.copy(fontSizeSp = 16) }
    assertEquals(16, second.secondSubtitleStyle.fontSizeSp)
    assertEquals(settings.subtitleStyle, second.subtitleStyle)

    val first = settings.withSubtitleStyle(SubtitleSlot.PRIMARY) { it.copy(fontSizeSp = 40) }
    assertEquals(40, first.subtitleStyle.fontSizeSp)
    assertEquals(settings.secondSubtitleStyle, first.secondSubtitleStyle)
  }

  @Test
  fun `lines the file puts at the top stay there`() {
    val bottom = SubtitleStyle(position = SubtitlePosition.BOTTOM)
    val top = SubtitleStyle(position = SubtitlePosition.TOP)
    assertFalse(SubtitleLine("a", top = false).isAtTop(bottom))
    assertTrue(SubtitleLine("a", top = true).isAtTop(bottom))
    assertTrue(SubtitleLine("a", top = false).isAtTop(top))
  }

  @Test
  fun `both styles are stored apart`() {
    val stored = mutablePreferencesOf()
    val first = SubtitleStyle(40, 0xFFFFE066, 0f, SubtitlePosition.TOP)
    val second = SubtitleStyle(16, 0xFF8BE9FD, 1f, SubtitlePosition.BOTTOM)
    SubtitleStyleKeys("subtitle").write(stored, first)
    SubtitleStyleKeys("second_subtitle").write(stored, second)
    assertEquals(first, SubtitleStyleKeys("subtitle").read(stored, SubtitleStyle()))
    assertEquals(second, SubtitleStyleKeys("second_subtitle").read(stored, SubtitleStyle()))
  }

  @Test
  fun `missing or unknown values fall back to the defaults`() {
    val stored = mutablePreferencesOf(stringPreferencesKey("second_subtitle_position") to "SIDEWAYS")
    val defaults = settings.secondSubtitleStyle
    assertEquals(defaults, SubtitleStyleKeys("second_subtitle").read(stored, defaults))
  }
}
