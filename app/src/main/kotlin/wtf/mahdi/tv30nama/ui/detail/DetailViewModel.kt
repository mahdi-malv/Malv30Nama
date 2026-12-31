package wtf.mahdi.tv30nama.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import wtf.mahdi.tv30nama.domain.AuthState
import wtf.mahdi.tv30nama.domain.CatalogRepository
import wtf.mahdi.tv30nama.domain.EpisodeGuide
import wtf.mahdi.tv30nama.domain.EpisodeGuideRepository
import wtf.mahdi.tv30nama.domain.EpisodeRef
import wtf.mahdi.tv30nama.domain.PlayableSource
import wtf.mahdi.tv30nama.domain.PlaybackCatalog
import wtf.mahdi.tv30nama.domain.PlayerArgs
import wtf.mahdi.tv30nama.domain.TitleDetail
import wtf.mahdi.tv30nama.domain.TitleType
import wtf.mahdi.tv30nama.domain.UserListType
import wtf.mahdi.tv30nama.domain.userMessage

sealed interface SourcesState {
  data object Loading : SourcesState
  data class Failed(val message: String) : SourcesState
  data class Ready(val catalog: PlaybackCatalog) : SourcesState
}

enum class PlaybackAccess { ALLOWED, GUEST, NO_PLAN }

data class DetailUiState(
  val detail: TitleDetail? = null,
  /** Only set while [detail] is null. */
  val detailError: String? = null,
  val sources: SourcesState = SourcesState.Loading,
  val episode: EpisodeRef? = null,
  val lists: Set<UserListType> = emptySet(),
  /** Why the last list change did not work. */
  val listMessage: String? = null,
  val access: PlaybackAccess = PlaybackAccess.ALLOWED,
  /** Where this device left off in the selected episode or movie; 0 when nowhere. */
  val localResumeMs: Long = 0,
  /** Null for movies and while unknown. */
  val guide: EpisodeGuide? = null,
) {
  /** Where Play starts. The player prefers this device's position over the server's in the same way. */
  val resumeMs: Long
    get() = if (localResumeMs > 0) localResumeMs else currentSources.firstOrNull()?.resumeMs ?: 0

  val episodes: List<EpisodeRef>
    get() = (sources as? SourcesState.Ready)?.catalog?.episodes.orEmpty()

  /** Sources of the selected episode, or of the movie; best first. */
  val currentSources: List<PlayableSource> =
    (sources as? SourcesState.Ready)?.catalog?.sourcesFor(episode).orEmpty().distinctBy { it.id }

  fun playerArgs(postId: String, source: PlayableSource? = null) =
    PlayerArgs(postId, detail?.summary?.title.orEmpty(), episode?.season, episode?.episode, source?.id)
}

class DetailViewModel(
  private val catalog: CatalogRepository,
  private val auth: StateFlow<AuthState>,
  private val postId: String,
  /** The episode to open at, when it exists. */
  private val wanted: EpisodeRef? = null,
  private val resumePosition: suspend (EpisodeRef?) -> Long = { 0 },
  private val guides: EpisodeGuideRepository? = null,
) : ViewModel() {
  private val local = MutableStateFlow(DetailUiState())
  private val togglesInFlight = mutableSetOf<UserListType>()
  private var resumeJob: Job? = null

  val state: StateFlow<DetailUiState> =
    combine(local, auth) { local, auth -> local.copy(access = auth.playbackAccess()) }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DetailUiState(access = auth.value.playbackAccess()))

  init {
    loadDetail()
    loadSources(refresh = false)
  }

  fun retryDetail() = loadDetail()

  fun retrySources() {
    if (local.value.sources != SourcesState.Loading) loadSources(refresh = true)
  }

  fun selectEpisode(episode: EpisodeRef) {
    if (local.value.episode == episode) return
    local.update { it.copy(episode = episode, localResumeMs = 0) }
    refreshResume()
  }

  /** Called each time the screen appears, because the player moves the position. */
  fun refreshResume() {
    resumeJob?.cancel()
    resumeJob =
      viewModelScope.launch {
        val position = resumePosition(local.value.episode)
        local.update { it.copy(localResumeMs = position) }
      }
  }

  fun selectSeason(season: Int) {
    if (local.value.episode?.season == season) return
    local.value.episodes.firstOrNull { it.season == season }?.let(::selectEpisode)
  }

  /** Changes the button at once and puts it back when the server refuses. */
  fun toggleList(type: UserListType) {
    if (auth.value == AuthState.Guest) {
      local.update { it.copy(listMessage = "Lists need a 30nama account. Open Settings and sign in.") }
      return
    }
    // The server call flips membership, so two overlapping calls would cancel out.
    if (!togglesInFlight.add(type)) return
    local.update { it.copy(lists = it.lists.flip(type), listMessage = null) }
    viewModelScope.launch {
      try {
        catalog.toggleUserList(type, postId)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        local.update { it.copy(lists = it.lists.flip(type), listMessage = "Your list was not changed. ${e.userMessage()}") }
      } finally {
        togglesInFlight -= type
      }
    }
  }

  private fun loadDetail() {
    local.update { it.copy(detailError = null) }
    viewModelScope.launch {
      try {
        val detail = catalog.detail(postId)
        local.update { it.copy(detail = detail, lists = detail.lists) }
        loadGuide(detail)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        local.update { it.copy(detailError = e.userMessage()) }
      }
    }
  }

  private suspend fun loadGuide(detail: TitleDetail) {
    if (detail.summary.type != TitleType.SERIES) return
    val guide = guides?.guide(detail.imdbId ?: detail.summary.imdbId ?: return) ?: return
    local.update { it.copy(guide = guide) }
  }

  private fun loadSources(refresh: Boolean) {
    local.update { it.copy(sources = SourcesState.Loading) }
    viewModelScope.launch {
      try {
        val playback = catalog.playback(postId, refresh)
        local.update {
          it.copy(
            sources = SourcesState.Ready(playback),
            episode = (it.episode ?: wanted)?.takeIf(playback.episodes::contains) ?: playback.startEpisode(),
          )
        }
        refreshResume()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        local.update { it.copy(sources = SourcesState.Failed(e.userMessage())) }
      }
    }
  }
}

/** "25 min" from the guide, "~24 min" from the title's usual runtime, or null. */
internal fun DetailUiState.durationOf(episode: EpisodeRef): String? =
  guide?.runtimeMinutes?.get(episode)?.let { "$it min" }
    ?: detail?.runtime?.let(USUAL_RUNTIME::matchEntire)?.let { "~${it.groupValues[1]} min" }

private val USUAL_RUNTIME = Regex("""(\d+) min""")

/** The furthest episode the user has started, otherwise the first one. */
private fun PlaybackCatalog.startEpisode(): EpisodeRef? {
  val started = sources.filter { it.resumeMs > 0 }.mapTo(HashSet()) { it.season to it.episode }
  return episodes.lastOrNull { (it.season to it.episode) in started } ?: episodes.firstOrNull()
}

private fun Set<UserListType>.flip(type: UserListType) = if (type in this) this - type else this + type

private fun AuthState.playbackAccess(): PlaybackAccess =
  when (this) {
    AuthState.Unknown -> PlaybackAccess.ALLOWED
    AuthState.Guest -> PlaybackAccess.GUEST
    is AuthState.SignedIn -> if (user.canStream || user.canDownload) PlaybackAccess.ALLOWED else PlaybackAccess.NO_PLAN
  }
