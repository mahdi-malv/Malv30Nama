package wtf.mahdi.tv30nama.ui.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged

/** Remembers which element of a screen had focus and hands focus back to it when the screen returns. */
@Stable
class SavedFocus(key: String? = null) {
  /** A request that no element has taken yet. A null [key] means "the screen's default element". */
  class Target(val key: String?) {
    val createdAt: Long = System.nanoTime()
  }

  /** Last focused element. Not snapshot state: it changes on every D-pad press. */
  var key: String? = key
    private set

  /** True while [key] still has focus. */
  var active = false
    private set

  var target: Target? by mutableStateOf(Target(key))
    private set

  fun moveTo(key: String) {
    target = Target(key)
  }

  fun reset() {
    key = null
    target = Target(null)
  }

  fun wants(key: String, isDefault: Boolean = false): Boolean =
    target?.let { it.key == key || (it.key == null && isDefault) } ?: false

  internal fun onFocus(key: String, wanted: Boolean) {
    val pending = target
    // The framework may focus the first element of a new screen by itself; that must not
    // cancel a restore which is a few frames away.
    if (pending?.key != null && !wanted && System.nanoTime() - pending.createdAt < RESTORE_WINDOW_NANOS) return
    this.key = key
    active = true
    target = null
  }

  internal fun onBlur(key: String) {
    if (this.key == key) active = false
  }

  private companion object {
    const val RESTORE_WINDOW_NANOS = 500_000_000L
  }
}

private val SavedFocusSaver =
  Saver<SavedFocus, String>(save = { it.key.orEmpty() }, restore = { SavedFocus(it.ifEmpty { null }) })

@Composable fun rememberSavedFocus(): SavedFocus = rememberSaveable(saver = SavedFocusSaver) { SavedFocus() }

/** Tracks this element as [key]; requests focus while [wanted]. */
@Composable
fun Modifier.savedFocus(focus: SavedFocus, key: String, wanted: Boolean = focus.wants(key)): Modifier {
  val requester = remember { FocusRequester() }
  val target = focus.target
  LaunchedEffect(target, wanted) {
    if (!wanted) return@LaunchedEffect
    // Lazy items can need a few frames before they accept focus.
    repeat(10) {
      withFrameNanos {}
      if (focus.target !== target) return@LaunchedEffect
      requester.requestFocus()
    }
  }
  return this.focusRequester(requester).onFocusChanged {
    if (it.hasFocus) focus.onFocus(key, wanted) else focus.onBlur(key)
  }
}
