package wtf.mahdi.tv30nama.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import wtf.mahdi.tv30nama.domain.PlayableSource
import wtf.mahdi.tv30nama.domain.SourceKind
import wtf.mahdi.tv30nama.player.SubtitleSlot
import wtf.mahdi.tv30nama.player.TrackOption
import wtf.mahdi.tv30nama.player.languageName
import wtf.mahdi.tv30nama.player.other
import wtf.mahdi.tv30nama.ui.theme.AppColors

enum class PlayerDrawer { EPISODES, SOURCES, AUDIO, SUBTITLES, STYLE }

private data class Entry(
  val key: String,
  val title: String,
  val detail: String? = null,
  val selected: Boolean = false,
  /** A second line that reports a problem. */
  val warning: Boolean = false,
  val onClick: () -> Unit,
)

private sealed interface DrawerRow {
  data class Header(val text: String) : DrawerRow
  data class Item(val entry: Entry) : DrawerRow
}

@Composable
fun PlayerDrawerPanel(
  drawer: PlayerDrawer,
  state: PlayerUiState,
  viewModel: PlayerViewModel,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier
      .fillMaxHeight()
      .width(400.dp)
      .background(AppColors.Surface.copy(alpha = 0.96f))
      .padding(start = 20.dp, end = 32.dp, top = 27.dp)
  ) {
    when (drawer) {
      PlayerDrawer.EPISODES -> EpisodesDrawer(state, viewModel, onClose)
      PlayerDrawer.SOURCES -> SourcesDrawer(state, viewModel, onClose)
      PlayerDrawer.AUDIO -> AudioDrawer(state, viewModel)
      PlayerDrawer.SUBTITLES ->
        if (state.search != null) SubtitleSearchDrawer(state.search, viewModel)
        else key(state.subtitleMenu) { SubtitlesDrawer(state, state.subtitleMenu, viewModel) }
      PlayerDrawer.STYLE -> SubtitleStyleDrawer(state, viewModel)
    }
  }
}

@Composable
private fun EpisodesDrawer(state: PlayerUiState, viewModel: PlayerViewModel, onClose: () -> Unit) {
  DrawerTitle("Episodes")
  val rows =
    remember(state.episodes, state.episode) {
      state.episodes
        .groupBy { it.season }
        .flatMap { (season, episodes) ->
          listOf(DrawerRow.Header("Season $season")) +
            episodes.map { episode ->
              DrawerRow.Item(
                Entry(episode.label(), "Episode ${episode.episode}", selected = episode == state.episode) {
                  viewModel.playEpisode(episode)
                  onClose()
                }
              )
            }
        }
    }
  DrawerList(rows)
}

@Composable
private fun SourcesDrawer(state: PlayerUiState, viewModel: PlayerViewModel, onClose: () -> Unit) {
  DrawerTitle("Quality & sources")
  val rows = buildList {
    // A stream carries several qualities of its own; a file has one.
    if (state.source?.kind == SourceKind.HLS && state.videoTracks.size > 1) {
      add(DrawerRow.Header("Stream quality"))
      add(DrawerRow.Item(Entry("auto", "Automatic", selected = state.videoAutomatic) { viewModel.selectVideo(null) }))
      state.videoTracks.filter { it.supported }.forEach { track ->
        add(
          DrawerRow.Item(
            Entry("v${track.key}", track.title, track.detail, !state.videoAutomatic && track.selected) {
              viewModel.selectVideo(track.key)
            }
          )
        )
      }
      add(DrawerRow.Header("Sources"))
    }
    state.sources.forEach { source ->
      add(
        DrawerRow.Item(
          Entry(source.id, source.label(), source.details(), source.id == state.source?.id) {
            viewModel.switchSource(source)
            onClose()
          }
        )
      )
    }
  }
  if (rows.isEmpty()) EmptyDrawer("There are no sources to choose from.") else DrawerList(rows, focusKey = state.source?.id)
}

private fun PlayableSource.details(): String =
  listOfNotNull(
      if (kind == SourceKind.HLS) "Stream" else "Direct file",
      size,
      encoder,
      if (persianSubtitle) "Persian subtitles" else null,
    )
    .plus(tags)
    .filter(String::isNotBlank)
    .joinToString(" · ")

@Composable
private fun AudioDrawer(state: PlayerUiState, viewModel: PlayerViewModel) {
  DrawerTitle("Audio")
  if (state.audioTracks.isEmpty()) {
    EmptyDrawer(if (state.buffering) "The audio tracks are still loading." else "This source has no audio tracks.")
  } else {
    DrawerList(state.audioTracks.map { DrawerRow.Item(it.toEntry("a", it.selected) { viewModel.selectAudio(it.key) }) })
  }
}

private fun TrackOption.toEntry(prefix: String, selected: Boolean, onClick: () -> Unit) =
  if (supported) Entry(prefix + key, title, detail, selected, onClick = onClick)
  else Entry(prefix + key, title, "Not supported by this device", warning = true) {}

@Composable
private fun SubtitlesDrawer(state: PlayerUiState, slot: SubtitleSlot, viewModel: PlayerViewModel) {
  val primary = slot == SubtitleSlot.PRIMARY
  DrawerTitle(if (primary) "Subtitles" else "Second subtitle")
  val current = state.slot(slot)
  val other = state.slot(slot.other)
  val rows = buildList {
    if (!primary) {
      add(DrawerRow.Item(Entry("back", "Back to subtitles") { viewModel.openSubtitleMenu(SubtitleSlot.PRIMARY) }))
    }
    add(
      DrawerRow.Item(
        Entry("off", "Off", selected = current.choice == SubtitleChoice.Off && current.loadingId == null) {
          viewModel.subtitlesOff(slot)
        }
      )
    )
    if (primary) {
      add(
        DrawerRow.Item(
          Entry("second", "Second subtitle", state.describe(SubtitleSlot.SECOND)) {
            viewModel.openSubtitleMenu(SubtitleSlot.SECOND)
          }
        )
      )
    }
    val searching = current.loadingId == SlotState.ONLINE
    add(
      DrawerRow.Item(
        Entry("search", "Search online (SubDL)", if (searching) "Looking for subtitles..." else null) {
          viewModel.searchSubtitles()
        }
      )
    )
    if (primary) {
      val (first, second) = state.pairLanguages
      val pair = "${languageName(first) ?: first} + ${languageName(second) ?: second}"
      add(DrawerRow.Item(Entry("pair", "Find both online", pair) { viewModel.findBothOnline() }))
    }
    // The same file twice would only cover the picture.
    val used = if (primary) null else (other.choice as? SubtitleChoice.Sideloaded)?.track?.id
    val files = state.sideloadedSubtitles.filter { it.id != used }
    if (files.isNotEmpty()) add(DrawerRow.Header("Separate files"))
    files.forEach { track ->
      val loading = current.loadingId == track.id
      add(
        DrawerRow.Item(
          Entry(
            "s${track.id}",
            track.label.ifBlank { languageName(track.language) ?: "Subtitles" },
            when {
              loading -> "Loading..."
              track.isDownloaded() -> listOfNotNull(languageName(track.language), "Downloaded").joinToString(" · ")
              else -> languageName(track.language)
            },
            selected = loading || (current.choice as? SubtitleChoice.Sideloaded)?.track?.id == track.id,
          ) {
            viewModel.selectSideloaded(slot, track)
          }
        )
      )
    }
    if (!primary && other.choice == SubtitleChoice.Embedded) {
      add(DrawerRow.Header("The first subtitle is inside the video, so this one needs a separate file."))
    } else {
      if (state.embeddedSubtitles.isNotEmpty()) add(DrawerRow.Header("In the video (timing can't be changed)"))
      state.embeddedSubtitles.forEach { track ->
        add(
          DrawerRow.Item(
            track.toEntry("e", current.choice == SubtitleChoice.Embedded && track.selected) {
              viewModel.selectEmbedded(slot, track.key)
            }
          )
        )
      }
    }
  }
  DrawerList(rows)
}

private fun PlayerUiState.describe(slot: SubtitleSlot): String {
  val state = slot(slot)
  if (state.loadingId != null) return "Loading..."
  return when (val choice = state.choice) {
    SubtitleChoice.Off -> "Off"
    SubtitleChoice.Embedded -> embeddedSubtitles.firstOrNull { it.selected }?.title ?: "In the video"
    is SubtitleChoice.Sideloaded -> languageName(choice.track.language) ?: choice.track.label
  }
}

@Composable
private fun SubtitleSearchDrawer(search: SubtitleSearch, viewModel: PlayerViewModel) {
  DrawerTitle("SubDL subtitles")
  val back = DrawerRow.Item(Entry("back", "Back to subtitles") { viewModel.closeSearch() })
  val again = DrawerRow.Item(Entry("again", "Search again") { viewModel.searchSubtitles() })
  when (search) {
    SubtitleSearch.Loading -> DrawerList(listOf(back, DrawerRow.Header("Searching...")))
    SubtitleSearch.Unconfigured ->
      DrawerList(
        listOf(back, DrawerRow.Header("Subtitle search needs a free SubDL API key. Add yours in Settings."))
      )
    SubtitleSearch.Empty ->
      DrawerList(listOf(back, again, DrawerRow.Header("SubDL has no subtitles for this title yet.")))
    is SubtitleSearch.Failed -> DrawerList(listOf(back, again, DrawerRow.Header(search.message)))
    is SubtitleSearch.Results -> {
      val rows = buildList {
        add(back)
        search.error?.let { add(DrawerRow.Header("Couldn't download the subtitles. $it")) }
        search.items.forEach { item ->
          val detail =
            if (item.id == search.downloadingId) "Downloading..."
            else listOfNotNull(languageName(item.language) ?: item.language, item.author).joinToString(" · ")
          add(DrawerRow.Item(Entry("o${item.id}", item.releaseName, detail) { viewModel.downloadSubtitle(item) }))
        }
      }
      DrawerList(rows, focusKey = search.items.firstOrNull()?.let { "o${it.id}" }, focusAgain = search.items)
    }
  }
}

@Composable
internal fun DrawerTitle(text: String) {
  Text(
    text,
    modifier = Modifier.padding(start = 12.dp, bottom = 14.dp),
    style = MaterialTheme.typography.titleLarge,
    color = AppColors.Text,
  )
}

/** Keeps the focus inside the drawer although there is nothing to choose. */
@Composable
private fun EmptyDrawer(message: String) {
  DrawerList(listOf(DrawerRow.Item(Entry("empty", message) {})))
}

/** Focuses [focusKey], else the selected row, else the first one; [focusAgain] repeats that. */
@Composable
private fun DrawerList(rows: List<DrawerRow>, focusKey: String? = null, focusAgain: Any? = null) {
  val items = rows.filterIsInstance<DrawerRow.Item>().map { it.entry }
  val target =
    remember(focusAgain) {
      (items.firstOrNull { it.key == focusKey } ?: items.firstOrNull { it.selected } ?: items.firstOrNull())?.key
    }
  val targetIndex = remember(focusAgain) { rows.indexOfFirst { it is DrawerRow.Item && it.entry.key == target } }
  val requester = remember { FocusRequester() }
  // Two rows of context above the current choice.
  val list = rememberLazyListState((targetIndex - 2).coerceAtLeast(0))
  LaunchedEffect(focusAgain) {
    if (targetIndex >= 0) list.scrollToItem((targetIndex - 2).coerceAtLeast(0))
    requester.requestWhenReady()
  }
  LazyColumn(
    state = list,
    contentPadding = PaddingValues(bottom = 27.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    itemsIndexed(
      rows,
      key = { index, row -> if (row is DrawerRow.Item) row.entry.key else "header$index" },
      contentType = { _, row -> row is DrawerRow.Item },
    ) { _, row ->
      when (row) {
        is DrawerRow.Header ->
          Text(
            row.text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelLarge,
            color = AppColors.TextMuted,
          )
        is DrawerRow.Item ->
          DrawerItem(row.entry, if (row.entry.key == target) Modifier.focusRequester(requester) else Modifier)
      }
    }
  }
}

@Composable
private fun DrawerItem(entry: Entry, modifier: Modifier) {
  ListItem(
    selected = entry.selected,
    onClick = entry.onClick,
    modifier = modifier.fillMaxWidth(),
    scale = ListItemDefaults.scale(focusedScale = 1f),
    colors =
      ListItemDefaults.colors(
        contentColor = AppColors.Text,
        selectedContainerColor = AppColors.Accent.copy(alpha = 0.18f),
        selectedContentColor = AppColors.Accent,
        focusedContainerColor = AppColors.Text,
        focusedContentColor = AppColors.Background,
        focusedSelectedContainerColor = AppColors.Text,
        focusedSelectedContentColor = AppColors.Background,
      ),
    headlineContent = { Text(entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    supportingContent =
      if (entry.detail.isNullOrBlank()) null
      else {
        {
          if (entry.warning) Text(entry.detail, color = AppColors.Error)
          else Text(entry.detail, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
      },
    trailingContent =
      if (!entry.selected) null
      else {
        { Icon(Icons.Filled.Check, contentDescription = "Selected", modifier = Modifier.size(20.dp)) }
      },
  )
}
