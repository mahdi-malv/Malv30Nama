package wtf.mahdi.tv30nama

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import wtf.mahdi.tv30nama.domain.DirectLink
import wtf.mahdi.tv30nama.domain.EpisodeRef
import wtf.mahdi.tv30nama.domain.HlsItem
import wtf.mahdi.tv30nama.domain.HlsVariant
import wtf.mahdi.tv30nama.domain.ResumePoint
import wtf.mahdi.tv30nama.domain.SourceKind
import wtf.mahdi.tv30nama.domain.SourceResolver
import wtf.mahdi.tv30nama.domain.SubtitleTrack

class SourceResolverTest {
  private fun link(id: String, quality: String, tags: List<String> = emptyList(), file: String = "$id.mkv", size: String? = null, episode: Int? = null) =
    DirectLink(id, "https://d.example/$file", episode?.let { 1 }, episode, quality, size = size, tags = tags)

  private val hls =
    HlsItem("77", "ot", variants = listOf(HlsVariant("720p", null, "https://s.example/7.m3u8"), HlsVariant("Auto", null, "https://s.example/a.m3u8")))

  @Test
  fun ranksDirectByHeightThenDynamicRangeThenHls() {
    val direct =
      listOf(
        link("a", "1080p", listOf("HDR", "10bit")),
        link("b", "4K"),
        link("c", "WEB-DL", file = "Film.2023.2160p.DV.HDR10.x265.mkv"),
        link("d", "480p"),
        link("e", "1080p", size = "2 GB"),
        link("f", "1080p", size = "900 MB"),
      )
    val sources = SourceResolver.resolve("1", direct, listOf(hls)).sources
    assertEquals(
      listOf("direct:c", "direct:b", "direct:a", "direct:e", "direct:f", "direct:d", "hls:77:auto", "hls:77:720p"),
      sources.map { it.id },
    )
    val best = sources.first()
    assertEquals("2160p", best.quality)
    assertEquals("HEVC", best.codec)
    assertTrue(best.hdr)
    assertEquals(listOf("Dolby Vision", "HDR"), best.tags)
  }

  @Test
  fun readsHeights() {
    val expected =
      mapOf("2160p" to 2160, "4K UHD" to 2160, "1080p (from 4K)" to 1080, "1920x800" to 1080, "Full HD" to 1080, "HD" to 720, "480" to 480, "x265" to null, "WEB-DL" to null, "HDRip" to null)
    expected.forEach { (text, height) -> assertEquals(text, height, SourceResolver.height(text)) }
  }

  @Test
  fun hdRipAndDvdAreNotHighDynamicRange() {
    val sources = SourceResolver.resolve("1", listOf(link("a", "720p HDRip"), link("b", "480p DVDRip x264")), emptyList()).sources
    assertTrue(sources.none { it.hdr })
    assertEquals("H.264", sources[1].codec)
    assertNull(sources[0].codec)
  }

  @Test
  fun dropsUnsafeUrlsButKeepsRawFileNames() {
    val urls = listOf("http://d.example/a.mkv", "ftp://d.example/a.mkv", "https:///a.mkv", "", "https://d.example/A [1080p] b.mkv?x=1|2")
    val sources = SourceResolver.resolve("1", urls.map { DirectLink("1", it) }, emptyList()).sources
    assertEquals(urls.last(), sources.single().url)
  }

  @Test
  fun idsAreUniqueAndSurviveNewSignatures() {
    fun ids(signature: String) =
      SourceResolver.resolve("1", listOf("a", "b").map { DirectLink(null, "https://d.example/$it.mkv?sig=$signature", quality = "1080p") }, emptyList()).sources.map { it.id }
    assertEquals(ids("1"), ids("2"))
    assertEquals(2, ids("1").toSet().size)
  }

  @Test
  fun episodesAndResumePointAreSharedByBothKinds() {
    val direct = listOf(link("s", "1080p", episode = 2), link("s", "1080p", file = "e1.mkv", episode = 1))
    val items = listOf(1, 2, 3).map { hls.copy(fileId = "f$it", season = 1, episode = it) }
    val catalog = SourceResolver.resolve("1", direct, items, ResumePoint("f2", 5_000))
    assertEquals(listOf(1, 2, 3).map { EpisodeRef(1, it) }, catalog.episodes)
    val second = catalog.sourcesFor(EpisodeRef(1, 2))
    assertEquals(listOf(SourceKind.DIRECT, SourceKind.HLS, SourceKind.HLS), second.map { it.kind })
    assertTrue(second.all { it.resumeMs == 5_000L })
    assertTrue(catalog.sourcesFor(EpisodeRef(1, 1)).all { it.resumeMs == 0L })
  }

  @Test
  fun directFilesBorrowTheSubtitlesOfTheirEpisode() {
    fun track(id: String) = SubtitleTrack(id, "Persian", "fa", "https://s.example/$id.vtt")
    val items = listOf(1, 2).map { hls.copy(fileId = "f$it", season = 1, episode = it, subtitles = listOf(track("t$it"))) }
    val catalog = SourceResolver.resolve("1", listOf(link("s", "1080p", episode = 2)), items)
    val direct = catalog.sources.single { it.kind == SourceKind.DIRECT }
    assertEquals(listOf("t2"), direct.subtitles.map { it.id })
    assertTrue(direct.persianSubtitle)
  }
}
