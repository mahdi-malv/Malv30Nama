package wtf.mahdi.tv30nama.ui.detail

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import wtf.mahdi.tv30nama.LocalAppContainer
import wtf.mahdi.tv30nama.domain.EpisodeRef
import wtf.mahdi.tv30nama.domain.PlayableSource
import wtf.mahdi.tv30nama.domain.PlayerArgs
import wtf.mahdi.tv30nama.domain.SourceKind
import wtf.mahdi.tv30nama.domain.TitleDetail
import wtf.mahdi.tv30nama.ui.browse.SavedFocus
import wtf.mahdi.tv30nama.ui.browse.rememberSavedFocus
import wtf.mahdi.tv30nama.ui.browse.savedFocus
import wtf.mahdi.tv30nama.ui.components.LoadingState
import wtf.mahdi.tv30nama.ui.components.MessageState
import wtf.mahdi.tv30nama.ui.theme.AppColors

/** Opens at [season] and [episode] when the title has them. */
@Composable
fun DetailScreen(postId: String, season: Int?, episode: Int?, onPlay: (PlayerArgs) -> Unit) {
  val container = LocalAppContainer.current
  val viewModel = viewModel(key = postId) {
    DetailViewModel(
      container.catalog,
      container.auth.state,
      postId,
      wanted = if (season != null && episode != null) EpisodeRef(season, episode) else null,
      resumePosition = { container.preferences.resumePosition(postId, it?.season, it?.episode) },
      guides = container.episodeGuide,
    )
  }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val focus = rememberSavedFocus()
  // Also covers coming back from the player, which moves the position.
  LifecycleResumeEffect(viewModel) {
    viewModel.refreshResume()
    onPauseOrDispose {}
  }

  val detail = state.detail
  val error = state.detailError
  when {
    detail != null ->
      DetailContent(
        detail = detail,
        state = state,
        focus = focus,
        viewModel = viewModel,
        onPlay = { source -> onPlay(state.playerArgs(postId, source)) },
      )
    error != null ->
      MessageState(
        error,
        modifier = Modifier.background(AppColors.Background).savedFocus(focus, "retry", wanted = focus.target != null),
        actionLabel = "Try again",
        onAction = {
          focus.reset()
          viewModel.retryDetail()
        },
      )
    else -> LoadingState(Modifier.background(AppColors.Background))
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DetailContent(
  detail: TitleDetail,
  state: DetailUiState,
  focus: SavedFocus,
  viewModel: DetailViewModel,
  /** Null plays the best source. */
  onPlay: (PlayableSource?) -> Unit,
) {
  val listState = rememberLazyListState()
  var headerFocused by remember { mutableStateOf(false) }
  // The header's only focusable row is at its bottom; show the title again when focus returns there.
  LaunchedEffect(headerFocused) {
    if (headerFocused) {
      withFrameNanos {}
      listState.animateScrollToItem(0)
    }
  }
  val margin = with(LocalDensity.current) { 48.dp.toPx() }
  val scrollSpec = remember(margin) { MinimalScroll(margin) }
  val (direct, hls) = remember(state.currentSources) { state.currentSources.partition { it.kind == SourceKind.DIRECT } }

  CompositionLocalProvider(LocalBringIntoViewSpec provides scrollSpec) {
    LazyColumn(
      Modifier.fillMaxSize().background(AppColors.Background),
      state = listState,
      contentPadding = PaddingValues(bottom = 27.dp),
      verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
      item(key = "header") {
        DetailHeader(
          detail = detail,
          state = state,
          focus = focus,
          onPlay = { onPlay(null) },
          onRetrySources = viewModel::retrySources,
          onToggleList = viewModel::toggleList,
          modifier = Modifier.onFocusChanged { headerFocused = it.hasFocus },
        )
      }
      state.sourcesMessage()?.let { message ->
        item(key = "sources-message") {
          Text(
            message,
            modifier = Modifier.padding(horizontal = 48.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = AppColors.TextMuted,
          )
        }
      }
      if (state.episodes.isNotEmpty()) {
        item(key = "episodes") {
          EpisodePicker(state.episodes, state.episode, state::durationOf, viewModel::selectSeason, viewModel::selectEpisode)
        }
      }
      if (direct.isNotEmpty()) {
        item(key = "direct") { SourceRow("Direct", "Original files", direct, focus, onPlay) }
      }
      if (hls.isNotEmpty()) {
        item(key = "hls") { SourceRow("HLS", "Streams that adapt to your connection", hls, focus, onPlay) }
      }
    }
  }
}

/** Null when there is something to play or still loading. The server decides; the plan only explains a refusal. */
private fun DetailUiState.sourcesMessage(): String? {
  if (sources == SourcesState.Loading || currentSources.isNotEmpty()) return null
  return when (access) {
    PlaybackAccess.GUEST -> "Playing needs a 30nama account. Open Settings and sign in."
    PlaybackAccess.NO_PLAN -> "Your plan does not include playback. Renew it on the 30nama website, then sign in again."
    PlaybackAccess.ALLOWED ->
      (sources as? SourcesState.Failed)?.let { "Could not load the sources. ${it.message}" }
        ?: "This title has no sources yet. Check again later."
  }
}

/** Scrolls only as far as needed, unlike the TV default, which would push the header off screen. */
@OptIn(ExperimentalFoundationApi::class)
private class MinimalScroll(private val margin: Float) : BringIntoViewSpec {
  override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
    val overflow = offset + size + margin - containerSize
    return when {
      offset < margin -> offset - margin
      overflow > 0 -> minOf(overflow, offset - margin)
      else -> 0f
    }
  }
}
