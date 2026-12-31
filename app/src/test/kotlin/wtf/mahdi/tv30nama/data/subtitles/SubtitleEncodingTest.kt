package wtf.mahdi.tv30nama.data.subtitles

import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import wtf.mahdi.tv30nama.domain.AppException

class SubtitleEncodingTest {
  @get:Rule val folder = TemporaryFolder()

  private val persian = "1\n00:00:01,000 --> 00:00:02,000\nسلام، پدر گرامی چطوری؟\n"

  @Test
  fun decodesUtf8WithAndWithoutBom() {
    val bytes = persian.toByteArray()
    assertEquals(persian, SubtitleEncoding.decode(bytes))
    assertEquals(persian, SubtitleEncoding.decode(byteArrayOf(-17, -69, -65) + bytes))
  }

  @Test
  fun decodesUtf16WithAndWithoutBom() {
    assertEquals(persian, SubtitleEncoding.decode(byteArrayOf(-1, -2) + persian.toByteArray(Charsets.UTF_16LE)))
    assertEquals(persian, SubtitleEncoding.decode(byteArrayOf(-2, -1) + persian.toByteArray(Charsets.UTF_16BE)))
    assertEquals(persian, SubtitleEncoding.decode(persian.toByteArray(Charsets.UTF_16LE)))
    assertEquals(persian, SubtitleEncoding.decode(persian.toByteArray(Charsets.UTF_16BE)))
  }

  @Test
  fun decodesWindows1256() {
    // The charset has no Persian yeh, so real files use the Arabic one.
    val text = persian.replace('ی', 'ي')
    assertEquals(text, SubtitleEncoding.decode(text.toByteArray(Charset.forName("windows-1256"))))
  }

  @Test
  fun builtInTableEqualsWindows1256() {
    val all = ByteArray(256) { it.toByte() }
    assertEquals(String(all, Charset.forName("windows-1256")), SubtitleEncoding.decodeWindows1256(all))
  }

  @Test
  fun oneBrokenByteDoesNotTurnUtf8IntoNoise() {
    val decoded = SubtitleEncoding.decode(persian.toByteArray() + byteArrayOf(-1))
    assertTrue(decoded.startsWith(persian))
  }

  @Test
  fun normalizeCleansLineEnds() {
    assertEquals("a\nb\nc", String(SubtitleEncoding.normalizeToUtf8("a\r\nb\rc".toByteArray())))
  }

  @Test
  fun movesOnlyClearlyMisplacedPunctuation() {
    fun fixed(line: String) = SubtitleEncoding.fixRtlPunctuation(line)
    assertEquals("سلام.", fixed(".سلام"))
    assertEquals("<i>سلام؟</i>", fixed("<i>؟سلام</i>"))
    for (untouched in listOf("سلام.", "...سلام", "- سلام", ".سلام!", ".NET", "Hello.", "(سلام)")) {
      assertEquals(untouched, fixed(untouched))
    }
    assertEquals("\u200FJohn به خانه رفت.", fixed("John به خانه رفت."))
  }

  @Test
  fun convertsAssToSrt() {
    val ass =
      """
      [Script Info]
      Title: x

      [Events]
      Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
      Dialogue: 0,0:01:02.50,0:01:04.00,Default,,0,0,0,,{\i1}Second{\i0}, with comma\Nline two
      Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,First
      Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,{\p1}m 0 0 l 10 10{\p0}
      """.trimIndent()
    val result = SubtitleFormat.toPlayable(ass.toByteArray())!!
    assertEquals("srt", result.extension)
    assertEquals(
      "1\n00:00:01,000 --> 00:00:02,000\nFirst\n\n" +
        "2\n00:01:02,500 --> 00:01:04,000\nSecond, with comma\nline two\n\n",
      result.text,
    )
  }

  @Test
  fun recognisesFormatByContent() {
    assertEquals("vtt", SubtitleFormat.toPlayable("WEBVTT\n\n00:01.000 --> 00:02.000\nx".toByteArray())!!.extension)
    assertNull(SubtitleFormat.toPlayable("<html>not found</html>".toByteArray()))
  }

  @Test
  fun picksTheEpisodeFromASeasonPack() {
    val zip =
      zip("Show.S01E01.srt" to cue("one"), "Show.S01E02.srt" to cue("two"), "Show.S02E02.srt" to cue("other"))
    assertTrue("two" in SubtitleArchive().extract(zip, 1, 2).text)
    val error = assertThrows(AppException.Server::class.java) { SubtitleArchive().extract(zip, 1, 9) }
    assertTrue("episode" in error.message!!)
  }

  @Test
  fun matchesEpisodeNames() {
    fun matches(name: String, season: Int = 1, episode: Int = 2) = EpisodeMatcher.score(name, season, episode) > 0
    for (name in
      listOf(
        "Show.S01E02.1080p.srt", "show s1 e2.srt", "Show 1x02.srt", "Show - E02.srt", "Episode 2.srt", "02.srt",
        "Season 1/E02 720p.srt", "Show.S01E01E02.srt", "Show.S01E01-E03.srt", "Show.1920x1080.S01E02.srt",
        "Show_S01E02_x264.srt",
      )) assertTrue(name, matches(name))
    for (name in
      listOf(
        "Show.S01E12.srt", "Show.S01E20.srt", "Show.S11E02.srt", "Show 2x02.srt", "Season 2/E02.srt",
        "Show.S01E01-10bit.srt", "Show.S01E01-720p.srt", "Movie.2002.srt",
      )) assertTrue(name, !matches(name))
  }

  @Test
  fun loneFileIsAcceptedUnlessItNamesAnotherEpisode() {
    assertTrue("x" in SubtitleArchive().extract(zip("persian.srt" to cue("x")), 1, 2).text)
    assertThrows(AppException.Server::class.java) {
      SubtitleArchive().extract(zip("Show.S01E03.srt" to cue("x")), 1, 2)
    }
  }

  @Test
  fun skipsOversizedEntries() {
    val bomb = cue("x".repeat(100_000))
    val archive = SubtitleArchive(maxEntryBytes = 10_000, maxTotalBytes = 15_000)
    assertThrows(AppException.Malformed::class.java) { archive.extract(zip("a.srt" to bomb), null, null) }
    assertTrue("ok" in archive.extract(zip("a.srt" to bomb, "b.srt" to cue("ok")), null, null).text)
    assertThrows(AppException.Malformed::class.java) {
      archive.extract(zip("a.srt" to bomb, "b.srt" to bomb, "c.srt" to cue("late")), null, null)
    }
  }

  @Test
  fun hostileEntryPathsWriteNothing() {
    val zip = zip("../../evil.srt" to cue("x"))
    val before = folder.root.walk().toList()
    // The JVM reads such an archive; Android 14+ refuses it. Neither may create a file.
    try {
      SubtitleArchive().extract(zip, null, null)
    } catch (_: AppException) {}
    assertEquals(before, folder.root.walk().toList())
  }

  @Test
  fun notAZipIsMalformed() {
    val file = folder.newFile().apply { writeText("PK nonsense") }
    assertThrows(AppException.Malformed::class.java) { SubtitleArchive().extract(file, null, null) }
  }

  private fun cue(text: String) = "1\n00:00:01,000 --> 00:00:02,000\n$text\n"

  private fun zip(vararg entries: Pair<String, String>): File =
    folder.newFile().apply { writeBytes(zipBytes(*entries)) }
}

internal fun zipBytes(vararg entries: Pair<String, String>): ByteArray {
  val out = java.io.ByteArrayOutputStream()
  ZipOutputStream(out).use { zip ->
    for ((name, text) in entries) {
      zip.putNextEntry(ZipEntry(name))
      zip.write(text.toByteArray())
      zip.closeEntry()
    }
  }
  return out.toByteArray()
}
