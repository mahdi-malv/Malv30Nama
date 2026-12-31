package wtf.mahdi.tv30nama.ui.login

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.google.zxing.common.BitMatrix
import wtf.mahdi.tv30nama.LocalAppContainer
import wtf.mahdi.tv30nama.ui.components.AppButton
import wtf.mahdi.tv30nama.ui.components.AppTextField
import wtf.mahdi.tv30nama.ui.components.ChoiceChip
import wtf.mahdi.tv30nama.ui.components.ScreenPadding
import wtf.mahdi.tv30nama.ui.components.Spinner
import wtf.mahdi.tv30nama.ui.theme.AppColors

private val QrSize = 232.dp

@Composable
fun LoginScreen(onDone: () -> Unit) {
  val container = LocalAppContainer.current
  val viewModel = viewModel { LoginViewModel(container.auth) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val done by rememberUpdatedState(onDone)
  LaunchedEffect(state.done) { if (state.done) done() }

  val firstTab = remember { FocusRequester() }
  LaunchedEffect(Unit) {
    withFrameNanos {}
    firstTab.requestFocus()
  }

  Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(ScreenPadding),
    verticalArrangement = Arrangement.spacedBy(20.dp),
  ) {
    Text("Sign in to 30nama", style = MaterialTheme.typography.headlineLarge, color = AppColors.Text)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      ChoiceChip(
        "QR code",
        state.tab == LoginTab.QR,
        { viewModel.selectTab(LoginTab.QR) },
        Modifier.focusRequester(firstTab),
      )
      ChoiceChip("Username and password", state.tab == LoginTab.PASSWORD, { viewModel.selectTab(LoginTab.PASSWORD) })
      ChoiceChip("Session token", state.tab == LoginTab.TOKEN, { viewModel.selectTab(LoginTab.TOKEN) })
      AppButton("Continue as guest", viewModel::continueAsGuest)
    }
    when (state.tab) {
      LoginTab.QR -> QrLogin(state, viewModel)
      LoginTab.PASSWORD -> PasswordLogin(state, viewModel::signIn)
      LoginTab.TOKEN -> TokenLogin(state, viewModel::signInWithToken)
    }
  }
}

@Composable
private fun QrLogin(state: LoginUiState, viewModel: LoginViewModel) {
  val lifecycleOwner = LocalLifecycleOwner.current
  LaunchedEffect(viewModel, lifecycleOwner) {
    lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.runQrLogin() }
  }
  val qr = state.qr
  Row(horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(
      Modifier.size(QrSize).background(if (qr is QrState.Ready) Color.White else AppColors.Surface),
      contentAlignment = Alignment.Center,
    ) {
      when (qr) {
        is QrState.Ready -> QrCode(qr.matrix)
        QrState.Loading -> Spinner()
        is QrState.Failed -> Text("No code", color = AppColors.TextMuted)
      }
    }
    Column(Modifier.width(440.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
      Text(
        "Scan the code with your phone and approve the sign-in. This screen continues by itself.",
        style = MaterialTheme.typography.bodyLarge,
        color = AppColors.Text,
      )
      if (qr is QrState.Ready) {
        Text("Or open this address in a browser:", color = AppColors.TextMuted)
        Text(qr.url, style = MaterialTheme.typography.bodyMedium, color = AppColors.Accent)
        qr.warning?.let { ErrorText(it) }
      }
      if (qr is QrState.Failed) ErrorText("${qr.message} Select \"New code\" to try again.")
      ErrorText(state.error)
      AppButton("New code", viewModel::newCode)
    }
  }
}

@Composable
private fun QrCode(matrix: BitMatrix) {
  Spacer(
    Modifier.fillMaxSize().semantics { contentDescription = "Sign-in QR code" }.drawBehind {
      // Whole-pixel modules keep the edges sharp for phone cameras.
      val cell = (size.minDimension / matrix.width).toInt().coerceAtLeast(1).toFloat()
      val origin = ((size.minDimension - cell * matrix.width) / 2).toInt().toFloat()
      for (y in 0 until matrix.height) {
        var x = 0
        while (x < matrix.width) {
          val start = x
          while (x < matrix.width && matrix.get(x, y)) x++
          if (x > start) {
            drawRect(Color.Black, Offset(origin + start * cell, origin + y * cell), Size((x - start) * cell, cell))
          } else {
            x++
          }
        }
      }
    }
  )
}

@Composable
private fun PasswordLogin(state: LoginUiState, onSubmit: (String, String) -> Unit) {
  // Plain remember: a password must not end up in saved instance state.
  var user by remember { mutableStateOf("") }
  var password by remember { mutableStateOf("") }
  val passwordField = remember { FocusRequester() }
  Column(Modifier.width(420.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    AppTextField(
      user,
      { user = it },
      "Username or email",
      Modifier.fillMaxWidth(),
      keyboardOptions =
        KeyboardOptions(
          capitalization = KeyboardCapitalization.None,
          autoCorrectEnabled = false,
          keyboardType = KeyboardType.Email,
          imeAction = ImeAction.Next,
        ),
      keyboardActions = KeyboardActions(onNext = { passwordField.requestFocus() }),
    )
    AppTextField(
      password,
      { password = it },
      "Password",
      Modifier.fillMaxWidth().focusRequester(passwordField),
      visualTransformation = PasswordVisualTransformation(),
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
      keyboardActions = KeyboardActions(onDone = { onSubmit(user, password) }),
    )
    ErrorText(state.error)
    AppButton(if (state.busy) "Signing in…" else "Sign in", { onSubmit(user, password) }, primary = true)
  }
}

@Composable
private fun TokenLogin(state: LoginUiState, onSubmit: (String) -> Unit) {
  var token by remember { mutableStateOf("") }
  Column(Modifier.width(560.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Text(
      "Paste the session token (c-token) from a browser where you are already signed in.",
      color = AppColors.TextMuted,
    )
    AppTextField(
      token,
      { token = it },
      "Session token",
      Modifier.fillMaxWidth(),
      keyboardOptions =
        KeyboardOptions(
          capitalization = KeyboardCapitalization.None,
          autoCorrectEnabled = false,
          imeAction = ImeAction.Done,
        ),
      keyboardActions = KeyboardActions(onDone = { onSubmit(token) }),
    )
    ErrorText(state.error)
    AppButton(if (state.busy) "Signing in…" else "Sign in", { onSubmit(token) }, primary = true)
  }
}

@Composable
private fun ErrorText(message: String?) {
  if (message != null) Text(message, style = MaterialTheme.typography.bodyMedium, color = AppColors.Error)
}
