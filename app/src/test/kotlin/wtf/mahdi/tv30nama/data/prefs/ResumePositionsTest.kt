package wtf.mahdi.tv30nama.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumePositionsTest {
  @Test
  fun keepsOnlyTheMostRecentlySavedEntries() {
    var positions = emptyMap<String, Long>()
    repeat(ResumePositions.MAX_ENTRIES) { positions = ResumePositions.save(positions, "$it", 1000, 0) }
    positions = ResumePositions.save(positions, "0", 2000, 0)
    positions = ResumePositions.decode(ResumePositions.encode(positions))
    positions = ResumePositions.save(positions, "new", 1000, 0)

    assertEquals(ResumePositions.MAX_ENTRIES, positions.size)
    assertEquals(2000L, positions["0"])
    assertFalse("1" in positions)
    assertTrue("new" in positions)
  }

  @Test
  fun clearsAtZeroAndInTheLastFivePercent() {
    val stored = mapOf("a" to 500L)
    assertTrue(ResumePositions.save(stored, "a", 0, 1000).isEmpty())
    assertTrue(ResumePositions.save(stored, "a", 950, 1000).isEmpty())
    assertEquals(949L, ResumePositions.save(stored, "a", 949, 1000)["a"])
  }

  @Test
  fun corruptTextIsEmpty() {
    assertTrue(ResumePositions.decode("{oops").isEmpty())
    assertTrue(ResumePositions.decode("[1]").isEmpty())
  }
}
