package wtf.mahdi.tv30nama.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import wtf.mahdi.tv30nama.domain.AuthRepository
import wtf.mahdi.tv30nama.domain.AuthState
import wtf.mahdi.tv30nama.domain.CatalogRepository
import wtf.mahdi.tv30nama.domain.ContinueItem
import wtf.mahdi.tv30nama.domain.HomeFeed
import wtf.mahdi.tv30nama.domain.HomeRow
import wtf.mahdi.tv30nama.domain.Settings
import wtf.mahdi.tv30nama.domain.TitleSummary
import wtf.mahdi.tv30nama.domain.userMessage

data class HomeUiState(
  /** Nothing to show yet, not even from an earlier start. */
  val loading: Boolean = true,
  /** Only set when there is no feed to show. */
  val error: String? = null,
  val featured: TitleSummary? = null,
  val hideHeader: Boolean = false,
  val rows: List<HomeRow> = emptyList(),
  val continueWatching: List<ContinueItem> = emptyList(),
  /** Why the last removal from Continue watching failed. */
  val removeError: String? = null,
) {
  val hero: TitleSummary?
    get() = featured.takeUnless { hideHeader }

  val isEmpty: Boolean
    get() = hero == null && rows.isEmpty() && continueWatching.isEmpty()
}

/** Shows the last known home screen at once and replaces it when the server answers. */
class HomeViewModel(
  private val catalog: CatalogRepository,
  private val auth: AuthRepository,
  private val settings: Flow<Settings>,
  private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {
  private val _state = MutableStateFlow(HomeUiState())
  val state: StateFlow<HomeUiState> = _state.asStateFlow()
  private var feedJob: Job? = null
  private var continueJob: Job? = null
  private var hasFeed = false
  /** The live answer beats the stored one, whichever comes first. */
  private var continueIsLive = false
  private var feedLoadedAt: Long? = null

  init {
    viewModelScope.launch { settings.collect { s -> _state.update { it.copy(hideHeader = s.hideHomeHeader) } } }
    feedJob = viewModelScope.launch {
      showStored()
      loadFeed()
    }
  }

  /** The viewer asked for it, because there was nothing to show. */
  fun load() {
    feedJob?.cancel()
    _state.update { it.copy(loading = !hasFeed, error = null) }
    feedJob = viewModelScope.launch { loadFeed() }
  }

  /** Called each time the screen appears. */
  fun onShown() {
    refreshContinueWatching()
    val loadedAt = feedLoadedAt
    val old = loadedAt == null || abs(clock() - loadedAt) > MAX_AGE_MS
    if (old && feedJob?.isActive != true) load()
  }

  private suspend fun showStored() {
    // Known before the first content, so that a hidden header never flashes up.
    val hide = settings.first().hideHomeHeader
    _state.update { it.copy(hideHeader = hide) }
    val known = if (auth.state.value is AuthState.Guest) null else catalog.cachedContinueWatching()
    if (known != null && !continueIsLive) _state.update { s -> s.copy(continueWatching = known.distinctBy { it.id }) }
    catalog.cachedHome()?.let(::show)
  }

  private suspend fun loadFeed() {
    try {
      show(catalog.home())
      feedLoadedAt = clock()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (!hasFeed) _state.update { it.copy(loading = false, error = e.userMessage()) }
    }
  }

  private fun show(feed: HomeFeed) {
    // Duplicate ids would crash the keyed lazy lists.
    val rows =
      feed.rows
        .map { row -> row.copy(items = row.items.distinctBy { it.id }) }
        .filter { it.items.isNotEmpty() }
        .distinctBy { it.id }
    hasFeed = true
    _state.update { it.copy(loading = false, error = null, featured = feed.hero.firstOrNull(), rows = rows) }
  }

  private fun refreshContinueWatching() {
    continueJob?.cancel()
    if (auth.state.value is AuthState.Guest) {
      _state.update { it.copy(continueWatching = emptyList()) }
      return
    }
    continueJob =
      viewModelScope.launch {
        try {
          val items = catalog.continueWatching().distinctBy { it.id }
          continueIsLive = true
          _state.update { it.copy(continueWatching = items) }
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          // Optional row: keep what is already shown.
        }
      }
  }

  fun removeFromContinueWatching(item: ContinueItem) {
    continueJob?.cancel()
    val index = _state.value.continueWatching.indexOfFirst { it.id == item.id }
    if (index < 0) return
    _state.update { s -> s.copy(continueWatching = s.continueWatching.filter { it.id != item.id }, removeError = null) }
    viewModelScope.launch {
      try {
        catalog.dismissContinueWatching(item.id)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _state.update { s ->
          val items = s.continueWatching.filter { it.id != item.id }
          val at = index.coerceAtMost(items.size)
          s.copy(
            continueWatching = items.take(at) + item + items.drop(at),
            removeError = "Couldn't remove \"${item.title.title}\". ${e.userMessage()}",
          )
        }
      }
    }
  }

  private companion object {
    const val MAX_AGE_MS = 10 * 60_000L
  }
}
