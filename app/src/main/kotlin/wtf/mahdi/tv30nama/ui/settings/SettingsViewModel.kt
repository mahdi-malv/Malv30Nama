package wtf.mahdi.tv30nama.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import wtf.mahdi.tv30nama.domain.AuthRepository
import wtf.mahdi.tv30nama.domain.AuthState
import wtf.mahdi.tv30nama.domain.BufferProfile
import wtf.mahdi.tv30nama.domain.PreferencesStore
import wtf.mahdi.tv30nama.domain.Settings
import wtf.mahdi.tv30nama.domain.SubtitleRepository
import wtf.mahdi.tv30nama.domain.SubtitleStyle
import wtf.mahdi.tv30nama.domain.userMessage
import wtf.mahdi.tv30nama.player.SubtitleSlot
import wtf.mahdi.tv30nama.ui.player.withSubtitleStyle

data class SettingsUiState(
  val account: AuthState = AuthState.Unknown,
  val bufferProfile: BufferProfile = BufferProfile.BALANCED_32MB,
  /** 0 for no limit. */
  val maxHeight: Int = 0,
  val subtitleLanguage: String = "fa",
  val secondSubtitleLanguage: String = "",
  val hideHomeHeader: Boolean = false,
  val uiScale: Float = 1f,
  val subtitleStyle: SubtitleStyle = SubtitleStyle(),
  val secondSubtitleStyle: SubtitleStyle = SubtitleStyle(),
  /** Never the key itself. */
  val subDlKeyHint: String? = null,
  val subDlConfigured: Boolean = false,
  /** Null while unknown. */
  val cacheBytes: Long? = null,
  val clearingCache: Boolean = false,
  val signingOut: Boolean = false,
  val signedOut: Boolean = false,
  val error: String? = null,
)

class SettingsViewModel(
  private val auth: AuthRepository,
  private val preferences: PreferencesStore,
  private val subtitles: SubtitleRepository,
  private val imageCacheSize: suspend () -> Long,
  private val clearImageCache: suspend () -> Unit,
) : ViewModel() {
  private val _state = MutableStateFlow(SettingsUiState())
  val state: StateFlow<SettingsUiState> = _state.asStateFlow()

  init {
    viewModelScope.launch { auth.state.collect { account -> _state.update { it.copy(account = account) } } }
    launchReporting {
      preferences.settings.collect { settings ->
        val configured = subtitles.isConfigured()
        _state.update { it.with(settings).copy(subDlConfigured = configured) }
      }
    }
    launchReporting { measureCache() }
  }

  fun setBufferProfile(value: BufferProfile) = save { it.copy(bufferProfile = value) }

  fun setMaxHeight(value: Int) = save { it.copy(maxHeight = value) }

  /** The two languages always differ, so choosing the second one as the first turns the second off. */
  fun setSubtitleLanguage(value: String) = save {
    it.copy(
      subtitleLanguage = value,
      secondSubtitleLanguage = it.secondSubtitleLanguage.takeIf { second -> second != value }.orEmpty(),
    )
  }

  /** Empty shows one subtitle only. */
  fun setSecondSubtitleLanguage(value: String) = save { it.copy(secondSubtitleLanguage = value) }

  fun setHideHomeHeader(value: Boolean) = save { it.copy(hideHomeHeader = value) }

  fun setUiScale(value: Float) = save { it.copy(uiScale = value) }

  fun setSubtitleStyle(slot: SubtitleSlot, change: (SubtitleStyle) -> SubtitleStyle) =
    save { it.withSubtitleStyle(slot, change) }

  fun setSubDlKey(value: String) = save { it.copy(subDlApiKey = value.trim()) }

  fun clearCache() {
    if (_state.value.clearingCache) return
    _state.update { it.copy(clearingCache = true, error = null) }
    launchReporting {
      try {
        subtitles.clearCache()
        clearImageCache()
        measureCache()
      } finally {
        _state.update { it.copy(clearingCache = false) }
      }
    }
  }

  fun signOut() {
    if (_state.value.signingOut) return
    _state.update { it.copy(signingOut = true, error = null) }
    launchReporting {
      try {
        auth.logout()
        _state.update { it.copy(signedOut = true) }
      } finally {
        _state.update { it.copy(signingOut = false) }
      }
    }
  }

  private suspend fun measureCache() {
    val bytes = subtitles.cacheSizeBytes() + imageCacheSize()
    _state.update { it.copy(cacheBytes = bytes) }
  }

  private fun save(transform: (Settings) -> Settings) = launchReporting { preferences.update(transform) }

  private fun launchReporting(block: suspend () -> Unit) {
    viewModelScope.launch {
      try {
        block()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _state.update { it.copy(error = e.userMessage()) }
      }
    }
  }
}

private fun SettingsUiState.with(settings: Settings) =
  copy(
    bufferProfile = settings.bufferProfile,
    maxHeight = settings.maxHeight,
    subtitleLanguage = settings.subtitleLanguage,
    secondSubtitleLanguage = settings.secondSubtitleLanguage,
    hideHomeHeader = settings.hideHomeHeader,
    uiScale = settings.uiScale,
    subtitleStyle = settings.subtitleStyle,
    secondSubtitleStyle = settings.secondSubtitleStyle,
    subDlKeyHint = settings.subDlApiKey.takeIf { it.isNotEmpty() }?.let(::maskKey),
  )

/** The last four characters are enough to recognise a key; short keys show nothing. */
internal fun maskKey(key: String): String = "••••••" + if (key.length >= 12) key.takeLast(4) else ""
