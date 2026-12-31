package wtf.mahdi.tv30nama.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import wtf.mahdi.tv30nama.domain.EpisodeRef
import wtf.mahdi.tv30nama.domain.PlayableSource
import wtf.mahdi.tv30nama.domain.PlaybackCatalog
import wtf.mahdi.tv30nama.domain.PlayerArgs
import wtf.mahdi.tv30nama.domain.SkipKind
import wtf.mahdi.tv30nama.domain.SkipRange
import wtf.mahdi.tv30nama.domain.SourceKind

class PlayerLogicTest {
  private fun source(id: String, height: Int = 1080, kind: SourceKind = SourceKind.DIRECT, episode: Int? = null) =
    PlayableSource(
      id = id,
      kind = kind,
      url = "http://localhost/$id",
      season = episode?.let { 1 },
      episode = episode,
      quality = "${height}p",
      height = height,
    )

  @Test
  fun `taps add up and are taken once`() {
    val seek = SeekAccumulator()
    seek.press(forward = true, repeat = false, nowMs = 0, positionMs = 60_000, durationMs = 600_000)
    seek.press(forward = true, repeat = false, nowMs = 100, positionMs = 60_100, durationMs = 600_000)
    assertEquals(80_000L, seek.take())
    assertNull(seek.take())
  }

  @Test
  fun `holding is rate limited and accelerates`() {
    val seek = SeekAccumulator()
    seek.press(true, repeat = false, nowMs = 0, positionMs = 0, durationMs = 7_200_000)
    for (t in 50L..1_000L step 50) seek.press(true, repeat = true, nowMs = t, positionMs = 0, durationMs = 7_200_000)
    assertEquals(60_000L, seek.target)
    val before = seek.target!!
    seek.press(true, repeat = true, nowMs = 5_000, positionMs = 0, durationMs = 7_200_000)
    assertEquals(before + 60_000, seek.target)
  }

  @Test
  fun `seeking stays inside the video`() {
    val seek = SeekAccumulator()
    assertEquals(0L, seek.press(false, false, 0, positionMs = 3_000, durationMs = 100_000))
    seek.take()
    assertEquals(95_000L, seek.press(true, false, 0, positionMs = 90_000, durationMs = 100_000))
    seek.take()
    // Already past the margin: must not jump backwards.
    assertEquals(98_000L, seek.press(true, false, 0, positionMs = 98_000, durationMs = 100_000))
  }

  @Test
  fun `pill follows skip ranges and the end of the episode`() {
    val s = source("a").copy(skipRanges = listOf(SkipRange(SkipKind.INTRO, 10_000, 40_000)))
    val next = EpisodeRef(1, 2)
    val duration = 1_800_000L
    assertNull(pillAt(9_999, duration, s, next))
    assertEquals(PlayerPill.Skip(SkipKind.INTRO, 40_000), pillAt(10_000, duration, s, next))
    assertNull(pillAt(39_500, duration, s, next))
    assertEquals(PlayerPill.NextEpisode(next), pillAt(duration - 30_000, duration, s, next))
    assertNull(pillAt(duration - 30_000, duration, s, next = null))
    assertNull(pillAt(0, 0, s, next))
  }

  @Test
  fun `picks the first episode and its neighbours`() {
    val catalog = PlaybackCatalog("1", listOf(source("b", episode = 2), source("a", episode = 1)))
    assertEquals(EpisodeRef(1, 1), catalog.initialEpisode(PlayerArgs("1", "t")))
    assertEquals(EpisodeRef(1, 2), catalog.initialEpisode(PlayerArgs("1", "t", sourceId = "b")))
    assertEquals(EpisodeRef(1, 2), catalog.initialEpisode(PlayerArgs("1", "t", season = 1, episode = 2)))
    assertEquals(EpisodeRef(1, 2), catalog.episodeAfter(EpisodeRef(1, 1)))
    assertNull(catalog.episodeAfter(EpisodeRef(1, 2)))
    assertNull(catalog.episodeBefore(EpisodeRef(1, 1)))
    assertNull(catalog.episodeAfter(null))
    assertNull(PlaybackCatalog("1", listOf(source("m"))).initialEpisode(PlayerArgs("1", "t")))
  }

  @Test
  fun `automatic choice stays within the preferred resolution`() {
    val uhd = source("4k", 2160)
    val fhd = source("fhd", 1080)
    val hd = source("hd", 720)
    val auto = source("auto", 0, SourceKind.HLS)
    val unknown = source("unknown", 0)
    fun pick(max: Int, vararg candidates: PlayableSource, previous: PlayableSource? = null) =
      closestSource(previous, candidates.toList(), max)?.id

    assertEquals("4k", pick(0, uhd, fhd))
    assertEquals("fhd", pick(1080, uhd, fhd, hd))
    assertEquals("hd", pick(1080, uhd, hd))
    assertEquals("auto", pick(1080, uhd, auto))
    assertEquals("unknown", pick(1080, uhd, unknown))
    // Nothing fits, so the smallest.
    assertEquals("fhd", pick(720, uhd, fhd))
    assertNull(pick(1080))
    // An episode that only had 4K doesn't pull the next one up.
    assertEquals("fhd", pick(1080, uhd, fhd, hd, previous = uhd))
    assertEquals("hd", pick(1080, uhd, fhd, hd, previous = hd))
  }

  @Test
  fun `next episode keeps kind and quality`() {
    val candidates = listOf(source("4k", 2160), source("hls", 1080, SourceKind.HLS), source("fhd", 1080))
    assertEquals("fhd", closestSource(source("x", 1080), candidates)?.id)
    assertEquals("4k", closestSource(null, candidates)?.id)
    assertNull(closestSource(source("x"), emptyList()))
  }

  @Test
  fun `next untried source wraps around and runs out`() {
    val sources = listOf(source("a"), source("b"), source("c"))
    assertEquals("c", nextUntried(sources[1], sources, setOf("b"))?.id)
    assertEquals("a", nextUntried(sources[2], sources, setOf("b", "c"))?.id)
    assertNull(nextUntried(sources[0], sources, setOf("a", "b", "c")))
  }

  @Test
  fun `languages match across notations`() {
    assertTrue(matchesLanguage("per", null, "fa"))
    assertTrue(matchesLanguage("fa-IR", null, "fa"))
    assertTrue(matchesLanguage(null, "زیرنویس فارسی", "fa"))
    assertFalse(matchesLanguage("en", "Persian", "fa"))
    assertTrue(matchesLanguage("dan", null, "da"))
    assertTrue(matchesLanguage("Danish", null, "da"))
    assertTrue(matchesLanguage(null, "Dansk SDH", "da"))
    assertFalse(matchesLanguage(null, null, "fa"))
    assertFalse(matchesLanguage("fa", null, ""))
  }

  @Test
  fun `formats time and offset`() {
    assertEquals("0:05", formatTime(5_900))
    assertEquals("1:02:03", formatTime(3_723_000))
    assertEquals("0.25 s later", formatOffset(250))
    assertEquals("1.50 s earlier", formatOffset(-1_500))
  }
}
