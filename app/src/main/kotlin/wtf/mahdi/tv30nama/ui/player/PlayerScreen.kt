@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package wtf.mahdi.tv30nama.ui.player

import android.view.KeyEvent as AndroidKeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import wtf.mahdi.tv30nama.LocalAppContainer
import wtf.mahdi.tv30nama.domain.PlayerArgs
import wtf.mahdi.tv30nama.player.SubtitleSlot
import wtf.mahdi.tv30nama.ui.components.AppButton
import wtf.mahdi.tv30nama.ui.components.LoadingState
import wtf.mahdi.tv30nama.ui.components.Spinner
import wtf.mahdi.tv30nama.ui.theme.AppColors

private const val OSD_TIMEOUT_MS = 4_000L

private val mediaKeys =
  setOf(
    AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
    AndroidKeyEvent.KEYCODE_HEADSETHOOK,
    AndroidKeyEvent.KEYCODE_MEDIA_PLAY,
    AndroidKeyEvent.KEYCODE_MEDIA_PAUSE,
    AndroidKeyEvent.KEYCODE_MEDIA_STOP,
    AndroidKeyEvent.KEYCODE_MEDIA_NEXT,
    AndroidKeyEvent.KEYCODE_MEDIA_PREVIOUS,
    AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
    AndroidKeyEvent.KEYCODE_MEDIA_REWIND,
  )

private enum class OsdMode {
  HIDDEN,
  /** Visible, but the keys still work on the video: Left and Right seek. */
  TIMELINE,
  /** The button row has the focus. */
  CONTROLS,
}

@Stable
private class PlayerScreenState {
  var osd by mutableStateOf(OsdMode.TIMELINE)
  var drawer by mutableStateOf<PlayerDrawer?>(null)
  /** Grows with every key press, which restarts the auto-hide timer. */
  var interactions by mutableIntStateOf(0)
  /** The button that gets the focus when the row does. */
  var returnTo by mutableStateOf(OsdControl.PLAY)

  fun open(target: PlayerDrawer) {
    drawer = target
  }

  fun closeDrawer() {
    drawer = null
    osd = OsdMode.CONTROLS
  }

  fun showTimeline() {
    returnTo = OsdControl.PLAY
    osd = OsdMode.TIMELINE
  }

  fun hide() {
    returnTo = OsdControl.PLAY
    osd = OsdMode.HIDDEN
  }
}

@Composable
fun PlayerScreen(args: PlayerArgs, onExit: () -> Unit) {
  val container = LocalAppContainer.current
  val appContext = LocalContext.current.applicationContext
  val viewModel: PlayerViewModel =
    viewModel(factory = viewModelFactory { initializer { PlayerViewModel(container, appContext, args) } })
  val state by viewModel.state.collectAsStateWithLifecycle()
  val player by viewModel.player.collectAsStateWithLifecycle()
  val pill by viewModel.pill.collectAsStateWithLifecycle()
  val ended by viewModel.exit.collectAsStateWithLifecycle()
  val screen = remember { PlayerScreenState() }

  val rootFocus = remember { FocusRequester() }
  val pillFocus = remember { FocusRequester() }
  val controlFocus = remember { OsdControl.entries.associateWith { FocusRequester() } }

  val currentOnExit by rememberUpdatedState(onExit)
  val exit = {
    viewModel.finish()
    currentOnExit()
  }

  LifecycleStartEffect(viewModel) {
    viewModel.onForeground()
    // After a stay in the background the video is paused; the OSD says so.
    if (screen.osd == OsdMode.HIDDEN) screen.showTimeline()
    onStopOrDispose { viewModel.onBackground() }
  }
  LaunchedEffect(ended) { if (ended) exit() }

  val failure = state.phase as? PlayerPhase.Failed
  LaunchedEffect(failure != null) {
    if (failure != null) {
      screen.drawer = null
      screen.hide()
    }
  }

  BackHandler {
    when {
      screen.drawer == PlayerDrawer.SUBTITLES && state.search != null -> viewModel.closeSearch()
      screen.drawer == PlayerDrawer.SUBTITLES && state.subtitleMenu == SubtitleSlot.SECOND ->
        viewModel.openSubtitleMenu(SubtitleSlot.PRIMARY)
      screen.drawer != null -> screen.closeDrawer()
      failure == null && screen.osd != OsdMode.HIDDEN -> screen.hide()
      else -> exit()
    }
  }

  val playing = state.phase == PlayerPhase.Playing
  val osdVisible = playing && screen.osd != OsdMode.HIDDEN && screen.drawer == null
  val pillVisible = playing && pill != null && screen.drawer == null
  val pillFocused = pillVisible && screen.osd != OsdMode.CONTROLS

  LaunchedEffect(osdVisible, state.playing) {
    if (!osdVisible || !state.playing) return@LaunchedEffect
    snapshotFlow { screen.interactions }.collectLatest {
      delay(OSD_TIMEOUT_MS)
      screen.hide()
    }
  }
  LaunchedEffect(screen.osd, screen.drawer, state.phase, pillFocused) {
    when {
      // The drawer and the error panel place the focus themselves.
      screen.drawer != null || failure != null -> Unit
      playing && screen.osd == OsdMode.CONTROLS -> controlFocus.getValue(screen.returnTo).requestWhenReady()
      pillFocused -> pillFocus.requestWhenReady()
      else -> rootFocus.requestWhenReady()
    }
  }

  Box(
    Modifier.fillMaxSize()
      .background(Color.Black)
      .focusRequester(rootFocus)
      .onPreviewKeyEvent { handleKey(it, viewModel, screen, enabled = playing, pillFocused = pillFocused) }
      .focusable()
  ) {
    // A new surface per source, or the last picture of the old one stays behind the new video.
    key(state.source?.id) { VideoSurface(player, keepScreenOn = playing && state.playing) }
    if (playing) {
      SubtitleOverlay(
        viewModel.subtitleFrame,
        state.subtitleStyle,
        state.secondSubtitleStyle,
        topPadding = if (osdVisible) 116.dp else 32.dp,
        bottomPadding = if (osdVisible) 140.dp else 32.dp,
      )
    }
    if (playing && state.buffering) Spinner(Modifier.align(Alignment.Center))
    if (osdVisible) {
      PlayerOsd(
        state = state,
        progress = viewModel.progress,
        pendingSeek = viewModel.pendingSeek,
        controlsFocused = screen.osd == OsdMode.CONTROLS,
        requesters = controlFocus,
        onControl = { control ->
          when (control) {
            OsdControl.PLAY -> viewModel.togglePlay()
            OsdControl.NEXT -> viewModel.playNextEpisode()
            else -> {
              screen.returnTo = control
              viewModel.openSubtitleMenu(SubtitleSlot.PRIMARY)
              control.drawer?.let(screen::open)
            }
          }
        },
      )
    }
    pill?.takeIf { pillVisible }?.let {
      PillButton(
        it,
        viewModel::activatePill,
        Modifier.align(Alignment.BottomEnd)
          .padding(end = 48.dp, bottom = if (osdVisible) 140.dp else 48.dp)
          .focusRequester(pillFocus),
      )
    }
    if (state.phase == PlayerPhase.Loading) LoadingState()
    if (failure != null && screen.drawer == null) {
      FailurePanel(
        failure,
        canChoose = state.sources.size > 1,
        onRetry = viewModel::retry,
        onNext = viewModel::tryNextSource,
        onChoose = {
          screen.returnTo = OsdControl.SOURCES
          screen.open(PlayerDrawer.SOURCES)
        },
        onExit = exit,
      )
    }
    screen.drawer?.let {
      PlayerDrawerPanel(it, state, viewModel, screen::closeDrawer, Modifier.align(Alignment.CenterEnd))
    }
    state.notice?.let { Notice(it, Modifier.align(Alignment.TopCenter)) }
  }
}

/** Returns true when the key was used up here and must not reach the focused button. */
private fun handleKey(
  event: KeyEvent,
  viewModel: PlayerViewModel,
  screen: PlayerScreenState,
  enabled: Boolean,
  pillFocused: Boolean,
): Boolean {
  val native = event.nativeKeyEvent
  // A key-up on its own would travel on to another app's media session.
  if (event.type != KeyEventType.KeyDown) return enabled && native.keyCode in mediaKeys
  val repeat = native.repeatCount > 0
  screen.interactions++
  if (!enabled) return false

  fun seek(forward: Boolean): Boolean {
    if (screen.drawer == null && screen.osd == OsdMode.HIDDEN) screen.showTimeline()
    viewModel.seekKey(forward, repeat)
    return true
  }
  fun once(action: () -> Unit): Boolean {
    if (!repeat) {
      if (screen.drawer == null && screen.osd == OsdMode.HIDDEN) screen.showTimeline()
      action()
    }
    return true
  }
  when (native.keyCode) {
    AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
    AndroidKeyEvent.KEYCODE_HEADSETHOOK -> return once { viewModel.togglePlay() }
    AndroidKeyEvent.KEYCODE_MEDIA_PLAY -> return once { viewModel.setPlaying(true) }
    AndroidKeyEvent.KEYCODE_MEDIA_PAUSE,
    AndroidKeyEvent.KEYCODE_MEDIA_STOP -> return once { viewModel.setPlaying(false) }
    AndroidKeyEvent.KEYCODE_MEDIA_NEXT -> return once { viewModel.playNextEpisode() }
    AndroidKeyEvent.KEYCODE_MEDIA_PREVIOUS -> return once { viewModel.playPreviousEpisode() }
    AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> return seek(forward = true)
    AndroidKeyEvent.KEYCODE_MEDIA_REWIND -> return seek(forward = false)
  }
  if (screen.drawer != null) return false
  if (screen.osd == OsdMode.CONTROLS) {
    if (native.keyCode != AndroidKeyEvent.KEYCODE_DPAD_UP) return false
    if (!repeat) screen.showTimeline()
    return true
  }
  return when (native.keyCode) {
    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> seek(forward = false)
    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> seek(forward = true)
    AndroidKeyEvent.KEYCODE_DPAD_UP,
    AndroidKeyEvent.KEYCODE_DPAD_DOWN -> {
      if (!repeat) screen.osd = OsdMode.CONTROLS
      true
    }
    AndroidKeyEvent.KEYCODE_DPAD_CENTER,
    AndroidKeyEvent.KEYCODE_ENTER,
    AndroidKeyEvent.KEYCODE_NUMPAD_ENTER -> if (pillFocused) false else once { viewModel.togglePlay() }
    else -> false
  }
}

@Composable
private fun VideoSurface(player: Player?, keepScreenOn: Boolean) {
  AndroidView(
    factory = { context ->
      PlayerView(context).apply {
        useController = false
        // Subtitles are drawn by SubtitleOverlay.
        subtitleView?.visibility = View.GONE
        isFocusable = false
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
      }
    },
    update = {
      it.player = player
      it.keepScreenOn = keepScreenOn
    },
    onRelease = { it.player = null },
    modifier = Modifier.fillMaxSize(),
  )
}

@Composable
private fun FailurePanel(
  failure: PlayerPhase.Failed,
  canChoose: Boolean,
  onRetry: () -> Unit,
  onNext: () -> Unit,
  onChoose: () -> Unit,
  onExit: () -> Unit,
) {
  val focus = remember { FocusRequester() }
  LaunchedEffect(failure) { focus.requestWhenReady() }
  Column(
    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.8f)),
    verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
      failure.message,
      modifier = Modifier.width(560.dp),
      style = MaterialTheme.typography.titleLarge,
      color = AppColors.Text,
      textAlign = TextAlign.Center,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      AppButton("Retry", onRetry, Modifier.focusRequester(focus), primary = true)
      if (failure.canTryNext) AppButton("Try next source", onNext)
      if (canChoose) AppButton("Choose source", onChoose)
      AppButton("Back", onExit)
    }
  }
}

@Composable
private fun Notice(message: String, modifier: Modifier = Modifier) {
  Text(
    message,
    modifier =
      modifier
        .padding(top = 27.dp)
        .background(AppColors.SurfaceHigh, RoundedCornerShape(8.dp))
        .padding(horizontal = 20.dp, vertical = 10.dp),
    style = MaterialTheme.typography.bodyLarge,
    color = AppColors.Text,
  )
}
