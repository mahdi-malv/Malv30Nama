package wtf.mahdi.tv30nama.ui.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import wtf.mahdi.tv30nama.LocalAppContainer
import wtf.mahdi.tv30nama.domain.MenuEntry
import wtf.mahdi.tv30nama.ui.components.AppButton
import wtf.mahdi.tv30nama.ui.components.LoadingState
import wtf.mahdi.tv30nama.ui.components.MessageState
import wtf.mahdi.tv30nama.ui.theme.AppColors

@Composable
fun BrowseScreen(slug: String, title: String, onOpenDetail: (String) -> Unit, onBrowse: (slug: String, title: String) -> Unit) {
  val container = LocalAppContainer.current
  val viewModel = viewModel(key = slug) { BrowseViewModel(container.catalog, slug) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val focus = rememberSavedFocus()

  Column(Modifier.fillMaxSize()) {
    ScreenTitle(title)
    if (slug.isNotEmpty()) {
      PosterGrid(
        state = state.titles,
        emptyMessage = "There is nothing in this category yet.",
        focus = focus,
        onOpen = { onOpenDetail(it.id) },
        onLoadMore = viewModel::loadMore,
        onRetry = viewModel::retry,
        takeInitialFocus = true,
      )
    } else {
      when (val categories = state.categories) {
        CategoriesState.Loading -> LoadingState()
        is CategoriesState.Failed ->
          MessageState(
            categories.message,
            modifier = Modifier.savedFocus(focus, "retry", wanted = focus.target != null),
            actionLabel = "Try again",
            onAction = {
              focus.reset()
              viewModel.loadCategories()
            },
          )
        is CategoriesState.Ready ->
          if (categories.entries.isEmpty()) {
            MessageState("The server listed no categories. Use Search to find a title.")
          } else {
            CategoryGrid(categories.entries, focus, onBrowse)
          }
      }
    }
  }
}

/** Heading shared by the full-width list screens. */
@Composable
fun ScreenTitle(text: String) {
  Text(
    text,
    modifier = Modifier.padding(start = 48.dp, end = 48.dp, top = 27.dp, bottom = 8.dp),
    style = MaterialTheme.typography.headlineMedium,
    color = AppColors.Text,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
  )
}

@Composable
private fun CategoryGrid(entries: List<MenuEntry>, focus: SavedFocus, onBrowse: (String, String) -> Unit) {
  LazyVerticalGrid(
    columns = GridCells.Adaptive(200.dp),
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 12.dp, bottom = 27.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    itemsIndexed(entries, key = { _, entry -> entry.slug }) { index, entry ->
      AppButton(
        entry.title,
        onClick = { onBrowse(entry.slug, entry.title) },
        modifier =
          Modifier.fillMaxWidth().savedFocus(focus, entry.slug, wanted = focus.wants(entry.slug, isDefault = index == 0)),
      )
    }
  }
}
