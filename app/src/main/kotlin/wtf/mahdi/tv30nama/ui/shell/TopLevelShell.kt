package wtf.mahdi.tv30nama.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home as HomeIcon
import androidx.compose.material.icons.rounded.Search as SearchIcon
import androidx.compose.material.icons.rounded.Settings as SettingsIcon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import wtf.mahdi.tv30nama.Browse
import wtf.mahdi.tv30nama.Home
import wtf.mahdi.tv30nama.MyLists
import wtf.mahdi.tv30nama.Search
import wtf.mahdi.tv30nama.Settings
import wtf.mahdi.tv30nama.TopLevel
import wtf.mahdi.tv30nama.ui.theme.AppColors

private val RailWidth = 80.dp
private val DrawerWidth = 232.dp

/** Screens bring their own 48dp margin, so content starts under the rail and clears it by 8dp. */
private val ContentStart = 40.dp

private class Section(val key: TopLevel, val label: String, val icon: ImageVector)

private val Sections =
  listOf(
    Section(Home, "Home", Icons.Rounded.HomeIcon),
    Section(Search, "Search", Icons.Rounded.SearchIcon),
    Section(Browse(), "Browse", Icons.Rounded.GridView),
    Section(MyLists, "My lists", Icons.Rounded.Bookmark),
    Section(Settings, "Settings", Icons.Rounded.SettingsIcon),
  )

private class ShellFocus {
  val content = FocusRequester()
  val sink = FocusRequester()
  val anchor = FocusRequester()
  val selected = FocusRequester()
  var inContent by mutableStateOf(false)
  var inSink by mutableStateOf(false)
  var inDrawer by mutableStateOf(false)
  var focusedChild: LayoutCoordinates? = null
  var lastBounds by mutableStateOf(Rect.Zero)
  var anchorEnabled = false

  /** Searches rightwards from where content was left; works however deep the focused item is nested. */
  fun returnToContent(focusManager: FocusManager) {
    anchorEnabled = true
    val moved = anchor.requestFocus() && focusManager.moveFocus(FocusDirection.Right)
    anchorEnabled = false
    if (!moved && !content.requestFocus()) sink.requestFocus()
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TopLevelShell(current: TopLevel, onNavigate: (TopLevel) -> Unit, content: @Composable () -> Unit) {
  val focus = remember { ShellFocus() }
  val focusManager = LocalFocusManager.current
  KeepContentFocused(focus)
  BackHandler(enabled = focus.inDrawer) { focus.returnToContent(focusManager) }

  Box(Modifier.fillMaxSize()) {
    // Holds focus while a screen has nothing focusable, so the drawer never opens by itself.
    Box(
      Modifier.fillMaxSize()
        .padding(start = RailWidth)
        .focusRequester(focus.sink)
        .onFocusChanged { focus.inSink = it.isFocused }
        .focusProperties { canFocus = !focus.inContent }
        .focusable()
    )
    Box(
      Modifier.fillMaxSize()
        .padding(start = ContentStart)
        .focusRequester(focus.content)
        .onFocusChanged { focus.inContent = it.hasFocus }
        .onFocusedBoundsChanged { focus.focusedChild = it }
        .focusProperties {
          onExit = {
            focus.focusedChild?.takeIf { it.isAttached }?.let { focus.lastBounds = it.boundsInRoot() }
          }
        }
        .focusGroup()
    ) {
      content()
    }
    if (focus.inDrawer) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)))
    Box(
      Modifier.layout { measurable, constraints ->
          val bounds = focus.lastBounds
          val height = bounds.height.toInt().coerceAtLeast(1)
          val placeable = measurable.measure(Constraints.fixed(1, height))
          layout(constraints.minWidth, constraints.minHeight) {
            placeable.place(RailWidth.roundToPx() - 1, bounds.top.toInt())
          }
        }
        .focusRequester(focus.anchor)
        .focusProperties { canFocus = focus.anchorEnabled }
        .focusable()
    )
    Drawer(current, focus, onNavigate, onReturn = { focus.returnToContent(focusManager) })
  }
}

@Composable
private fun KeepContentFocused(focus: ShellFocus) {
  val lifecycleOwner = LocalLifecycleOwner.current
  LaunchedEffect(focus) {
    withFrameNanos {}
    if (!focus.inContent) focus.sink.requestFocus()
  }
  // Content that removes its focused item leaves nothing focused. Only the settled screen may react,
  // otherwise a screen that is animating out would pull focus back from the new one.
  LaunchedEffect(focus, lifecycleOwner) {
    lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      snapshotFlow { focus.inContent || focus.inDrawer || focus.inSink }
        .collectLatest { focused ->
          if (!focused) {
            delay(60)
            focus.sink.requestFocus()
          }
        }
    }
  }
  LaunchedEffect(focus, focus.inSink) {
    while (focus.inSink) {
      withFrameNanos {}
      if (focus.content.requestFocus()) break
      delay(100)
    }
  }
}

@Composable
private fun Drawer(
  current: TopLevel,
  focus: ShellFocus,
  onNavigate: (TopLevel) -> Unit,
  onReturn: () -> Unit,
) {
  val open = focus.inDrawer
  Column(
    Modifier.fillMaxHeight()
      .width(if (open) DrawerWidth else RailWidth)
      .background(if (open) AppColors.Surface else AppColors.Background)
      .onPreviewKeyEvent { event ->
        if (event.key == Key.DirectionRight) {
          if (event.type == KeyEventType.KeyDown) onReturn()
          true
        } else {
          false
        }
      }
      .onFocusChanged { focus.inDrawer = it.hasFocus }
      .focusProperties {
        // Only a deliberate Left opens the drawer; Up/Down and automatic focus must not land here.
        onEnter = {
          if (requestedFocusDirection == FocusDirection.Left) focus.selected.requestFocus()
          else cancelFocusChange()
        }
        onExit = {
          if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) {
            cancelFocusChange()
          }
        }
      }
      .focusGroup()
      .padding(start = 40.dp, end = if (open) 16.dp else 0.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
  ) {
    Sections.forEach { section ->
      val selected = section.key::class == current::class
      DrawerItem(
        section = section,
        selected = selected,
        open = open,
        onClick = { if (section.key == current) onReturn() else onNavigate(section.key) },
        modifier = if (selected) Modifier.focusRequester(focus.selected) else Modifier,
      )
    }
  }
}

@Composable
private fun DrawerItem(
  section: Section,
  selected: Boolean,
  open: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    onClick = onClick,
    modifier =
      modifier
        .then(if (open) Modifier.fillMaxWidth() else Modifier.width(40.dp))
        .height(40.dp)
        .semantics {
          contentDescription = section.label
          this.selected = selected
        },
    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    colors =
      ClickableSurfaceDefaults.colors(
        containerColor = Color.Transparent,
        contentColor = if (selected) AppColors.Accent else AppColors.TextMuted,
        focusedContainerColor = AppColors.Text,
        focusedContentColor = AppColors.Background,
        pressedContainerColor = AppColors.Text,
        pressedContentColor = AppColors.Background,
      ),
  ) {
    Row(Modifier.fillMaxHeight().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(section.icon, contentDescription = null, modifier = Modifier.size(24.dp))
      if (open) {
        Text(
          section.label,
          modifier = Modifier.padding(start = 16.dp),
          style = MaterialTheme.typography.titleMedium,
          maxLines = 1,
        )
      }
    }
  }
}
