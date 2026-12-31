package wtf.mahdi.tv30nama.ui.bootstrap

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import wtf.mahdi.tv30nama.domain.AuthRepository
import wtf.mahdi.tv30nama.domain.AuthState
import wtf.mahdi.tv30nama.domain.userMessage

sealed interface BootstrapUiState {
  data object Connecting : BootstrapUiState

  data class Failed(val message: String) : BootstrapUiState

  data object Ready : BootstrapUiState

  data object NeedsLogin : BootstrapUiState
}

class BootstrapViewModel(private val auth: AuthRepository) : ViewModel() {
  private val _state = MutableStateFlow<BootstrapUiState>(BootstrapUiState.Connecting)
  val state: StateFlow<BootstrapUiState> = _state.asStateFlow()
  private var job: Job? = null

  init {
    connect()
  }

  fun connect() = run {
    if (auth.bootstrap() is AuthState.SignedIn) BootstrapUiState.Ready else BootstrapUiState.NeedsLogin
  }

  fun continueAsGuest() = run {
    auth.continueAsGuest()
    BootstrapUiState.Ready
  }

  private fun run(block: suspend () -> BootstrapUiState) {
    if (job?.isActive == true) return
    _state.value = BootstrapUiState.Connecting
    job =
      viewModelScope.launch {
        _state.value =
          try {
            block()
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            BootstrapUiState.Failed(e.userMessage())
          }
      }
  }
}
