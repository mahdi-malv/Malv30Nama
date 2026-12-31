package wtf.mahdi.tv30nama.domain

import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** All suspend functions are main-safe and throw [AppException] on failure. */
interface CatalogRepository {
  suspend fun home(): HomeFeed
  suspend fun continueWatching(): List<ContinueItem>
  suspend fun dismissContinueWatching(id: String)
  suspend fun menu(): List<MenuEntry>
  suspend fun detail(postId: String): TitleDetail
  suspend fun search(query: String, page: Int = 1): Page<TitleSummary>
  suspend fun filterGroups(): List<FilterGroup>
  /** [filters] maps [FilterGroup.key] to the chosen [FilterOption.value]s. */
  suspend fun advancedSearch(filters: Map<String, List<String>>, page: Int = 1): Page<TitleSummary>
  suspend fun browse(slug: String, page: Int = 1): Page<TitleSummary>
  suspend fun userList(type: UserListType, page: Int = 1): Page<TitleSummary>
  /** Flips membership of the title in the list. */
  suspend fun toggleUserList(type: UserListType, postId: String)
  suspend fun streamServers(): List<StreamServer>
  /**
   * Merged direct + HLS sources, best first. Succeeds when either half succeeds. Kept in memory
   * for the last title so that detail and player share one fetch; [refresh] bypasses that.
   */
  suspend fun playback(postId: String, refresh: Boolean = false): PlaybackCatalog
  /** Best effort; never throws except for cancellation. */
  suspend fun reportProgress(postId: String, source: PlayableSource, positionMs: Long, durationMs: Long)

  // The last answers this account got, from disk. Null when there is none; these never throw or touch
  // the network. Show them at once and call the live counterpart to replace them.
  suspend fun cachedHome(): HomeFeed? = null
  suspend fun cachedContinueWatching(): List<ContinueItem>? = null
  suspend fun cachedMenu(): List<MenuEntry>? = null
  /** Page 1 only. */
  suspend fun cachedBrowse(slug: String): Page<TitleSummary>? = null
  /** Page 1 only. */
  suspend fun cachedUserList(type: UserListType): Page<TitleSummary>? = null
}

interface EpisodeGuideRepository {
  /** Null when the series is unknown or the guide can't be reached; never throws except for cancellation. */
  suspend fun guide(imdbId: String): EpisodeGuide?
}

sealed interface AuthState {
  data object Unknown : AuthState
  data object Guest : AuthState
  data class SignedIn(val user: UserAccount) : AuthState
}

interface AuthRepository {
  val state: StateFlow<AuthState>
  /** Finds an endpoint, then signs in from the stored token, BuildConfig token, or BuildConfig user/pass. */
  suspend fun bootstrap(): AuthState
  suspend fun login(user: String, password: String): AuthState.SignedIn
  suspend fun loginWithToken(token: String): AuthState.SignedIn
  suspend fun startQrLogin(): QrLogin
  /** Null while the code has not been approved yet. */
  suspend fun pollQrLogin(authCode: String): AuthState.SignedIn?
  suspend fun continueAsGuest()
  suspend fun logout()
}

enum class BufferProfile { LOW_16MB, BALANCED_32MB, HIGH_48MB_4K }

enum class SubtitlePosition { TOP, BOTTOM }

data class SubtitleStyle(
  val fontSizeSp: Int = 26,
  val textColor: Long = 0xFFFFFFFF,
  val backgroundOpacity: Float = 0.4f,
  val position: SubtitlePosition = SubtitlePosition.BOTTOM,
)

data class Settings(
  val authToken: String = "",
  /** Set by an explicit sign-out, so that built-in credentials don't sign back in on the next start. */
  val signedOut: Boolean = false,
  val endpointUrl: String = "",
  /**
   * [StreamServer.id], empty for the server's default. Stored only: how the backend applies a choice
   * is unknown, so nothing reads it and Settings doesn't offer it.
   */
  val preferredServer: String = "",
  val bufferProfile: BufferProfile = BufferProfile.BALANCED_32MB,
  /** Highest picture height chosen automatically, such as 1080; 0 for no limit. */
  val maxHeight: Int = 0,
  val subtitleLanguage: String = "fa",
  /** Shown together with [subtitleLanguage]; empty for a single subtitle. */
  val secondSubtitleLanguage: String = "",
  val subtitleStyle: SubtitleStyle = SubtitleStyle(),
  /** Small and at the other end of the screen, so that the two are never mixed up. */
  val secondSubtitleStyle: SubtitleStyle =
    SubtitleStyle(fontSizeSp = 20, backgroundOpacity = 0.7f, position = SubtitlePosition.TOP),
  /** User override of the BuildConfig default. */
  val subDlApiKey: String = "",
  val hideHomeHeader: Boolean = false,
  /** Size of the whole interface; below 1 fits more on the screen. */
  val uiScale: Float = 1f,
)

interface PreferencesStore {
  val settings: Flow<Settings>
  suspend fun current(): Settings
  suspend fun update(transform: (Settings) -> Settings)
  /** 0 when nothing is stored. */
  suspend fun resumePosition(postId: String, season: Int?, episode: Int?): Long
  /** Clears the entry when [positionMs] is 0 or within the last 5% of [durationMs]. */
  suspend fun saveResumePosition(postId: String, season: Int?, episode: Int?, positionMs: Long, durationMs: Long)
}

interface SubtitleRepository {
  /** False when there is no SubDL key; [search] then throws [AppException.Server]. */
  suspend fun isConfigured(): Boolean
  suspend fun search(query: SubtitleQuery): List<OnlineSubtitle>
  /** Downloads, unpacks and normalises to UTF-8. The returned track has a file:// URL. */
  suspend fun download(subtitle: OnlineSubtitle, query: SubtitleQuery): SubtitleTrack
  /** Fetches a 30nama-hosted track through the same UTF-8 normalisation; .srt or .vtt file. */
  suspend fun localCopy(track: SubtitleTrack): File
  suspend fun cacheSizeBytes(): Long
  suspend fun clearCache()
}
