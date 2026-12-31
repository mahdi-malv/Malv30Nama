package wtf.mahdi.tv30nama.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import wtf.mahdi.tv30nama.domain.CatalogRepository
import wtf.mahdi.tv30nama.domain.FilterGroup
import wtf.mahdi.tv30nama.domain.TitleSummary
import wtf.mahdi.tv30nama.domain.userMessage
import wtf.mahdi.tv30nama.ui.browse.PagedState
import wtf.mahdi.tv30nama.ui.browse.Pager

/** What the results on screen come from. The server cannot combine text and filters. */
sealed interface ActiveSearch {
  data object None : ActiveSearch
  data class Text(val query: String) : ActiveSearch
  data class Filters(val summary: String) : ActiveSearch
}

data class FilterPanel(
  val open: Boolean = false,
  val loading: Boolean = false,
  val error: String? = null,
  val groups: List<FilterGroup> = emptyList(),
  /** Chosen option values by group key; not applied until the user says so. */
  val chosen: Map<String, Set<String>> = emptyMap(),
) {
  val chosenCount: Int
    get() = chosen.values.sumOf { it.size }
}

data class SearchUiState(
  val active: ActiveSearch = ActiveSearch.None,
  val filters: FilterPanel = FilterPanel(),
  val results: PagedState<TitleSummary> = PagedState(),
)

class SearchViewModel(private val catalog: CatalogRepository) : ViewModel() {
  private val active = MutableStateFlow<ActiveSearch>(ActiveSearch.None)
  private val filters = MutableStateFlow(FilterPanel())
  private val pager = Pager<TitleSummary>(viewModelScope) { it.id }
  private var debounce: Job? = null

  val state: StateFlow<SearchUiState> =
    combine(active, filters, pager.state, ::SearchUiState)
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchUiState())

  fun onQueryChange(text: String, immediately: Boolean = false) {
    val query = text.trim()
    debounce?.cancel()
    val current = active.value
    if (query.length < MIN_QUERY_LENGTH) {
      if (current is ActiveSearch.Text) clearResults()
      return
    }
    if (current is ActiveSearch.Text && current.query == query) return
    debounce =
      viewModelScope.launch {
        if (!immediately) delay(DEBOUNCE_MS)
        active.value = ActiveSearch.Text(query)
        pager.start { catalog.search(query, it) }
      }
  }

  fun loadMore() = pager.loadNext()

  fun retry() = pager.retry()

  fun setFiltersOpen(open: Boolean) {
    filters.update { it.copy(open = open) }
    if (open && filters.value.groups.isEmpty()) loadFilters()
  }

  fun loadFilters() {
    if (filters.value.loading) return
    filters.update { it.copy(loading = true, error = null) }
    viewModelScope.launch {
      try {
        val groups = catalog.filterGroups().filter { it.options.isNotEmpty() }.distinctBy { it.key }
        filters.update { it.copy(loading = false, groups = groups) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        filters.update { it.copy(loading = false, error = e.userMessage()) }
      }
    }
  }

  fun toggleFilter(groupKey: String, value: String) =
    filters.update { panel ->
      val old = panel.chosen[groupKey].orEmpty()
      val multiSelect = panel.groups.find { it.key == groupKey }?.multiSelect == true
      val new =
        when {
          value in old -> old - value
          multiSelect -> old + value
          else -> setOf(value)
        }
      panel.copy(chosen = if (new.isEmpty()) panel.chosen - groupKey else panel.chosen + (groupKey to new))
    }

  fun clearFilters() {
    filters.update { it.copy(chosen = emptyMap()) }
    if (active.value is ActiveSearch.Filters) clearResults()
  }

  /** Replaces a text search. */
  fun applyFilters() {
    val panel = filters.value
    if (panel.chosen.isEmpty()) return
    debounce?.cancel()
    filters.update { it.copy(open = false) }
    val summary =
      panel.groups
        .flatMap { group -> group.options.filter { it.value in panel.chosen[group.key].orEmpty() } }
        .joinToString { it.title }
    val request = panel.chosen.mapValues { it.value.toList() }
    active.value = ActiveSearch.Filters(summary)
    pager.start { catalog.advancedSearch(request, it) }
  }

  private fun clearResults() {
    active.value = ActiveSearch.None
    pager.clear()
  }

  private companion object {
    const val MIN_QUERY_LENGTH = 2
    const val DEBOUNCE_MS = 400L
  }
}
