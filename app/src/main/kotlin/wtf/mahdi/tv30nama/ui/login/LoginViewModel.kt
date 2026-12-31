package wtf.mahdi.tv30nama.ui.login

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import wtf.mahdi.tv30nama.domain.AppException
import wtf.mahdi.tv30nama.domain.AuthRepository
import wtf.mahdi.tv30nama.domain.userMessage

enum class LoginTab { QR, PASSWORD, TOKEN }

sealed interface QrState {
  data object Loading : QrState

  /** [matrix] has one cell per module and includes the quiet zone. */
  data class Ready(
    val authCode: String,
    val url: String,
    val matrix: BitMatrix,
    val createdAtMs: Long,
    val warning: String? = null,
  ) : QrState

  data class Failed(val message: String) : QrState
}

data class LoginUiState(
  val tab: LoginTab = LoginTab.QR,
  val qr: QrState = QrState.Loading,
  val busy: Boolean = false,
  /** Belongs to the current tab. */
  val error: String? = null,
  val done: Boolean = false,
)

class LoginViewModel(private val auth: AuthRepository) : ViewModel() {
  private val _state = MutableStateFlow(LoginUiState())
  val state: StateFlow<LoginUiState> = _state.asStateFlow()
  private var submitJob: Job? = null

  fun selectTab(tab: LoginTab) = _state.update { if (it.tab == tab) it else it.copy(tab = tab, error = null) }

  /** Runs for as long as the QR tab is on screen; the caller cancels it. */
  suspend fun runQrLogin() {
    if (_state.value.qr !is QrState.Ready) loadCode()
    while (true) {
      delay(POLL_INTERVAL_MS)
      val code = _state.value.qr as? QrState.Ready ?: continue
      // The server answers "not approved yet" for expired codes too, so age is the only sign.
      if (SystemClock.elapsedRealtime() - code.createdAtMs > CODE_LIFETIME_MS) {
        replace(code, QrState.Failed("This code is too old."))
        continue
      }
      try {
        if (auth.pollQrLogin(code.authCode) != null) {
          _state.update { it.copy(done = true) }
          return
        }
        replace(code, code.copy(warning = null))
      } catch (e: CancellationException) {
        throw e
      } catch (e: AppException.Network) {
        // The code is still good; a TV on weak Wi-Fi should not lose it.
        replace(code, code.copy(warning = e.userMessage()))
      } catch (e: Exception) {
        replace(code, QrState.Failed(e.userMessage()))
      }
    }
  }

  fun newCode() {
    if (_state.value.qr == QrState.Loading) return
    _state.update { it.copy(qr = QrState.Loading) }
    viewModelScope.launch { loadCode() }
  }

  fun signIn(user: String, password: String) {
    if (user.isBlank() || password.isEmpty()) return fail("Enter your username and password.")
    submit { auth.login(user.trim(), password) }
  }

  fun signInWithToken(token: String) {
    if (token.isBlank()) return fail("Enter your session token.")
    submit { auth.loginWithToken(token.trim()) }
  }

  fun continueAsGuest() = submit { auth.continueAsGuest() }

  private fun fail(message: String) = _state.update { it.copy(error = message) }

  private fun submit(block: suspend () -> Unit) {
    if (submitJob?.isActive == true) return
    _state.update { it.copy(busy = true, error = null) }
    submitJob =
      viewModelScope.launch {
        try {
          block()
          _state.update { it.copy(done = true) }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          _state.update { it.copy(busy = false, error = e.userMessage()) }
        }
      }
  }

  private suspend fun loadCode() {
    _state.update { it.copy(qr = QrState.Loading) }
    val next =
      try {
        val login = auth.startQrLogin()
        QrState.Ready(login.authCode, login.url, encode(login.url), SystemClock.elapsedRealtime())
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        QrState.Failed(e.userMessage())
      }
    _state.update { it.copy(qr = next) }
  }

  /** Drops results that belong to a code which has been replaced meanwhile. */
  private fun replace(old: QrState.Ready, new: QrState) = _state.update {
    if ((it.qr as? QrState.Ready)?.authCode == old.authCode) it.copy(qr = new) else it
  }

  private suspend fun encode(url: String): BitMatrix =
    withContext(Dispatchers.Default) {
      QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 4))
    }

  private companion object {
    const val POLL_INTERVAL_MS = 3_000L
    const val CODE_LIFETIME_MS = 5 * 60_000L
  }
}
