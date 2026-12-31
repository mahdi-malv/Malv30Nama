package wtf.mahdi.tv30nama.ui.bootstrap

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import wtf.mahdi.tv30nama.LocalAppContainer
import wtf.mahdi.tv30nama.ui.components.AppButton
import wtf.mahdi.tv30nama.ui.components.LoadingState
import wtf.mahdi.tv30nama.ui.components.ScreenPadding
import wtf.mahdi.tv30nama.ui.theme.AppColors

@Composable
fun BootstrapScreen(onSignedIn: () -> Unit, onNeedsLogin: () -> Unit) {
  val container = LocalAppContainer.current
  val viewModel = viewModel { BootstrapViewModel(container.auth) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val signedIn by rememberUpdatedState(onSignedIn)
  val needsLogin by rememberUpdatedState(onNeedsLogin)
  LaunchedEffect(state) {
    when (state) {
      BootstrapUiState.Ready -> signedIn()
      BootstrapUiState.NeedsLogin -> needsLogin()
      else -> Unit
    }
  }
  when (val current = state) {
    is BootstrapUiState.Failed ->
      ConnectionError(current.message, viewModel::connect, viewModel::continueAsGuest)
    else -> LoadingState()
  }
}

@Composable
private fun ConnectionError(message: String, onRetry: () -> Unit, onGuest: () -> Unit) {
  val retry = remember { FocusRequester() }
  LaunchedEffect(Unit) {
    withFrameNanos {}
    retry.requestFocus()
  }
  Column(
    Modifier.fillMaxSize().padding(ScreenPadding),
    verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text("Couldn't connect", style = MaterialTheme.typography.headlineMedium, color = AppColors.Text)
    Text(
      message,
      modifier = Modifier.width(520.dp),
      style = MaterialTheme.typography.bodyLarge,
      color = AppColors.TextMuted,
      textAlign = TextAlign.Center,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
      AppButton("Try again", onRetry, Modifier.focusRequester(retry), primary = true)
      AppButton("Continue as guest", onGuest)
    }
  }
}
