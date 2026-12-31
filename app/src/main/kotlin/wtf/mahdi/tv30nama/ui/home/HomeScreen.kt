package wtf.mahdi.tv30nama.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import wtf.mahdi.tv30nama.LocalAppContainer
import wtf.mahdi.tv30nama.data.model.ImageUrlSelector
import wtf.mahdi.tv30nama.domain.ContinueItem
import wtf.mahdi.tv30nama.domain.PlayerArgs
import wtf.mahdi.tv30nama.domain.TitleSummary
import wtf.mahdi.tv30nama.domain.TitleType
import wtf.mahdi.tv30nama.ui.browse.StayAtTop
import wtf.mahdi.tv30nama.ui.components.AppButton
import wtf.mahdi.tv30nama.ui.components.LoadingState
import wtf.mahdi.tv30nama.ui.components.MessageState
import wtf.mahdi.tv30nama.ui.components.PosterCard
import wtf.mahdi.tv30nama.ui.components.PosterHeight
import wtf.mahdi.tv30nama.ui.components.PosterWidth
import wtf.mahdi.tv30nama.ui.images.TvImage
import wtf.mahdi.tv30nama.ui.shell.ActionDialog
import wtf.mahdi.tv30nama.ui.shell.DialogAction
import wtf.mahdi.tv30nama.ui.theme.AppColors

private const val HeroKey = "hero"
private val HeroHeight = 270.dp
private val SideMargin = 48.dp

@Composable
fun HomeScreen(
  onOpenDetail: (String) -> Unit,
  onOpenContinue: (ContinueItem) -> Unit,
  onPlay: (PlayerArgs) -> Unit,
  onBrowse: (slug: String, title: String) -> Unit,
) {
  val container = LocalAppContainer.current
  val viewModel = viewModel { HomeViewModel(container.catalog, container.auth, container.preferences.settings) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  // Also covers coming back from the player, where positions have changed.
  LifecycleResumeEffect(viewModel) {
    viewModel.onShown()
    onPauseOrDispose {}
  }

  val error = state.error
  when {
    state.loading -> LoadingState()
    error != null && state.isEmpty -> MessageState(error, actionLabel = "Try again", onAction = viewModel::load)
    state.isEmpty -> MessageState("There is nothing to show right now.", actionLabel = "Refresh", onAction = viewModel::load)
    else -> HomeContent(state, viewModel::removeFromContinueWatching, onOpenDetail, onOpenContinue, onPlay, onBrowse)
  }
}

/** Remembers the focused item by key, across navigation, without recomposing on every focus move. */
private class FocusMemory(var last: String?) {
  val requesters = HashMap<String, FocusRequester>()

  companion object {
    val Saver = Saver<FocusMemory, String>(save = { it.last.orEmpty() }, restore = { FocusMemory(it.ifEmpty { null }) })
  }
}

@Composable
private fun FocusMemory.track(key: String): Modifier {
  val requester = remember(key) { FocusRequester() }
  DisposableEffect(key) {
    requesters[key] = requester
    onDispose { requesters.remove(key, requester) }
  }
  return Modifier.focusRequester(requester).onFocusChanged { if (it.hasFocus) last = key }
}

/** The focus keys of everything on screen, by row and in order. */
private fun HomeUiState.focusRows(): Map<String, List<String>> = buildMap {
  if (hero != null) put(HeroKey, listOf(HeroKey, "$HeroKey/details"))
  if (continueWatching.isNotEmpty()) put("continue", continueWatching.map { it.focusKey() })
  rows.forEach { row ->
    put("row/${row.id}", row.items.map { "${row.id}/${it.id}" } + listOfNotNull(row.browseSlug?.let { "${row.id}/see-all" }))
  }
}

/** Where focus belongs once [old] turned into [new]: [last] itself, else its place in the row, else the top. */
internal fun keptFocus(last: String?, old: Map<String, List<String>>, new: Map<String, List<String>>): String? {
  if (new.values.any { last in it }) return last
  val (row, keys) = old.entries.firstOrNull { last in it.value } ?: return new.values.firstOrNull()?.first()
  val sameRow = new[row] ?: return new.values.firstOrNull()?.first()
  return sameRow[keys.indexOf(last).coerceAtMost(sameRow.lastIndex)]
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeContent(
  state: HomeUiState,
  onRemove: (ContinueItem) -> Unit,
  onOpenDetail: (String) -> Unit,
  onOpenContinue: (ContinueItem) -> Unit,
  onPlay: (PlayerArgs) -> Unit,
  onBrowse: (String, String) -> Unit,
) {
  val focus = rememberSaveable(saver = FocusMemory.Saver) { FocusMemory(null) }
  val focusRows = remember(state.hero != null, state.continueWatching, state.rows) { state.focusRows() }
  val shownRows = remember { arrayOf(focusRows) }
  // Runs before focus looks for a new place, when a refresh or a removal took the focused item away.
  SideEffect {
    focus.last = keptFocus(focus.last, shownRows[0], focusRows)
    shownRows[0] = focusRows
  }
  val listState = rememberLazyListState()
  StayAtTop(focusRows.keys.toList(), listState::isAtTop) { listState.requestScrollToItem(0) }
  var menuFor by remember { mutableStateOf<ContinueItem?>(null) }
  val rowSpec = LocalBringIntoViewSpec.current
  val density = LocalDensity.current
  val columnSpec = remember(density) { HomeColumnSpec(smallItem = with(density) { 120.dp.toPx() }) }

  CompositionLocalProvider(LocalBringIntoViewSpec provides columnSpec) {
    LazyColumn(
      Modifier.fillMaxSize()
        .focusProperties { onEnter = { focus.last?.let { focus.requesters[it] }?.requestFocus() } }
        .focusGroup(),
      state = listState,
      contentPadding = PaddingValues(top = if (state.hero == null) 27.dp else 0.dp, bottom = 48.dp),
      verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
      state.hero?.let { hero ->
        item(key = HeroKey, contentType = "hero") {
          Hero(hero, focus.track(HeroKey), focus.track("$HeroKey/details"), onOpenDetail, onPlay)
        }
      }
      if (state.continueWatching.isNotEmpty()) {
        item(key = "continue", contentType = "row") {
          PosterRow("Continue watching", rowSpec, state.continueWatching, note = state.removeError) {
            items(state.continueWatching, key = { it.id }, contentType = { "poster" }) { item ->
              PosterCard(
                title = item.title,
                onClick = { onOpenContinue(item) },
                onLongClick = { menuFor = item },
                subtitle = item.episodeLabel() ?: item.title.year,
                progress = item.progress,
                modifier = focus.track(item.focusKey()),
              )
            }
          }
        }
      }
      items(state.rows, key = { "row/${it.id}" }, contentType = { "row" }) { row ->
        PosterRow(row.title, rowSpec, row.items) {
          items(row.items, key = { it.id }, contentType = { "poster" }) { title ->
            PosterCard(title, { onOpenDetail(title.id) }, focus.track("${row.id}/${title.id}"))
          }
          val slug = row.browseSlug
          if (slug != null) {
            item(key = "see-all", contentType = "see-all") {
              SeeAllCard(row.title, { onBrowse(slug, row.title) }, focus.track("${row.id}/see-all"))
            }
          }
        }
      }
    }
  }

  menuFor?.let { item ->
    ActionDialog(
      title = listOfNotNull(item.title.title, item.episodeLabel()).joinToString("  "),
      actions =
        listOfNotNull(
          item.playerArgs()?.let { args -> DialogAction("Resume") { onPlay(args) } },
          DialogAction("Details") { onOpenContinue(item) },
          DialogAction("Remove from Continue watching") { onRemove(item) },
        ),
      onDismiss = { menuFor = null },
    )
  }
}

private fun ContinueItem.focusKey() = "continue/$id"

private fun ContinueItem.episodeLabel(): String? =
  if (season != null && episode != null) "S$season E$episode" else null

/** Null for a series without a known episode: one must be picked on the detail screen. */
private fun ContinueItem.playerArgs(): PlayerArgs? =
  if (title.type == TitleType.SERIES && episode == null) null
  else PlayerArgs(postId = title.id, title = title.title, season = season, episode = episode)

private fun LazyListState.isAtTop() = firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0

/**
 * Keeps a focused poster at 30% of the height, so its row title stays visible above it. Small items are
 * the hero's buttons, which should reveal the whole hero: ask for more than there is and let it stop at the top.
 */
@OptIn(ExperimentalFoundationApi::class)
private class HomeColumnSpec(private val smallItem: Float) : BringIntoViewSpec {
  override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
    if (size < smallItem) offset - containerSize else offset - containerSize * 0.3f
}

@Composable
private fun Hero(
  title: TitleSummary,
  primaryModifier: Modifier,
  detailsModifier: Modifier,
  onOpenDetail: (String) -> Unit,
  onPlay: (PlayerArgs) -> Unit,
) {
  Box(Modifier.fillMaxWidth().heightIn(min = HeroHeight)) {
    TvImage(
      url = ImageUrlSelector.backdrop(title.images),
      width = 480.dp,
      height = HeroHeight,
      modifier =
        Modifier.align(Alignment.TopEnd).drawWithContent {
          drawContent()
          drawRect(Brush.horizontalGradient(0f to AppColors.Background, 0.55f to Color.Transparent))
          drawRect(Brush.verticalGradient(0.7f to Color.Transparent, 1f to AppColors.Background))
        },
    )
    Column(
      Modifier.padding(start = SideMargin, top = 36.dp).width(440.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(
        title.title,
        style = MaterialTheme.typography.headlineLarge,
        color = AppColors.Text,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      val facts =
        listOfNotNull(
            title.year,
            if (title.type == TitleType.SERIES) "Series" else "Movie",
            title.imdbRating?.takeIf { it.isNotBlank() }?.let { "IMDb $it" },
            title.genres.take(3).joinToString(", "),
          )
          .filter { it.isNotBlank() }
      Text(facts.joinToString("  ·  "), color = AppColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
      title.plot?.takeIf { it.isNotBlank() }?.let {
        Text(
          it,
          style = MaterialTheme.typography.bodyMedium,
          color = AppColors.Text,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (title.type == TitleType.SERIES) {
          AppButton("Choose episode", { onOpenDetail(title.id) }, primaryModifier, primary = true)
        } else {
          AppButton("Play", { onPlay(PlayerArgs(title.id, title.title)) }, primaryModifier, primary = true)
          AppButton("Details", { onOpenDetail(title.id) }, detailsModifier)
        }
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PosterRow(
  title: String,
  spec: BringIntoViewSpec,
  items: List<Any>,
  note: String? = null,
  content: LazyListScope.() -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(
      title,
      modifier = Modifier.padding(horizontal = SideMargin),
      style = MaterialTheme.typography.titleLarge,
      color = AppColors.Text,
      maxLines = 1,
    )
    if (note != null) {
      Text(note, modifier = Modifier.padding(horizontal = SideMargin), color = AppColors.Error, maxLines = 2)
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
      val rowState = rememberLazyListState()
      StayAtTop(items, rowState::isAtTop) { rowState.requestScrollToItem(0) }
      LazyRow(
        Modifier.focusRestorer(),
        state = rowState,
        contentPadding = PaddingValues(horizontal = SideMargin),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
      )
    }
  }
}

@Composable
private fun SeeAllCard(rowTitle: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val shape = RoundedCornerShape(8.dp)
  Card(
    onClick = onClick,
    modifier = modifier.size(PosterWidth, PosterHeight).semantics { contentDescription = "See all, $rowTitle" },
    shape = CardDefaults.shape(shape),
    scale = CardDefaults.scale(focusedScale = 1.06f),
    border = CardDefaults.border(focusedBorder = Border(BorderStroke(3.dp, AppColors.Accent), shape = shape)),
    colors = CardDefaults.colors(containerColor = AppColors.Surface, contentColor = AppColors.Text),
  ) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      Text("See all", style = MaterialTheme.typography.titleMedium)
    }
  }
}
