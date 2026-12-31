package wtf.mahdi.tv30nama.ui.lists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import wtf.mahdi.tv30nama.domain.AuthState
import wtf.mahdi.tv30nama.domain.CatalogRepository
import wtf.mahdi.tv30nama.domain.ContinueItem
import wtf.mahdi.tv30nama.domain.Page
import wtf.mahdi.tv30nama.domain.TitleSummary
import wtf.mahdi.tv30nama.domain.UserListType
import wtf.mahdi.tv30nama.domain.userMessage
import wtf.mahdi.tv30nama.ui.browse.PagedState
import wtf.mahdi.tv30nama.ui.browse.Pager

/** [listType] is null for "Continue watching", which has its own endpoint. */
enum class ListTab(val label: String, val listType: UserListType?, val emptyMessage: String) {
  WATCHLIST("Watchlist", UserListType.WATCHLIST, "Your watchlist is empty. Add titles from their details page."),
  FAVORITES("Favorites", UserListType.FAVORITE, "You have no favorites yet. Add titles from their details page."),
  NOTIFY("Notify", UserListType.NOTIFY, "You follow no titles yet. Choose Notify me on a details page."),
  CONTINUE("Continue watching", null, "Nothing to continue. Titles you start watching appear here."),
}

data class MyListsUiState(
  val guest: Boolean = false,
  val tab: ListTab = ListTab.WATCHLIST,
  val titles: PagedState<TitleSummary> = PagedState(),
  val continuing: PagedState<ContinueItem> = PagedState(),
  val message: String? = null,
)

class MyListsViewModel(private val catalog: CatalogRepository, private val auth: StateFlow<AuthState>) : ViewModel() {
  private val tab = MutableStateFlow(ListTab.WATCHLIST)
  private val message = MutableStateFlow<String?>(null)
  /** One per list, so that a tab seen before is there at once. */
  private val titles = ListTab.entries.filter { it.listType != null }.associateWith { Pager<TitleSummary>(viewModelScope) { it.id } }
  private val continuing = Pager<ContinueItem>(viewModelScope) { it.id }

  val state: StateFlow<MyListsUiState> =
    combine(
        auth,
        tab,
        combine(titles.map { (tab, pager) -> pager.state.map { tab to it } }) { it.toMap() },
        continuing.state,
        message,
      ) { auth, tab, titles, continuing, message ->
        MyListsUiState(auth == AuthState.Guest, tab, titles[tab] ?: PagedState(), continuing, message)
      }
      .stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        MyListsUiState(guest = auth.value == AuthState.Guest),
      )

  /** Called each time the screen appears, because detail and player change these lists. */
  fun onShown() {
    if (auth.value != AuthState.Guest) show(tab.value)
  }

  fun selectTab(selected: ListTab) {
    if (tab.value == selected) return
    message.value = null
    show(selected)
    tab.value = selected
  }

  /** The first time from the cache, later from memory; either way the server's answer follows quietly. */
  private fun show(tab: ListTab) {
    val type = tab.listType
    val pager = titles[tab]
    if (type != null && pager != null) {
      if (pager.state.value.generation > 0) pager.refresh()
      else pager.start(cached = { catalog.cachedUserList(type) }) { catalog.userList(type, it) }
    } else {
      if (continuing.state.value.generation > 0) continuing.refresh()
      else continuing.start(cached = { catalog.cachedContinueWatching()?.let(::onePage) }) { onePage(catalog.continueWatching()) }
    }
  }

  private fun onePage(items: List<ContinueItem>) = Page(items, page = 1, hasMore = false)

  fun loadMore() {
    titles[tab.value]?.loadNext()
  }

  fun retry() = titles[tab.value]?.retry() ?: continuing.retry()

  fun dismiss(item: ContinueItem) {
    val index = continuing.state.value.items.indexOfFirst { it.id == item.id }
    if (index < 0) return
    message.value = null
    continuing.remove(item)
    viewModelScope.launch {
      try {
        catalog.dismissContinueWatching(item.id)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        continuing.insert(index, item)
        message.value = "Could not remove ${item.title.title}. ${e.userMessage()}"
      }
    }
  }
}
