package wtf.mahdi.tv30nama.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import wtf.mahdi.tv30nama.LocalAppContainer
import wtf.mahdi.tv30nama.domain.FilterGroup
import wtf.mahdi.tv30nama.ui.browse.PosterGrid
import wtf.mahdi.tv30nama.ui.browse.SavedFocus
import wtf.mahdi.tv30nama.ui.browse.rememberSavedFocus
import wtf.mahdi.tv30nama.ui.browse.savedFocus
import wtf.mahdi.tv30nama.ui.components.AppButton
import wtf.mahdi.tv30nama.ui.components.AppTextField
import wtf.mahdi.tv30nama.ui.components.ChoiceChip
import wtf.mahdi.tv30nama.ui.components.LoadingState
import wtf.mahdi.tv30nama.ui.components.MessageState
import wtf.mahdi.tv30nama.ui.theme.AppColors

private const val QUERY_KEY = "query"
private const val FILTERS_KEY = "filters"

@Composable
fun SearchScreen(onOpenDetail: (String) -> Unit) {
  val container = LocalAppContainer.current
  val viewModel = viewModel { SearchViewModel(container.catalog) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val focus = rememberSavedFocus()
  // Held here rather than in the state flow, so fast typing never fights with the keyboard.
  var text by rememberSaveable { mutableStateOf("") }
  // After process death the text is restored but the results are not.
  LaunchedEffect(viewModel) { viewModel.onQueryChange(text, immediately = true) }

  fun closeFilters() {
    focus.moveTo(FILTERS_KEY)
    viewModel.setFiltersOpen(false)
  }
  BackHandler(enabled = state.filters.open, onBack = ::closeFilters)

  Column(Modifier.fillMaxSize()) {
    Row(
      Modifier.padding(start = 48.dp, end = 48.dp, top = 27.dp, bottom = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(16.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      SearchField(
        text = text,
        onTextChange = {
          text = it
          viewModel.onQueryChange(it)
        },
        onSubmit = { viewModel.onQueryChange(text, immediately = true) },
        modifier = Modifier.weight(1f).savedFocus(focus, QUERY_KEY, wanted = focus.wants(QUERY_KEY, isDefault = true)),
      )
      val count = state.filters.chosenCount
      ChoiceChip(
        if (count > 0) "Filters ($count)" else "Filters",
        selected = state.active is ActiveSearch.Filters,
        onClick = { viewModel.setFiltersOpen(!state.filters.open) },
        modifier = Modifier.savedFocus(focus, FILTERS_KEY),
      )
    }

    if (state.filters.open) {
      FiltersPanel(
        panel = state.filters,
        focus = focus,
        onToggle = viewModel::toggleFilter,
        onRetry = {
          focus.moveTo(FILTERS_KEY)
          viewModel.loadFilters()
        },
        onClear = viewModel::clearFilters,
        onApply = {
          text = ""
          focus.moveTo(FILTERS_KEY)
          viewModel.applyFilters()
        },
      )
      return@Column
    }

    val active = state.active
    if (active == ActiveSearch.None) {
      // Nothing to restore focus to after process death ended a filter search.
      LaunchedEffect(Unit) { if (focus.target?.key?.startsWith("item:") == true) focus.reset() }
      MessageState("Type at least 2 characters to search by name, or open Filters to browse by genre, year and more.")
      return@Column
    }
    Text(
      when (active) {
        is ActiveSearch.Text ->
          if (state.filters.chosenCount > 0) "Results for “${active.query}”. Filters are not used in a name search."
          else "Results for “${active.query}”"
        is ActiveSearch.Filters -> "Filtered by ${active.summary}"
        ActiveSearch.None -> ""
      },
      modifier = Modifier.padding(horizontal = 48.dp, vertical = 4.dp),
      style = MaterialTheme.typography.bodyMedium,
      color = AppColors.TextMuted,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    PosterGrid(
      state = state.results,
      emptyMessage =
        if (active is ActiveSearch.Text) "No titles match “${active.query}”. Check the spelling or try fewer words."
        else "No titles match these filters. Remove some and apply again.",
      focus = focus,
      onOpen = { onOpenDetail(it.id) },
      onLoadMore = viewModel::loadMore,
      onRetry = {
        // The grid parks focus itself when it still has items; the text field would open the keyboard.
        if (state.results.items.isEmpty()) focus.moveTo(FILTERS_KEY)
        viewModel.retry()
      },
    )
  }
}

@Composable
private fun SearchField(text: String, onTextChange: (String) -> Unit, onSubmit: () -> Unit, modifier: Modifier) {
  val focusManager = LocalFocusManager.current
  val keyboard = LocalSoftwareKeyboardController.current
  AppTextField(
    value = text,
    onValueChange = onTextChange,
    placeholder = "Search movies and series",
    modifier =
      // A text field keeps the arrow keys of some remotes for its cursor, which would trap focus.
      modifier.onPreviewKeyEvent { event ->
        val direction =
          when (event.key) {
            Key.DirectionDown -> FocusDirection.Down
            Key.DirectionUp -> FocusDirection.Up
            Key.DirectionLeft -> FocusDirection.Left.takeIf { text.isEmpty() }
            Key.DirectionRight -> FocusDirection.Right.takeIf { text.isEmpty() }
            else -> null
          }
        direction != null && event.type == KeyEventType.KeyDown && focusManager.moveFocus(direction)
      },
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    keyboardActions =
      KeyboardActions(
        onSearch = {
          keyboard?.hide()
          onSubmit()
        }
      ),
  )
}

@Composable
private fun FiltersPanel(
  panel: FilterPanel,
  focus: SavedFocus,
  onToggle: (groupKey: String, value: String) -> Unit,
  onRetry: () -> Unit,
  onClear: () -> Unit,
  onApply: () -> Unit,
) {
  when {
    panel.loading -> LoadingState()
    panel.error != null -> MessageState(panel.error, actionLabel = "Try again", onAction = onRetry)
    panel.groups.isEmpty() -> MessageState("The server offers no filters right now. Search by name instead.")
    else ->
      LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 27.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
      ) {
        item(key = "actions") {
          Row(
            Modifier.padding(horizontal = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            AppButton(
              "Apply filters",
              onClick = { if (panel.chosenCount > 0) onApply() },
              primary = panel.chosenCount > 0,
              modifier = Modifier.savedFocus(focus, "apply"),
            )
            AppButton("Clear", onClick = onClear, modifier = Modifier.savedFocus(focus, "clear"))
            Text(
              if (panel.chosenCount == 0) "Choose at least one filter." else "Applying filters replaces the name search.",
              style = MaterialTheme.typography.bodySmall,
              color = AppColors.TextMuted,
            )
          }
        }
        items(panel.groups, key = { "group:${it.key}" }, contentType = { "group" }) { group ->
          FilterGroupRow(group, panel.chosen[group.key].orEmpty()) { onToggle(group.key, it) }
        }
      }
  }
}

@Composable
private fun FilterGroupRow(group: FilterGroup, chosen: Set<String>, onToggle: (String) -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      group.title,
      modifier = Modifier.padding(horizontal = 48.dp),
      style = MaterialTheme.typography.titleSmall,
      color = AppColors.Text,
    )
    LazyRow(
      Modifier.focusRestorer(),
      contentPadding = PaddingValues(horizontal = 48.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      items(group.options.distinctBy { it.value }, key = { it.value }) { option ->
        ChoiceChip(option.title, selected = option.value in chosen, onClick = { onToggle(option.value) })
      }
    }
  }
}
