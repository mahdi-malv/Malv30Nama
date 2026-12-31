package wtf.mahdi.tv30nama.player

import java.io.IOException
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import wtf.mahdi.tv30nama.domain.CatalogRepository
import wtf.mahdi.tv30nama.domain.PlayableSource
import wtf.mahdi.tv30nama.domain.PreferencesStore
import wtf.mahdi.tv30nama.domain.Settings
import wtf.mahdi.tv30nama.domain.SourceKind

class ProgressSaverTest {
  private val saved = mutableListOf<Long>()
  private var reports = 0

  private val preferences =
    object : PreferencesStore {
      override val settings = emptyFlow<Settings>()
      override suspend fun current() = Settings()
      override suspend fun update(transform: (Settings) -> Settings) = Unit
      override suspend fun resumePosition(postId: String, season: Int?, episode: Int?) = 0L
      override suspend fun saveResumePosition(
        postId: String,
        season: Int?,
        episode: Int?,
        positionMs: Long,
        durationMs: Long,
      ) {
        saved += positionMs
        if (positionMs == 1L) throw IOException("disk full")
      }
    }
  private val catalog =
    Proxy.newProxyInstance(javaClass.classLoader, arrayOf(CatalogRepository::class.java)) { _, method, _ ->
      check(method.name == "reportProgress")
      reports++
      Unit
    } as CatalogRepository
  private val source = PlayableSource("s", SourceKind.HLS, "http://localhost/s", quality = "Auto")

  private fun TestScope.saver() = ProgressSaver("1", preferences, catalog, backgroundScope)

  @Test
  fun `ignores a video that never started`() = runTest {
    saver().save(source, 5_000, durationMs = 0)
    advanceUntilIdle()
    assertEquals(0, saved.size + reports)
  }

  @Test
  fun `saves in order and survives a failed save`() = runTest {
    val saver = saver()
    listOf(1L, 2L, 3L).forEach { saver.save(source, it, 100) }
    testScheduler.runCurrent()
    assertEquals(listOf(1L, 2L, 3L), saved)
    assertEquals(3, reports)
  }
}
