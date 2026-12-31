package wtf.mahdi.tv30nama.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import wtf.mahdi.tv30nama.player.SUBTITLE_OFFSET_STEP_MS
import wtf.mahdi.tv30nama.player.SubtitleSlot
import wtf.mahdi.tv30nama.player.formatOffset
import wtf.mahdi.tv30nama.ui.components.AppButton
import wtf.mahdi.tv30nama.ui.components.ChoiceChip
import wtf.mahdi.tv30nama.ui.theme.AppColors

private val slotNames = listOf(SubtitleSlot.PRIMARY to "First", SubtitleSlot.SECOND to "Second")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubtitleStyleDrawer(state: PlayerUiState, viewModel: PlayerViewModel) {
  val hasSecond = state.secondSubtitle.choice != SubtitleChoice.Off
  var chosenSlot by remember {
    val onlySecond = hasSecond && state.primarySubtitle.choice == SubtitleChoice.Off
    mutableStateOf(if (onlySecond) SubtitleSlot.SECOND else SubtitleSlot.PRIMARY)
  }
  val slot = if (hasSecond) chosenSlot else SubtitleSlot.PRIMARY
  val style = state.style(slot)
  val choice = state.slot(slot).choice
  val adjustable = choice is SubtitleChoice.Sideloaded
  // The focus starts on the topmost control there was when the drawer opened.
  val startsWithSlots = remember { hasSecond }
  val startsAdjustable = remember { adjustable }
  val first = remember { FocusRequester() }
  LaunchedEffect(Unit) { first.requestWhenReady() }

  DrawerTitle("Subtitle style & timing")
  Column(
    Modifier.verticalScroll(rememberScrollState()).padding(start = 12.dp, bottom = 27.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    if (hasSecond) {
      Label("Subtitle to change")
      Choices(slotNames, slot, first.takeIf { startsWithSlots }) { chosenSlot = it }
    }
    Box(Modifier.fillMaxWidth().height(180.dp).background(SampleBackdrop, RoundedCornerShape(8.dp)).padding(8.dp)) {
      SubtitleSample(state.subtitleStyle, state.secondSubtitleStyle.takeIf { hasSecond }, Modifier.fillMaxSize())
    }

    Label("Timing")
    if (adjustable) {
      Text(
        formatOffset(state.slot(slot).offsetMs),
        style = MaterialTheme.typography.titleMedium,
        color = AppColors.Accent,
      )
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AppButton(
          "Earlier",
          { viewModel.changeOffset(slot, -SUBTITLE_OFFSET_STEP_MS) },
          if (startsAdjustable && !startsWithSlots) Modifier.focusRequester(first) else Modifier,
        )
        AppButton("Later", { viewModel.changeOffset(slot, SUBTITLE_OFFSET_STEP_MS) })
        AppButton("Reset", { viewModel.resetOffset(slot) })
      }
    } else {
      Text(
        if (choice == SubtitleChoice.Embedded)
          "Timing can't be changed for subtitles inside the video. Choose a separate file or search SubDL."
        else "Turn on subtitles from a separate file to change their timing.",
        style = MaterialTheme.typography.bodyMedium,
        color = AppColors.TextMuted,
      )
    }

    Label("Position")
    Choices(SubtitleStyleOptions.positions, style.position, first.takeIf { !startsAdjustable && !startsWithSlots }) { value ->
      viewModel.setStyle(slot) { it.copy(position = value) }
    }
    Label("Size")
    Choices(SubtitleStyleOptions.sizes, SubtitleStyleOptions.nearestSize(style)) { value ->
      viewModel.setStyle(slot) { it.copy(fontSizeSp = value) }
    }
    Label("Color")
    Choices(SubtitleStyleOptions.colors, style.textColor) { value ->
      viewModel.setStyle(slot) { it.copy(textColor = value) }
    }
    Label("Background")
    Choices(SubtitleStyleOptions.backgrounds, SubtitleStyleOptions.nearestBackground(style)) { value ->
      viewModel.setStyle(slot) { it.copy(backgroundOpacity = value) }
    }
  }
}

@Composable
private fun Label(text: String) {
  Text(
    text,
    modifier = Modifier.padding(top = 8.dp),
    style = MaterialTheme.typography.labelLarge,
    color = AppColors.TextMuted,
  )
}

/** [requester], when given, goes to the chosen option as it was when the drawer opened. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(
  options: List<Pair<T, String>>,
  selected: T,
  requester: FocusRequester? = null,
  onSelect: (T) -> Unit,
) {
  val initial = remember { selected }
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    options.forEach { option ->
      ChoiceChip(
        option.second,
        selected = option.first == selected,
        onClick = { onSelect(option.first) },
        modifier =
          if (requester != null && option.first == initial) Modifier.focusRequester(requester) else Modifier,
      )
    }
  }
}
