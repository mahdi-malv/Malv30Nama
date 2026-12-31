package wtf.mahdi.tv30nama.ui.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import wtf.mahdi.tv30nama.domain.CatalogRepository
import wtf.mahdi.tv30nama.domain.MenuEntry
import wtf.mahdi.tv30nama.domain.TitleSummary
import wtf.mahdi.tv30nama.domain.userMessage

sealed interface CategoriesState {
  data object Loading : CategoriesState
  data class Failed(val message: String) : CategoriesState
  data class Ready(val entries: List<MenuEntry>) : CategoriesState
}

data class BrowseUiState(
  /** Only used when no category is open. */
  val categories: CategoriesState = CategoriesState.Loading,
  val titles: PagedState<TitleSummary> = PagedState(),
)

class BrowseViewModel(private val catalog: CatalogRepository, private val slug: String) : ViewModel() {
  private val categories = MutableStateFlow<CategoriesState>(CategoriesState.Loading)
  private val pager = Pager<TitleSummary>(viewModelScope) { it.id }

  val state: StateFlow<BrowseUiState> =
    combine(categories, pager.state, ::BrowseUiState)
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BrowseUiState())

  init {
    if (slug.isEmpty()) loadCategories() else pager.start(cached = { catalog.cachedBrowse(slug) }) { catalog.browse(slug, it) }
  }

  fun loadMore() = pager.loadNext()

  fun retry() = pager.retry()

  fun loadCategories() {
    categories.value = CategoriesState.Loading
    viewModelScope.launch {
      val known = catalog.cachedMenu().orEmpty().distinctBy { it.slug }
      if (known.isNotEmpty()) categories.value = CategoriesState.Ready(known)
      try {
        categories.value = CategoriesState.Ready(catalog.menu().distinctBy { it.slug })
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (known.isEmpty()) categories.value = CategoriesState.Failed(e.userMessage())
      }
    }
  }
}
