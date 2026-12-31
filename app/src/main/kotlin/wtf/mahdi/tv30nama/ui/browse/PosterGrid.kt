package wtf.mahdi.tv30nama.ui.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import wtf.mahdi.tv30nama.domain.TitleSummary
import wtf.mahdi.tv30nama.ui.components.AppButton
import wtf.mahdi.tv30nama.ui.components.LoadingState
import wtf.mahdi.tv30nama.ui.components.MessageState
import wtf.mahdi.tv30nama.ui.components.PosterCard
import wtf.mahdi.tv30nama.ui.components.PosterWidth
import wtf.mahdi.tv30nama.ui.components.Spinner
import wtf.mahdi.tv30nama.ui.theme.AppColors

private const val ITEM_PREFIX = "item:"
private const val RETRY_KEY = "grid-retry"
private const val FOOTER_KEY = "grid-footer"

/** Loads the next page when this many items or fewer remain below the visible ones. */
private const val PREFETCH_ITEMS = 12

@Composable
fun PosterGrid(
  state: PagedState<TitleSummary>,
  emptyMessage: String,
  focus: SavedFocus,
  onOpen: (TitleSummary) -> Unit,
  onLoadMore: () -> Unit,
  onRetry: () -> Unit,
  modifier: Modifier = Modifier,
  takeInitialFocus: Boolean = false,
) {
  PagedGrid(
    state = state,
    itemKey = { it.id },
    emptyMessage = emptyMessage,
    focus = focus,
    onLoadMore = onLoadMore,
    onRetry = onRetry,
    modifier = modifier,
    takeInitialFocus = takeInitialFocus,
  ) { title, itemModifier ->
    PosterCard(title, onClick = { onOpen(title) }, modifier = itemModifier)
  }
}

/** Poster-width grid with paging, retry and focus restore. [takeInitialFocus]: the grid is the screen's default focus. */
@Composable
fun <T : Any> PagedGrid(
  state: PagedState<T>,
  itemKey: (T) -> String,
  emptyMessage: String,
  focus: SavedFocus,
  onLoadMore: () -> Unit,
  onRetry: () -> Unit,
  modifier: Modifier = Modifier,
  takeInitialFocus: Boolean = false,
  item: @Composable (T, Modifier) -> Unit,
) {
  val keys = remember(state.items) { state.items.map { ITEM_PREFIX + itemKey(it) } }
  KeepFocusWhenItemsVanish(keys, focus)

  val target = focus.target
  val wantsGrid = target != null && (target.key?.startsWith(ITEM_PREFIX) ?: takeInitialFocus)
  val loading = state.loading || state.generation == 0

  if (keys.isEmpty()) {
    when {
      loading -> LoadingState(modifier)
      state.error != null ->
        MessageState(
          state.error,
          modifier = modifier.savedFocus(focus, RETRY_KEY, wanted = wantsGrid || focus.wants(RETRY_KEY)),
          actionLabel = "Try again",
          onAction = {
            focus.reset()
            onRetry()
          },
        )
      else -> {
        if (wantsGrid && !takeInitialFocus) LaunchedEffect(focus) { focus.reset() }
        MessageState(emptyMessage, modifier)
      }
    }
    return
  }

  key(state.generation) {
    val gridState = rememberLazyGridState()
    // The grid holds on to the first visible item, which would hide titles that a refresh puts before it.
    StayAtTop(keys, isAtTop = { gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0 }) {
      gridState.requestScrollToItem(0)
    }
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(gridState, keys.size, state.loading, state.refreshing) {
      snapshotFlow { (gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= keys.size - PREFETCH_ITEMS }
        .collect { nearEnd -> if (nearEnd) currentOnLoadMore() }
    }
    val wantedKey =
      remember(target, wantsGrid, keys) {
        when {
          !wantsGrid -> null
          target?.key in keys -> target?.key
          // The saved item is gone, so take whatever is on screen.
          else ->
            keys[Snapshot.withoutReadObservation { gridState.firstVisibleItemIndex }.coerceAtMost(keys.lastIndex)]
        }
      }

    LazyVerticalGrid(
      columns = GridCells.Adaptive(PosterWidth),
      modifier = modifier.fillMaxSize(),
      state = gridState,
      contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 12.dp, bottom = 27.dp),
      horizontalArrangement = Arrangement.spacedBy(20.dp),
      verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
      items(state.items, key = { ITEM_PREFIX + itemKey(it) }, contentType = { "poster" }) {
        val key = ITEM_PREFIX + itemKey(it)
        item(it, Modifier.savedFocus(focus, key, wanted = key == wantedKey))
      }
      if (state.loading || state.error != null) {
        item(key = FOOTER_KEY, span = { GridItemSpan(maxLineSpan) }, contentType = "footer") {
          if (state.error == null) {
            Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) { Spinner() }
          } else {
            Row(
              horizontalArrangement = Arrangement.spacedBy(20.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              AppButton(
                "Try again",
                onClick = {
                  // The button disappears while loading; park focus next to it.
                  focus.moveTo(keys.last())
                  onRetry()
                },
                modifier = Modifier.savedFocus(focus, RETRY_KEY),
              )
              Text(state.error, color = AppColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
            }
          }
        }
      }
    }
  }
}

/** Runs [stay] when [items] change while the list is at its start, in time for the layout of the new items. */
@Composable
internal fun StayAtTop(items: Any, isAtTop: () -> Boolean, stay: () -> Unit) {
  val shown = remember { arrayOf(items) }
  SideEffect {
    if (shown[0] == items) return@SideEffect
    shown[0] = items
    if (Snapshot.withoutReadObservation(isAtTop)) stay()
  }
}

/** Moves focus to the neighbour when the focused item leaves the list, instead of losing it. */
@Composable
private fun KeepFocusWhenItemsVanish(keys: List<String>, focus: SavedFocus) {
  val previous = remember { arrayOf(keys) }
  // Decided during composition, while the vanishing item still has focus.
  val lostIndex = remember(keys) { if (focus.active && focus.key !in keys) previous[0].indexOf(focus.key) else -1 }
  LaunchedEffect(keys) {
    previous[0] = keys
    if (lostIndex >= 0) {
      if (keys.isEmpty()) focus.reset() else focus.moveTo(keys[lostIndex.coerceAtMost(keys.lastIndex)])
    }
  }
}
