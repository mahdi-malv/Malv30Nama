package wtf.mahdi.tv30nama.ui.lists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import wtf.mahdi.tv30nama.LocalAppContainer
import wtf.mahdi.tv30nama.domain.ContinueItem
import wtf.mahdi.tv30nama.ui.browse.PagedGrid
import wtf.mahdi.tv30nama.ui.browse.PosterGrid
import wtf.mahdi.tv30nama.ui.browse.ScreenTitle
import wtf.mahdi.tv30nama.ui.browse.rememberSavedFocus
import wtf.mahdi.tv30nama.ui.browse.savedFocus
import wtf.mahdi.tv30nama.ui.components.ChoiceChip
import wtf.mahdi.tv30nama.ui.components.MessageState
import wtf.mahdi.tv30nama.ui.components.PosterCard
import wtf.mahdi.tv30nama.ui.theme.AppColors

@Composable
fun MyListsScreen(onOpenDetail: (String) -> Unit, onOpenContinue: (ContinueItem) -> Unit) {
  val container = LocalAppContainer.current
  val viewModel = viewModel { MyListsViewModel(container.catalog, container.auth.state) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val focus = rememberSavedFocus()
  // Also covers coming back from a title or to the app, where the lists may have changed.
  LifecycleStartEffect(viewModel) {
    viewModel.onShown()
    onStopOrDispose {}
  }

  Column(Modifier.fillMaxSize()) {
    ScreenTitle("My lists")
    if (state.guest) {
      MessageState("Lists need a 30nama account. Open Settings and sign in to use them.")
      return@Column
    }
    Row(Modifier.padding(horizontal = 48.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      ListTab.entries.forEach { tab ->
        val key = "tab:${tab.name}"
        ChoiceChip(
          tab.label,
          selected = tab == state.tab,
          onClick = { viewModel.selectTab(tab) },
          modifier = Modifier.savedFocus(focus, key, wanted = focus.wants(key, isDefault = tab == state.tab)),
        )
      }
    }
    state.message?.let {
      Text(
        it,
        modifier = Modifier.padding(horizontal = 48.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = AppColors.Error,
      )
    }
    // Every tab has its own scroll position and focus bookkeeping.
    key(state.tab) {
      if (state.tab != ListTab.CONTINUE) {
        PosterGrid(
          state = state.titles,
          emptyMessage = state.tab.emptyMessage,
          focus = focus,
          onOpen = { onOpenDetail(it.id) },
          onLoadMore = viewModel::loadMore,
          onRetry = viewModel::retry,
        )
      } else {
        if (state.continuing.items.isNotEmpty()) {
          Text(
            "Hold the select button on a title to remove it.",
            modifier = Modifier.padding(horizontal = 48.dp),
            style = MaterialTheme.typography.bodySmall,
            color = AppColors.TextMuted,
          )
        }
        val releaseGuard = remember { ReleaseGuard() }
        Box(Modifier.releaseGuard(releaseGuard)) {
          PagedGrid(
            state = state.continuing,
            itemKey = { it.id },
            emptyMessage = state.tab.emptyMessage,
            focus = focus,
            onLoadMore = {},
            onRetry = viewModel::retry,
          ) { item, modifier ->
            PosterCard(
              title = item.title,
              onClick = { onOpenContinue(item) },
              modifier = modifier,
              onLongClick = {
                releaseGuard.armed = true
                viewModel.dismiss(item)
              },
              subtitle = item.episodeLabel(),
              progress = item.progress,
            )
          }
        }
      }
    }
  }
}

private fun ContinueItem.episodeLabel(): String? =
  if (season != null && episode != null) "Season $season, episode $episode" else title.year

private class ReleaseGuard {
  var armed = false
}

/**
 * After a long press removes a card, focus moves to its neighbour while the button is still down.
 * Without this, letting go of the button would open the neighbour.
 */
private fun Modifier.releaseGuard(guard: ReleaseGuard): Modifier = onPreviewKeyEvent { event ->
  val isSelect = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
  if (!guard.armed || !isSelect) return@onPreviewKeyEvent false
  val isNewPress = event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0
  if (isNewPress || event.type == KeyEventType.KeyUp) guard.armed = false
  !isNewPress
}
