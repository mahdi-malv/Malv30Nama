package wtf.mahdi.tv30nama.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleParserTest {
  @Test
  fun `parses srt with bom, crlf, tags and persian text`() {
    val cues =
      SubtitleParser.parse(
        "\uFEFF1\r\n00:00:01,500 --> 00:00:03,000\r\n<i>سلام</i> دنیا\r\n<font color=\"#fff\">خط دوم</font>\r\n\r\n" +
          "2\r\n01:00:00,000 --> 01:00:01,000\r\n{\\an8}Top &amp; 3 < 4\r\n"
      )
    assertEquals(SubtitleCue(1_500, 3_000, "سلام دنیا\nخط دوم"), cues[0])
    assertEquals(SubtitleCue(3_600_000, 3_601_000, "Top & 3 < 4", top = true), cues[1])
  }

  @Test
  fun `parses vtt with header, note, identifiers, settings and short times`() {
    val cues =
      SubtitleParser.parse(
        """
        WEBVTT - title

        STYLE
        ::cue { color: red }

        NOTE a comment

        intro
        00:01.000 --> 00:02.000 line:10% align:center
        <v Bob>Hi <00:01.500>there

        00:03.000 --> 00:04.000 line:-1
        Bottom
        """
          .trimIndent()
      )
    assertEquals(
      listOf(SubtitleCue(1_000, 2_000, "Hi there", top = true), SubtitleCue(3_000, 4_000, "Bottom")),
      cues,
    )
  }

  @Test
  fun `survives missing blank lines, broken and empty cues, and wrong order`() {
    val cues =
      SubtitleParser.parse(
        """
        1
        00:00:05,000 --> 00:00:06,000
        five
        2
        00:00:01,5 --> 00:00:02,000
        one
        3
        00:00:09,000 --> 00:00:08,000
        backwards

        4
        00:00:10,000 --> 00:00:11,000

        5
        garbage --> garbage
        lost
        """
          .trimIndent()
      )
    assertEquals(listOf(SubtitleCue(1_500, 2_000, "one"), SubtitleCue(5_000, 6_000, "five")), cues)
  }

  @Test
  fun `keeps a number that is the dialogue`() {
    val cues = SubtitleParser.parse("1\n00:00:01,000 --> 00:00:02,000\n42\n\n2\n00:00:03,000 --> 00:00:04,000\nx")
    assertEquals(listOf("42", "x"), cues.map { it.text })
  }

  @Test
  fun `returns nothing for text that is no subtitle`() {
    assertTrue(SubtitleParser.parse("").isEmpty())
    assertTrue(SubtitleParser.parse("<html>404</html>").isEmpty())
  }

  @Test
  fun `timeline finds overlapping cues and the next change`() {
    val long = SubtitleCue(0, 10_000, "long")
    val short = SubtitleCue(1_000, 2_000, "short")
    val late = SubtitleCue(12_000, 13_000, "late")
    val timeline = SubtitleTimeline(listOf(long, short, late))
    assertEquals(listOf(long, short), timeline.activeAt(1_000))
    assertEquals(listOf(long), timeline.activeAt(2_000))
    assertTrue(timeline.activeAt(11_000).isEmpty())
    assertTrue(timeline.activeAt(-500).isEmpty())
    assertEquals(0L, timeline.nextChangeAfter(-500))
    assertEquals(2_000L, timeline.nextChangeAfter(1_500))
    assertEquals(12_000L, timeline.nextChangeAfter(10_000))
    assertNull(timeline.nextChangeAfter(13_000))
  }

  @Test
  fun `persian lines are rtl even when they begin with a latin name`() {
    assertTrue(isRtlText("Batman برگشت"))
    assertTrue(isRtlText("- سلام"))
    assertFalse(isRtlText("Hello 123"))
  }
}
