package wtf.mahdi.tv30nama.player

import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import wtf.mahdi.tv30nama.domain.OnlineSubtitle
import wtf.mahdi.tv30nama.domain.SubtitleQuery
import wtf.mahdi.tv30nama.domain.SubtitleRepository
import wtf.mahdi.tv30nama.domain.SubtitleTrack
import wtf.mahdi.tv30nama.player.SubtitleSlot.PRIMARY
import wtf.mahdi.tv30nama.player.SubtitleSlot.SECOND

@OptIn(ExperimentalCoroutinesApi::class)
class SubtitleControllerTest {
  private object NoRepository : SubtitleRepository {
    override suspend fun isConfigured() = false
    override suspend fun search(query: SubtitleQuery): List<OnlineSubtitle> = emptyList()
    override suspend fun download(subtitle: OnlineSubtitle, query: SubtitleQuery): SubtitleTrack = error("unused")
    override suspend fun localCopy(track: SubtitleTrack): File = error("unused")
    override suspend fun cacheSizeBytes() = 0L
    override suspend fun clearCache() = Unit
  }

  private fun timeline(text: String, startMs: Long, endMs: Long) = SubtitleTimeline(listOf(SubtitleCue(startMs, endMs, text)))

  @Test
  fun `both slots follow the clock, each with its own offset`() = runTest {
    val controller = SubtitleController(backgroundScope, NoRepository, { currentTime }, { true })
    fun shown() = controller.frame.value.lines.map { it.slot to it.text }
    // Second first: the order on screen must not depend on what loaded sooner.
    controller.show(SECOND, timeline("da", 1_000, 2_000))
    controller.show(PRIMARY, timeline("fa", 1_000, 2_000))
    runCurrent()
    assertEquals(emptyList<Any>(), shown())
    advanceTimeBy(1_100)
    assertEquals(listOf(PRIMARY to "fa", SECOND to "da"), shown())

    controller.setOffset(SECOND, 1_500)
    assertEquals(listOf(PRIMARY to "fa"), shown())
    advanceTimeBy(1_500)
    assertEquals(listOf(SECOND to "da"), shown())

    controller.clear(SECOND)
    assertEquals(emptyList<Any>(), shown())
  }
}
