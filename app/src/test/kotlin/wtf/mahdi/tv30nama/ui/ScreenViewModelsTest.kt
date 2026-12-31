package wtf.mahdi.tv30nama.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import wtf.mahdi.tv30nama.domain.*
import wtf.mahdi.tv30nama.ui.detail.DetailUiState
import wtf.mahdi.tv30nama.ui.detail.DetailViewModel
import wtf.mahdi.tv30nama.ui.detail.SourcesState
import wtf.mahdi.tv30nama.ui.detail.durationOf
import wtf.mahdi.tv30nama.ui.search.ActiveSearch
import wtf.mahdi.tv30nama.ui.search.SearchViewModel

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenViewModelsTest {
  private val dispatcher = StandardTestDispatcher()

  @Before fun setUp() = Dispatchers.setMain(dispatcher)

  @After fun tearDown() = Dispatchers.resetMain()

  private class FakeCatalog : CatalogRepository {
    val calls = mutableListOf<String>()
    var sources: List<PlayableSource>? = null

    override suspend fun search(query: String, page: Int): Page<TitleSummary> {
      calls += query
      return Page(listOf(TitleSummary("1", query)), page, false)
    }

    override suspend fun advancedSearch(filters: Map<String, List<String>>, page: Int): Page<TitleSummary> {
      calls += filters.toString()
      return Page(emptyList(), page, false)
    }

    override suspend fun filterGroups() = listOf(FilterGroup("genre", "Genre", listOf(FilterOption("Drama", "7"))))

    override suspend fun detail(postId: String) = TitleDetail(TitleSummary(postId, "Title"))

    override suspend fun playback(postId: String, refresh: Boolean) =
      PlaybackCatalog(postId, sources ?: throw AppException.Network())

    override suspend fun toggleUserList(type: UserListType, postId: String): Unit = throw AppException.Network()

    override suspend fun home() = TODO()
    override suspend fun continueWatching() = TODO()
    override suspend fun dismissContinueWatching(id: String) = TODO()
    override suspend fun menu() = TODO()
    override suspend fun browse(slug: String, page: Int) = TODO()
    override suspend fun userList(type: UserListType, page: Int) = TODO()
    override suspend fun streamServers() = TODO()
    override suspend fun reportProgress(postId: String, source: PlayableSource, positionMs: Long, durationMs: Long) = TODO()
  }

  @Test
  fun `typing sends only the last query, and filters replace it`() = runTest(dispatcher) {
    val catalog = FakeCatalog()
    val viewModel = SearchViewModel(catalog)
    backgroundScope.launch { viewModel.state.collect {} }
    viewModel.onQueryChange("d")
    advanceTimeBy(500)
    viewModel.onQueryChange("du")
    advanceTimeBy(300)
    viewModel.onQueryChange("dune")
    advanceTimeBy(500)
    assertEquals(listOf("dune"), catalog.calls)

    viewModel.setFiltersOpen(true)
    runCurrent()
    viewModel.toggleFilter("genre", "7")
    viewModel.applyFilters()
    runCurrent()
    assertEquals("{genre=[7]}", catalog.calls.last())
    assertEquals(ActiveSearch.Filters("Drama"), viewModel.state.value.active)
  }

  @Test
  fun `details survive a source failure, and a failed toggle is reverted`() = runTest(dispatcher) {
    val catalog = FakeCatalog()
    val viewModel = DetailViewModel(catalog, MutableStateFlow(AuthState.Unknown), "5")
    backgroundScope.launch { viewModel.state.collect {} }
    runCurrent()
    assertNotNull(viewModel.state.value.detail)
    assertTrue(viewModel.state.value.sources is SourcesState.Failed)

    viewModel.toggleList(UserListType.FAVORITE)
    runCurrent()
    assertEquals(emptySet<UserListType>(), viewModel.state.value.lists)
    assertNotNull(viewModel.state.value.listMessage)
  }

  @Test
  fun `a series opens at the furthest started episode`() = runTest(dispatcher) {
    fun source(season: Int, episode: Int, resumeMs: Long = 0) =
      PlayableSource("$season-$episode", SourceKind.HLS, "u", season, episode, "Auto", resumeMs = resumeMs)
    val catalog = FakeCatalog().apply { sources = listOf(source(1, 1, 5), source(1, 2, 5), source(2, 1)) }
    val viewModel = DetailViewModel(catalog, MutableStateFlow(AuthState.Unknown), "5")
    backgroundScope.launch { viewModel.state.collect {} }
    runCurrent()
    assertEquals(EpisodeRef(1, 2), viewModel.state.value.episode)
    viewModel.selectSeason(2)
    runCurrent()
    assertEquals(listOf("2-1"), viewModel.state.value.currentSources.map { it.id })
  }

  @Test
  fun `continue watching opens its episode, and the position on this device wins`() = runTest(dispatcher) {
    fun source(episode: Int, resumeMs: Long = 0) =
      PlayableSource("$episode", SourceKind.HLS, "u", 1, episode, "Auto", resumeMs = resumeMs)
    val catalog = FakeCatalog().apply { sources = listOf(source(1, 5_000), source(2), source(3, 7_000)) }
    val positions = mutableMapOf<EpisodeRef?, Long>(EpisodeRef(1, 1) to 60_000)
    val viewModel =
      DetailViewModel(
        catalog,
        MutableStateFlow(AuthState.Unknown),
        "5",
        wanted = EpisodeRef(1, 1),
        resumePosition = { positions[it] ?: 0 },
      )
    backgroundScope.launch { viewModel.state.collect {} }
    runCurrent()
    assertEquals(EpisodeRef(1, 1), viewModel.state.value.episode)
    assertEquals(60_000, viewModel.state.value.resumeMs)

    positions[EpisodeRef(1, 1)] = 90_000
    viewModel.refreshResume()
    runCurrent()
    assertEquals(90_000, viewModel.state.value.resumeMs)

    viewModel.selectEpisode(EpisodeRef(1, 3))
    runCurrent()
    assertEquals(7_000, viewModel.state.value.resumeMs)
  }

  @Test
  fun `an episode without sources falls back to the usual start`() = runTest(dispatcher) {
    val catalog =
      FakeCatalog().apply { sources = listOf(PlayableSource("1", SourceKind.HLS, "u", 1, 1, "Auto")) }
    val viewModel = DetailViewModel(catalog, MutableStateFlow(AuthState.Unknown), "5", wanted = EpisodeRef(4, 2))
    backgroundScope.launch { viewModel.state.collect {} }
    runCurrent()
    assertEquals(EpisodeRef(1, 1), viewModel.state.value.episode)
  }

  @Test
  fun `episode durations prefer the guide over the usual runtime`() {
    val detail = TitleDetail(TitleSummary("1", "Title", type = TitleType.SERIES), runtime = "24 min")
    val state = DetailUiState(detail = detail, guide = EpisodeGuide(1, 2, mapOf(EpisodeRef(1, 1) to 25)))
    assertEquals("25 min", state.durationOf(EpisodeRef(1, 1)))
    assertEquals("~24 min", state.durationOf(EpisodeRef(1, 2)))
    assertEquals(null, state.copy(detail = detail.copy(runtime = null)).durationOf(EpisodeRef(1, 2)))
  }
}
