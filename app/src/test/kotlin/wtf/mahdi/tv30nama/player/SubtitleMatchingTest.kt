package wtf.mahdi.tv30nama.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import wtf.mahdi.tv30nama.domain.OnlineSubtitle
import wtf.mahdi.tv30nama.domain.PlayableSource
import wtf.mahdi.tv30nama.domain.SourceKind
import wtf.mahdi.tv30nama.domain.SubtitleTrack
import wtf.mahdi.tv30nama.player.SubtitleSlot.PRIMARY
import wtf.mahdi.tv30nama.player.SubtitleSlot.SECOND

class SubtitleMatchingTest {
  private val both = mapOf(PRIMARY to "fa", SECOND to "en")

  private fun embedded(key: String, language: String, detail: String? = null) =
    TrackOption(key, language, detail, language, selected = false, supported = true)

  private fun file(language: String) = SubtitleTrack("f-$language", language, language, "https://x/$language.vtt")

  private fun online(name: String, language: String = "fa") = OnlineSubtitle(name, name, language, url = "/$name.zip")

  @Test
  fun `a stream takes both languages from its own files`() {
    val plan = planSubtitles(both, listOf(embedded("0:0", "fa")), listOf(file("fa"), file("en")), preferEmbedded = false)
    assertEquals(mapOf(PRIMARY to SubtitlePick.Separate(file("fa")), SECOND to SubtitlePick.Separate(file("en"))), plan)
  }

  @Test
  fun `only one slot gets an embedded track`() {
    val tracks = listOf(embedded("0:0", "per", "Forced"), embedded("0:1", "per"), embedded("0:2", "eng"))
    assertEquals(mapOf(PRIMARY to SubtitlePick.Embedded("0:1")), planSubtitles(both, tracks, emptyList(), true))
    assertEquals(
      mapOf(PRIMARY to SubtitlePick.Embedded("0:1"), SECOND to SubtitlePick.Separate(file("en"))),
      planSubtitles(both, tracks, listOf(file("fa"), file("en")), true),
    )
  }

  @Test
  fun `the first language yields the embedded track when that fills both slots`() {
    val tracks = listOf(embedded("0:1", "fa"), embedded("0:2", "en"))
    assertEquals(
      mapOf(PRIMARY to SubtitlePick.Separate(file("fa")), SECOND to SubtitlePick.Embedded("0:2")),
      planSubtitles(both, tracks, listOf(file("fa")), true),
    )
  }

  @Test
  fun `slots without a match are left out`() {
    assertTrue(planSubtitles(both, listOf(embedded("0:0", "de")), listOf(file("ar")), true).isEmpty())
    assertEquals(setOf(SECOND), planSubtitles(mapOf(SECOND to "da"), emptyList(), listOf(file("da")), false).keys)
  }

  @Test
  fun `picks the release of the playing file`() {
    val source =
      PlayableSource(
        "1", SourceKind.DIRECT, "https://x/Show.S01E02.1080p.BluRay.x265-PSA.mkv?token=HDTV", quality = "1080p", encoder = "PSA",
      )
    assertFalse("HDTV" in source.releaseHints())
    val list = listOf(online("Show.S01E02.HDTV.x264-LOL"), online("Show.S01E02.720p.WEB-DL"), online("Show S01 BDRip PSA"))
    assertEquals("Show S01 BDRip PSA", pickReleases(mapOf(SECOND to list), source.releaseHints(), title = "Show")[SECOND]?.id)
  }

  @Test
  fun `a pair comes from one release when the source says nothing`() {
    val picks =
      pickReleases(
        mapOf(
          PRIMARY to listOf(online("Film.HDTV-LOL"), online("Film.BluRay-SPARKS")),
          SECOND to listOf(online("Film.WEB-NTb", "da"), online("Film.Blu-Ray-SPARKS", "da")),
        ),
        source = "Auto master.m3u8",
        title = "Film",
      )
    assertEquals(listOf("Film.BluRay-SPARKS", "Film.Blu-Ray-SPARKS"), picks.values.map { it.id })
  }

  @Test
  fun `a single subtitle follows the partner on screen`() {
    val list = listOf(online("Film.HDTV-LOL"), online("Film.WEBRip-NTb"))
    assertEquals("Film.WEBRip-NTb", pickReleases(mapOf(PRIMARY to list), "", partner = "Film.WEB-DL.NTb")[PRIMARY]?.id)
    assertTrue(pickReleases(mapOf(PRIMARY to emptyList()), "").isEmpty())
  }
}
