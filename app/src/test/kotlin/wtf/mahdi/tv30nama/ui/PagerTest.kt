package wtf.mahdi.tv30nama.ui

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import wtf.mahdi.tv30nama.domain.AppException
import wtf.mahdi.tv30nama.domain.Page
import wtf.mahdi.tv30nama.ui.browse.Pager

@OptIn(ExperimentalCoroutinesApi::class)
class PagerTest {
  private fun page(number: Int, more: Boolean, vararg items: Int) = Page(items.toList(), number, more)

  @Test
  fun `appends pages, drops duplicates and stops at the end`() = runTest {
    val requested = mutableListOf<Int>()
    val pager = Pager<Int>(backgroundScope) { it }
    pager.start {
      requested += it
      if (it == 1) page(1, true, 1, 2, 2) else page(2, false, 2, 3)
    }
    runCurrent()
    assertEquals(listOf(1, 2), pager.state.value.items)
    pager.loadNext()
    pager.loadNext()
    runCurrent()
    assertEquals(listOf(1, 2, 3), pager.state.value.items)
    pager.loadNext()
    runCurrent()
    assertEquals(listOf(1, 2), requested)
  }

  @Test
  fun `skips one page of repeats but gives up after two`() = runTest {
    val requested = mutableListOf<Int>()
    val pager = Pager<Int>(backgroundScope) { it }
    pager.start {
      requested += it
      if (it == 3) page(3, true, 2) else page(it, true, 1)
    }
    runCurrent()
    pager.loadNext()
    runCurrent()
    assertEquals(listOf(1, 2), pager.state.value.items)
    pager.loadNext()
    runCurrent()
    pager.loadNext()
    runCurrent()
    assertEquals(listOf(1, 2, 3, 4, 5), requested)
    assertFalse(pager.state.value.loading)
  }

  @Test
  fun `keeps items on a failed page and resumes only on retry`() = runTest {
    var fail = true
    val requested = mutableListOf<Int>()
    val pager = Pager<Int>(backgroundScope) { it }
    pager.start {
      requested += it
      if (it == 2 && fail) throw AppException.Network()
      page(it, it < 2, it)
    }
    runCurrent()
    pager.loadNext()
    runCurrent()
    assertEquals(listOf(1), pager.state.value.items)
    assertNotNull(pager.state.value.error)
    pager.loadNext()
    runCurrent()
    assertEquals(listOf(1, 2), requested)
    fail = false
    pager.retry()
    runCurrent()
    assertEquals(listOf(1, 2), pager.state.value.items)
    assertNull(pager.state.value.error)
  }

  @Test
  fun `a new list ignores the late answer of the old one`() = runTest {
    val gate = CompletableDeferred<Unit>()
    val pager = Pager<Int>(backgroundScope) { it }
    pager.start {
      try {
        gate.await()
      } catch (e: Exception) {
        throw IOException("Canceled")
      }
      page(1, false, 99)
    }
    runCurrent()
    pager.start { page(1, false, 1) }
    gate.complete(Unit)
    runCurrent()
    assertEquals(listOf(1), pager.state.value.items)
    assertNull(pager.state.value.error)
  }

  @Test
  fun `refresh reloads every shown page and keeps items on failure`() = runTest {
    var offset = 0
    val pager = Pager<Int>(backgroundScope) { it }
    pager.start {
      if (offset < 0) throw AppException.Network()
      page(it, true, it * 10 + offset)
    }
    runCurrent()
    pager.loadNext()
    runCurrent()
    offset = 1
    pager.refresh()
    runCurrent()
    assertEquals(listOf(11, 21), pager.state.value.items)
    offset = -1
    pager.refresh()
    runCurrent()
    assertEquals(listOf(11, 21), pager.state.value.items)
    assertNull(pager.state.value.error)
    offset = 1
    pager.loadNext()
    runCurrent()
    assertEquals(listOf(11, 21, 31), pager.state.value.items)
  }

  @Test
  fun `an item can be removed and put back once`() = runTest {
    val pager = Pager<Int>(backgroundScope) { it }
    pager.start { page(1, false, 1, 2, 3) }
    runCurrent()
    pager.remove(2)
    assertEquals(listOf(1, 3), pager.state.value.items)
    pager.insert(1, 2)
    pager.insert(1, 2)
    assertEquals(listOf(1, 2, 3), pager.state.value.items)
  }

  @Test
  fun `a remembered page shows at once and is replaced quietly`() = runTest {
    val gate = CompletableDeferred<Unit>()
    val requested = mutableListOf<Int>()
    val pager = Pager<Int>(backgroundScope) { it }
    pager.start(cached = { page(1, true, 1, 2) }) {
      requested += it
      gate.await()
      if (it == 1) page(1, true, 3, 1) else page(2, false, 4)
    }
    runCurrent()
    assertEquals(listOf(1, 2), pager.state.value.items)
    assertFalse(pager.state.value.loading)
    assertTrue(pager.state.value.refreshing)
    // Has to wait for the refresh; the grid asks again after it.
    pager.loadNext()
    gate.complete(Unit)
    runCurrent()
    assertEquals(listOf(3, 1), pager.state.value.items)
    assertFalse(pager.state.value.refreshing)
    pager.loadNext()
    runCurrent()
    assertEquals(listOf(3, 1, 4), pager.state.value.items)
    assertEquals(listOf(1, 2), requested)
  }

  @Test
  fun `a remembered page survives a failed refresh, and nothing remembered is an ordinary start`() = runTest {
    val pager = Pager<Int>(backgroundScope) { it }
    pager.start(cached = { page(1, false, 1) }) { throw AppException.Network() }
    runCurrent()
    assertEquals(listOf(1), pager.state.value.items)
    assertNull(pager.state.value.error)
    assertFalse(pager.state.value.refreshing)

    pager.start(cached = { null }) { throw AppException.Network() }
    runCurrent()
    assertNotNull(pager.state.value.error)
    assertFalse(pager.state.value.loading)
  }

  @Test
  fun `removing an item beats the refresh under way`() = runTest {
    val gate = CompletableDeferred<Unit>()
    val pager = Pager<Int>(backgroundScope) { it }
    pager.start(cached = { page(1, false, 1, 2) }) {
      gate.await()
      page(1, false, 1, 2)
    }
    runCurrent()
    pager.remove(1)
    gate.complete(Unit)
    runCurrent()
    assertEquals(listOf(2), pager.state.value.items)
    assertFalse(pager.state.value.refreshing)
  }
}
