package wtf.mahdi.tv30nama.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import wtf.mahdi.tv30nama.domain.*
import wtf.mahdi.tv30nama.ui.home.HomeViewModel
import wtf.mahdi.tv30nama.ui.home.keptFocus
import wtf.mahdi.tv30nama.ui.lists.ListTab
import wtf.mahdi.tv30nama.ui.lists.MyListsViewModel

@OptIn(ExperimentalCoroutinesApi::class)
class CachedScreensTest {
  private val dispatcher = StandardTestDispatcher()

  @Before fun setUp() = Dispatchers.setMain(dispatcher)

  @After fun tearDown() = Dispatchers.resetMain()

  private class FakeAuth : AuthRepository {
    override val state = MutableStateFlow<AuthState>(AuthState.SignedIn(UserAccount("1", "Ada")))
    override suspend fun bootstrap() = TODO()
    override suspend fun login(user: String, password: String) = TODO()
    override suspend fun loginWithToken(token: String) = TODO()
    override suspend fun startQrLogin() = TODO()
    override suspend fun pollQrLogin(authCode: String) = TODO()
    override suspend fun continueAsGuest() = TODO()
    override suspend fun logout() = TODO()
  }

  private class FakeCatalog : CatalogRepository {
    val calls = mutableListOf<String>()
    var online = true
    var gate = CompletableDeferred(Unit)
    var known: String? = null
    var live = "new"

    private suspend fun <T> answer(name: String, value: () -> T): T {
      calls += name
      gate.await()
      if (!online) throw AppException.Network()
      return value()
    }

    private fun title(id: String) = TitleSummary(id, id)
    private fun feed(id: String) = HomeFeed(listOf(title("hero")), listOf(HomeRow("movies", "Movies", listOf(title(id)))))
    private fun page(id: String) = Page(listOf(title(id)), 1, false)

    override suspend fun home() = answer("home") { feed(live) }
    override suspend fun cachedHome() = known?.let(::feed)
    override suspend fun continueWatching() = answer("continue") { listOf(ContinueItem(live, title(live))) }
    override suspend fun cachedContinueWatching() = known?.let { listOf(ContinueItem(it, title(it))) }
    override suspend fun userList(type: UserListType, page: Int) = answer(type.name) { page("$live $type") }
    override suspend fun cachedUserList(type: UserListType) = known?.let { page("$it $type") }

    override suspend fun dismissContinueWatching(id: String) = TODO()
    override suspend fun menu() = TODO()
    override suspend fun detail(postId: String) = TODO()
    override suspend fun search(query: String, page: Int) = TODO()
    override suspend fun filterGroups() = TODO()
    override suspend fun advancedSearch(filters: Map<String, List<String>>, page: Int) = TODO()
    override suspend fun browse(slug: String, page: Int) = TODO()
    override suspend fun toggleUserList(type: UserListType, postId: String) = TODO()
    override suspend fun streamServers() = TODO()
    override suspend fun playback(postId: String, refresh: Boolean) = TODO()
    override suspend fun reportProgress(postId: String, source: PlayableSource, positionMs: Long, durationMs: Long) = TODO()
  }

  @Test
  fun `home shows what it knows, then the answer, and asks again only when old`() = runTest(dispatcher) {
    var now = 1_000L
    val catalog = FakeCatalog().apply {
      known = "old"
      gate = CompletableDeferred()
    }
    val viewModel = HomeViewModel(catalog, FakeAuth(), MutableStateFlow(Settings())) { now }
    fun shown() = viewModel.state.value.let { it.rows.single().items.single().id to it.continueWatching.single().id }
    viewModel.onShown()
    runCurrent()
    assertEquals("old" to "old", shown())
    assertFalse(viewModel.state.value.loading)
    catalog.gate.complete(Unit)
    runCurrent()
    assertEquals("new" to "new", shown())

    now += 60_000
    viewModel.onShown()
    runCurrent()
    assertEquals(1, catalog.calls.count { it == "home" })
    now += 10 * 60_000
    catalog.online = false
    viewModel.onShown()
    runCurrent()
    assertEquals(2, catalog.calls.count { it == "home" })
    assertEquals("new" to "new", shown())
    assertNull(viewModel.state.value.error)
  }

  @Test
  fun `home reports an error only with nothing to show`() = runTest(dispatcher) {
    val catalog = FakeCatalog().apply { online = false }
    val viewModel = HomeViewModel(catalog, FakeAuth(), MutableStateFlow(Settings()))
    assertTrue(viewModel.state.value.loading)
    runCurrent()
    assertNotNull(viewModel.state.value.error)
    catalog.online = true
    viewModel.load()
    runCurrent()
    assertNull(viewModel.state.value.error)
    assertEquals(1, viewModel.state.value.rows.size)
  }

  @Test
  fun `the home header follows the setting`() = runTest(dispatcher) {
    val settings = MutableStateFlow(Settings(hideHomeHeader = true))
    val viewModel = HomeViewModel(FakeCatalog(), FakeAuth(), settings)
    runCurrent()
    assertNull(viewModel.state.value.hero)
    settings.value = Settings()
    runCurrent()
    assertEquals("hero", viewModel.state.value.hero?.id)
  }

  @Test
  fun `focus moves to the neighbour, or to the top when the row is gone`() {
    val old = mapOf("continue" to listOf("a", "b", "c"), "movies" to listOf("m"))
    assertEquals("b", keptFocus("b", old, mapOf("continue" to listOf("c", "b"))))
    assertEquals("c", keptFocus("b", old, mapOf("continue" to listOf("a", "c"))))
    assertEquals("a", keptFocus("c", old, mapOf("continue" to listOf("a"))))
    assertEquals("m", keptFocus("a", old, mapOf("movies" to listOf("m"))))
    assertEquals("m", keptFocus(null, emptyMap(), mapOf("movies" to listOf("m"))))
    assertNull(keptFocus("a", old, emptyMap()))
  }

  @Test
  fun `each list keeps its titles and refreshes without a loading state`() = runTest(dispatcher) {
    val catalog = FakeCatalog().apply { known = "old" }
    val viewModel = MyListsViewModel(catalog, FakeAuth().state)
    backgroundScope.launch { viewModel.state.collect {} }
    viewModel.onShown()
    runCurrent()
    fun ids() = viewModel.state.value.titles.items.map { it.id }
    assertEquals(listOf("new WATCHLIST"), ids())

    catalog.gate = CompletableDeferred()
    viewModel.selectTab(ListTab.FAVORITES)
    runCurrent()
    assertEquals(listOf("old FAVORITE"), ids())
    assertFalse(viewModel.state.value.titles.loading)

    viewModel.selectTab(ListTab.WATCHLIST)
    runCurrent()
    assertEquals(listOf("new WATCHLIST"), ids())
    assertFalse(viewModel.state.value.titles.loading)

    viewModel.selectTab(ListTab.CONTINUE)
    runCurrent()
    assertEquals(listOf("old"), viewModel.state.value.continuing.items.map { it.id })
    catalog.gate.complete(Unit)
    runCurrent()
    assertEquals(listOf("new"), viewModel.state.value.continuing.items.map { it.id })
  }
}
