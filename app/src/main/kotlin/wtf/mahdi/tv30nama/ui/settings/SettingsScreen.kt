package wtf.mahdi.tv30nama.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import java.util.Locale
import kotlin.math.abs
import wtf.mahdi.tv30nama.BuildConfig
import wtf.mahdi.tv30nama.LocalAppContainer
import wtf.mahdi.tv30nama.domain.AuthState
import wtf.mahdi.tv30nama.domain.BufferProfile
import wtf.mahdi.tv30nama.domain.SubtitleStyle
import wtf.mahdi.tv30nama.player.SubtitleSlot
import wtf.mahdi.tv30nama.ui.components.AppButton
import wtf.mahdi.tv30nama.ui.components.AppTextField
import wtf.mahdi.tv30nama.ui.components.ChoiceChip
import wtf.mahdi.tv30nama.ui.components.ScreenPadding
import wtf.mahdi.tv30nama.ui.images.clearImageDiskCache
import wtf.mahdi.tv30nama.ui.images.clearImageMemoryCache
import wtf.mahdi.tv30nama.ui.images.imageCacheSize
import wtf.mahdi.tv30nama.ui.player.SampleBackdrop
import wtf.mahdi.tv30nama.ui.player.SubtitleSample
import wtf.mahdi.tv30nama.ui.player.SubtitleStyleOptions
import wtf.mahdi.tv30nama.ui.shell.ActionDialog
import wtf.mahdi.tv30nama.ui.shell.DialogAction
import wtf.mahdi.tv30nama.ui.theme.AppColors

private const val REPO_URL = "github.com/mahdi-malv/Malv30Nama"

private val BufferProfiles =
  listOf(
    BufferProfile.LOW_16MB to "Low, 16 MB",
    BufferProfile.BALANCED_32MB to "Balanced, 32 MB",
    BufferProfile.HIGH_48MB_4K to "4K, 48 MB",
  )
private val MaxHeights = listOf(0 to "Best available", 1080 to "1080p", 720 to "720p", 480 to "480p")
private val Languages = listOf("fa" to "Persian", "en" to "English", "da" to "Danish")
private val UiScales = listOf(0.7f to "70%", 0.8f to "80%", 0.9f to "90%", 1f to "100%", 1.1f to "110%")
private val OffOn = listOf(false to "Off", true to "On")

@Composable
fun SettingsScreen(onSignedOut: () -> Unit) {
  val container = LocalAppContainer.current
  val context = LocalContext.current.applicationContext
  val viewModel = viewModel {
    SettingsViewModel(
      auth = container.auth,
      preferences = container.preferences,
      subtitles = container.subtitles,
      imageCacheSize = { imageCacheSize(context) },
      clearImageCache = {
        clearImageMemoryCache(context)
        clearImageDiskCache(context)
      },
    )
  }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val signedOut by rememberUpdatedState(onSignedOut)
  LaunchedEffect(state.signedOut) { if (state.signedOut) signedOut() }

  Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(ScreenPadding),
    verticalArrangement = Arrangement.spacedBy(22.dp),
  ) {
    Text("Settings", style = MaterialTheme.typography.headlineLarge, color = AppColors.Text)
    state.error?.let { Text(it, color = AppColors.Error) }

    AccountSetting(state, onSignIn = signedOut, onSignOut = viewModel::signOut)
    Setting("Interface size", "Smaller fits more on the screen. Subtitles keep their own size.") {
      val nearest = UiScales.minBy { abs(it.first - state.uiScale) }.first
      Choices(UiScales, nearest, viewModel::setUiScale)
    }
    Setting("Hide home header", "Starts the home screen with your rows instead of the featured title.") {
      Choices(OffOn, state.hideHomeHeader, viewModel::setHideHomeHeader)
    }
    Setting("Preferred resolution", "Play picks this or the closest lower one. You can still choose any source yourself.") {
      Choices(MaxHeights, state.maxHeight, viewModel::setMaxHeight)
    }
    Setting("Playback buffer", "Use a lower value if playback closes or the TV slows down.") {
      Choices(BufferProfiles, state.bufferProfile, viewModel::setBufferProfile)
    }

    Setting("Subtitle language") { Choices(Languages, state.subtitleLanguage, viewModel::setSubtitleLanguage) }
    Setting("Second subtitle", "Shows two languages at once.") {
      Choices(
        listOf("" to "Off") + Languages.filter { it.first != state.subtitleLanguage },
        state.secondSubtitleLanguage,
        viewModel::setSecondSubtitleLanguage,
      )
    }
    val hasSecond = state.secondSubtitleLanguage.isNotEmpty()
    SubtitleStyleSettings(if (hasSecond) "First subtitle" else "Subtitle", state.subtitleStyle) {
      viewModel.setSubtitleStyle(SubtitleSlot.PRIMARY, it)
    }
    // Between the two groups, so that it stays in view while either one changes.
    Setting("Preview") {
      Box(Modifier.fillMaxWidth().height(200.dp).background(SampleBackdrop, RoundedCornerShape(8.dp)).padding(12.dp)) {
        SubtitleSample(state.subtitleStyle, state.secondSubtitleStyle.takeIf { hasSecond }, Modifier.fillMaxSize())
      }
    }
    if (hasSecond) {
      SubtitleStyleSettings("Second subtitle", state.secondSubtitleStyle) {
        viewModel.setSubtitleStyle(SubtitleSlot.SECOND, it)
      }
    }

    Setting("SubDL key", "Needed to search for more subtitles. Get a free key at subdl.com.") {
      SubDlKey(state, viewModel::setSubDlKey)
    }
    Setting("Cache", "Stored pictures and subtitles.") {
      Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        AppButton(if (state.clearingCache) "Clearing…" else "Clear cache", viewModel::clearCache)
        Text(state.cacheBytes?.let(::formatBytes) ?: "Measuring…", color = AppColors.TextMuted)
      }
    }
    AboutSetting()
  }
}

@Composable
private fun Setting(title: String, hint: String? = null, content: @Composable () -> Unit) {
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
    Column(Modifier.width(220.dp).padding(top = 6.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium, color = AppColors.Text)
      if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = AppColors.TextMuted)
    }
    Box(Modifier.weight(1f)) { content() }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
  FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    options.forEach { (value, label) -> ChoiceChip(label, value == selected, { onSelect(value) }) }
  }
}

@Composable
private fun AccountSetting(state: SettingsUiState, onSignIn: () -> Unit, onSignOut: () -> Unit) {
  var confirming by remember { mutableStateOf(false) }
  val account = state.account
  Setting("Account") {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
      if (account is AuthState.SignedIn) {
        AppButton(if (state.signingOut) "Signing out…" else "Sign out", { confirming = true })
        Column {
          Text(account.user.name, style = MaterialTheme.typography.titleMedium, color = AppColors.Text)
          account.user.email?.takeIf { it.isNotBlank() }?.let { Text(it, color = AppColors.TextMuted) }
          Text(
            account.user.expiry?.takeIf { it.isNotBlank() }?.let { "Subscription: $it" } ?: "No subscription date available",
            color = AppColors.TextMuted,
          )
        }
      } else {
        AppButton("Sign in", onSignIn)
        Text(
          if (account is AuthState.Guest) "You are browsing as a guest." else "Account details aren't loaded.",
          color = AppColors.TextMuted,
        )
      }
    }
  }
  if (confirming) {
    ActionDialog(
      title = "Sign out of this TV?",
      actions = listOf(DialogAction("Stay signed in") {}, DialogAction("Sign out", onSignOut)),
      onDismiss = { confirming = false },
    )
  }
}

@Composable
private fun AboutSetting() {
  var showing by remember { mutableStateOf(false) }
  Setting("About") { AppButton("About this app", { showing = true }) }
  if (showing) {
    ActionDialog(
      title = "Malv30Nama ${BuildConfig.VERSION_NAME}",
      text = "Made by Mah-d\n$REPO_URL",
      actions = listOf(DialogAction("Close") {}),
      onDismiss = { showing = false },
    )
  }
}

/** [name] starts the title of every row. */
@Composable
private fun SubtitleStyleSettings(
  name: String,
  style: SubtitleStyle,
  onChange: ((SubtitleStyle) -> SubtitleStyle) -> Unit,
) {
  Setting("$name position") {
    Choices(SubtitleStyleOptions.positions, style.position) { value -> onChange { it.copy(position = value) } }
  }
  Setting("$name size") {
    Choices(SubtitleStyleOptions.sizes, SubtitleStyleOptions.nearestSize(style)) { value ->
      onChange { it.copy(fontSizeSp = value) }
    }
  }
  Setting("$name colour") {
    Choices(SubtitleStyleOptions.colors, style.textColor) { value -> onChange { it.copy(textColor = value) } }
  }
  Setting("$name background") {
    Choices(SubtitleStyleOptions.backgrounds, SubtitleStyleOptions.nearestBackground(style)) { value ->
      onChange { it.copy(backgroundOpacity = value) }
    }
  }
}

@Composable
private fun SubDlKey(state: SettingsUiState, onSave: (String) -> Unit) {
  var editing by remember { mutableStateOf(false) }
  var returnFocus by remember { mutableStateOf(false) }
  var input by remember { mutableStateOf("") }
  val field = remember { FocusRequester() }
  val editButton = remember { FocusRequester() }
  fun close() {
    input = ""
    editing = false
    returnFocus = true
  }
  LaunchedEffect(editing, returnFocus) {
    withFrameNanos {}
    if (editing) {
      field.requestFocus()
    } else if (returnFocus) {
      editButton.requestFocus()
      returnFocus = false
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    if (editing) {
      val save = {
        if (input.isNotBlank()) onSave(input)
        close()
      }
      AppTextField(
        input,
        { input = it },
        "New SubDL key",
        Modifier.width(420.dp).focusRequester(field),
        keyboardOptions =
          KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Done,
          ),
        keyboardActions = KeyboardActions(onDone = { save() }),
      )
      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AppButton("Save key", save, primary = true)
        AppButton("Cancel", { close() })
      }
    } else {
      Text(
        when {
          state.subDlKeyHint != null -> "Your key: ${state.subDlKeyHint}"
          state.subDlConfigured -> "Using the key built into this app."
          else -> "No key. Subtitle search is off."
        },
        color = AppColors.TextMuted,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AppButton(
          if (state.subDlKeyHint == null) "Add key" else "Change key",
          { editing = true },
          Modifier.focusRequester(editButton),
        )
        if (state.subDlKeyHint != null) {
          AppButton("Remove key", {
            onSave("")
            returnFocus = true
          })
        }
      }
    }
  }
}

private fun formatBytes(bytes: Long): String =
  if (bytes < 1024 * 1024) "${bytes / 1024} KB" else String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
