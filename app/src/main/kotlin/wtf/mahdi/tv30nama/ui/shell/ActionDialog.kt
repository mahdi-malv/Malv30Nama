package wtf.mahdi.tv30nama.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import wtf.mahdi.tv30nama.ui.components.AppButton
import wtf.mahdi.tv30nama.ui.theme.AppColors
import wtf.mahdi.tv30nama.ui.theme.ScaledWindow

internal class DialogAction(val label: String, val onClick: () -> Unit)

/** Small centered menu. The first action has initial focus; picking any action also dismisses. */
@Composable
internal fun ActionDialog(title: String, actions: List<DialogAction>, text: String? = null, onDismiss: () -> Unit) {
  Dialog(onDismissRequest = onDismiss) { ScaledWindow { ActionMenu(title, text, actions, onDismiss) } }
}

@Composable
private fun ActionMenu(title: String, text: String?, actions: List<DialogAction>, onDismiss: () -> Unit) {
  val first = remember { FocusRequester() }
  var armed by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) {
    repeat(5) {
      withFrameNanos {}
      if (first.requestFocus()) return@LaunchedEffect
    }
  }
  Column(
    Modifier.width(320.dp)
      // The long press that opened the dialog is still held; its repeats and release must not click.
      .onPreviewKeyEvent { event ->
        val select = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
        if (select && event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) armed = true
        select && !armed
      }
      .background(AppColors.Surface, RoundedCornerShape(12.dp))
      .padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Text(
      title,
      modifier = Modifier.padding(bottom = 6.dp),
      style = MaterialTheme.typography.titleLarge,
      color = AppColors.Text,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
    if (text != null) {
      Text(
        text,
        modifier = Modifier.padding(bottom = 6.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = AppColors.TextMuted,
      )
    }
    actions.forEachIndexed { index, action ->
      AppButton(
        action.label,
        onClick = {
          onDismiss()
          action.onClick()
        },
        modifier = Modifier.fillMaxWidth().then(if (index == 0) Modifier.focusRequester(first) else Modifier),
      )
    }
  }
}
