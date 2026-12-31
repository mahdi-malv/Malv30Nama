package wtf.mahdi.tv30nama.ui.browse

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import wtf.mahdi.tv30nama.domain.Page
import wtf.mahdi.tv30nama.domain.userMessage

data class PagedState<T>(
  val items: List<T> = emptyList(),
  /** The viewer is waiting for this. */
  val loading: Boolean = false,
  /** [items] may be out of date and are being checked quietly. */
  val refreshing: Boolean = false,
  /** Set when the last load failed; [items] are still valid. */
  val error: String? = null,
  /** Grows with every new list, so the UI knows when to scroll back to the top. 0 = never started. */
  val generation: Int = 0,
)

/** Loads a list page by page. Confined to the thread of [scope]. */
class Pager<T>(private val scope: CoroutineScope, private val key: (T) -> Any) {
  private val _state = MutableStateFlow(PagedState<T>())
  val state: StateFlow<PagedState<T>> = _state.asStateFlow()

  private var load: (suspend (Int) -> Page<T>)? = null
  private var job: Job? = null
  private var pagesLoaded = 0
  private var hasMore = false

  /**
   * Drops the current list and loads page 1 of a new one. When [cached] has a page 1 from earlier, that
   * shows at once and the real one replaces it quietly.
   */
  fun start(cached: (suspend () -> Page<T>?)? = null, load: suspend (Int) -> Page<T>) {
    this.load = load
    pagesLoaded = 0
    hasMore = true
    job?.cancel()
    _state.update { PagedState(loading = true, generation = it.generation + 1) }
    job = launchLoad(::showError) {
      val known = cached?.invoke()?.takeIf { it.items.isNotEmpty() }
      currentCoroutineContext().ensureActive()
      if (known == null) return@launchLoad loadMorePages(load)
      pagesLoaded = 1
      hasMore = known.hasMore
      _state.update { it.copy(items = merge(emptyList(), known.items), loading = false, refreshing = true) }
      try {
        reloadPages(load)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        _state.update { it.copy(refreshing = false) }
      }
    }
  }

  /** Back to the "never started" look. */
  fun clear() {
    job?.cancel()
    load = null
    hasMore = false
    _state.update { PagedState(generation = it.generation + 1) }
  }

  /** Does nothing after an error; that needs an explicit [retry]. */
  fun loadNext() {
    val current = _state.value
    // A refresh sets the page count, so the next page has to wait for it.
    if (current.loading || current.refreshing || current.error != null || !hasMore) return
    _state.update { it.copy(loading = true) }
    fetchNext()
  }

  fun retry() {
    if (_state.value.loading || _state.value.refreshing || load == null) return
    _state.update { it.copy(loading = true, error = null) }
    fetchNext()
  }

  /** Quietly reloads the pages already shown and swaps them in one step; a failure keeps the old items. */
  fun refresh() {
    val load = load ?: return
    if (pagesLoaded == 0) {
      if (!_state.value.loading) start(load = load)
      return
    }
    job?.cancel()
    _state.update { it.copy(loading = false, refreshing = true, error = null) }
    job = launchLoad(onError = { _state.update { it.copy(refreshing = false) } }) { reloadPages(load) }
  }

  private suspend fun reloadPages(load: suspend (Int) -> Page<T>) {
    var fresh = emptyList<T>()
    var page = 0
    var more = true
    while (more && page < pagesLoaded) {
      val result = load(++page)
      fresh = merge(fresh, result.items)
      more = result.hasMore && result.items.isNotEmpty()
    }
    currentCoroutineContext().ensureActive()
    pagesLoaded = page
    hasMore = more
    _state.update { it.copy(items = fresh, refreshing = false) }
  }

  fun remove(item: T) {
    // The answer under way still has the item and would bring it back.
    if (_state.value.refreshing) job?.cancel()
    _state.update { s -> s.copy(items = s.items.filter { key(it) != key(item) }, refreshing = false) }
  }

  fun insert(index: Int, item: T) =
    _state.update { s ->
      if (s.items.any { key(it) == key(item) }) s
      else s.copy(items = s.items.toMutableList().apply { add(index.coerceIn(0, size), item) })
    }

  private fun fetchNext() {
    val load = load ?: return
    job = launchLoad(::showError) { loadMorePages(load) }
  }

  private fun showError(message: String) = _state.update { it.copy(loading = false, error = message) }

  private suspend fun loadMorePages(load: suspend (Int) -> Page<T>) {
    var pagesWithoutNews = 0
    while (true) {
      val result = load(pagesLoaded + 1)
      currentCoroutineContext().ensureActive()
      pagesLoaded++
      val before = _state.value.items
      val merged = merge(before, result.items)
      val grew = merged.size > before.size
      // Some servers repeat the last page forever, so two pages of nothing but repeats end the list.
      if (!grew) pagesWithoutNews++
      hasMore = result.hasMore && result.items.isNotEmpty() && pagesWithoutNews < 2
      if (grew || !hasMore) {
        _state.update { it.copy(items = merged, loading = false) }
        return
      }
    }
  }

  private fun launchLoad(onError: (String) -> Unit, block: suspend () -> Unit): Job =
    scope.launch {
      try {
        block()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // A cancelled HTTP call can surface as an IOException; it must not touch the newer list.
        currentCoroutineContext().ensureActive()
        onError(e.userMessage())
      }
    }

  private fun merge(old: List<T>, new: List<T>): List<T> {
    val seen = old.mapTo(HashSet()) { key(it) }
    return old + new.filter { seen.add(key(it)) }
  }
}
