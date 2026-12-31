package wtf.mahdi.tv30nama.data.cache

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JsonCacheTest {
  @get:Rule val folder = TemporaryFolder()
  private val directory by lazy { File(folder.root, "catalog") }

  @Test
  fun entriesBelongToOneTokenAndNeverNameIt() = runBlocking {
    val cache = JsonCache(directory)
    cache.write("secret", "home", JsonPrimitive("a"))
    assertEquals(JsonPrimitive("a"), JsonCache(directory).read("secret", "home"))
    assertNull(cache.read("other", "home"))
    assertFalse(directory.list()!!.any { "secret" in it })
    cache.clear()
    assertNull(cache.read("secret", "home"))
  }

  @Test
  fun aDamagedFileIsAMiss() = runBlocking {
    val cache = JsonCache(directory)
    cache.write("t", "home", JsonPrimitive("a"))
    directory.listFiles()!!.single().writeText("""{"posts":[""")
    assertNull(cache.read("t", "home"))
    assertEquals(0, directory.list()!!.size)
  }

  @Test
  fun theLeastRecentlyUsedEntriesAndLeftoversGo() = runBlocking {
    val cache = JsonCache(directory, maxFiles = 2)
    cache.write("t", "old", JsonPrimitive(1))
    directory.listFiles()!!.single().setLastModified(1_000)
    File(directory, "write1.tmp").writeText("x")
    cache.write("t", "a", JsonPrimitive(2))
    cache.write("t", "b", JsonPrimitive(3))
    assertNull(cache.read("t", "old"))
    assertEquals(JsonPrimitive(2), cache.read("t", "a"))
    assertTrue(directory.list()!!.none { it.endsWith(".tmp") })
  }

  @Test
  fun anUnusableFolderBreaksNothing() = runBlocking {
    val cache = JsonCache(File(folder.newFile("file"), "catalog"))
    cache.write("t", "home", JsonPrimitive(1))
    assertNull(cache.read("t", "home"))
  }
}
