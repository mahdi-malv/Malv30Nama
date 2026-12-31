package wtf.mahdi.tv30nama.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import wtf.mahdi.tv30nama.domain.AppException
import wtf.mahdi.tv30nama.domain.BufferProfile
import wtf.mahdi.tv30nama.domain.PreferencesStore
import wtf.mahdi.tv30nama.domain.Settings
import wtf.mahdi.tv30nama.domain.SubtitlePosition
import wtf.mahdi.tv30nama.domain.SubtitleStyle

private val Context.settingsStore by
  preferencesDataStore("settings", ReplaceFileCorruptionHandler { emptyPreferences() })

// Apart from the settings, so that saving a position every few seconds doesn't rewrite them.
private val Context.resumeStore by
  preferencesDataStore("resume_positions", ReplaceFileCorruptionHandler { emptyPreferences() })

class AppPreferences(context: Context) : PreferencesStore {
  private val settingsStore: DataStore<Preferences> = context.applicationContext.settingsStore
  private val resumeStore: DataStore<Preferences> = context.applicationContext.resumeStore

  override val settings: Flow<Settings> =
    settingsStore.data.orEmptyOnReadError().map { it.toSettings() }.distinctUntilChanged()

  override suspend fun current(): Settings = settings.first()

  override suspend fun update(transform: (Settings) -> Settings) {
    try {
      settingsStore.edit { it.write(transform(it.toSettings())) }
    } catch (_: IOException) {
      throw AppException.Server("Couldn't save the settings. The device may be out of storage.")
    }
  }

  override suspend fun resumePosition(postId: String, season: Int?, episode: Int?): Long {
    val stored = resumeStore.data.orEmptyOnReadError().first()[RESUME]
    return ResumePositions.decode(stored)[ResumePositions.key(postId, season, episode)] ?: 0L
  }

  override suspend fun saveResumePosition(
    postId: String,
    season: Int?,
    episode: Int?,
    positionMs: Long,
    durationMs: Long,
  ) {
    try {
      resumeStore.edit {
        val key = ResumePositions.key(postId, season, episode)
        val updated = ResumePositions.save(ResumePositions.decode(it[RESUME]), key, positionMs, durationMs)
        it[RESUME] = ResumePositions.encode(updated)
      }
    } catch (_: IOException) {
      // Losing a resume point must not interrupt playback.
    }
  }

  private fun Flow<Preferences>.orEmptyOnReadError(): Flow<Preferences> = catch {
    if (it is IOException) emit(emptyPreferences()) else throw it
  }

  private fun Preferences.toSettings(): Settings {
    val defaults = Settings()
    return Settings(
      authToken = this[AUTH_TOKEN] ?: defaults.authToken,
      signedOut = this[SIGNED_OUT] ?: defaults.signedOut,
      endpointUrl = this[ENDPOINT_URL] ?: defaults.endpointUrl,
      preferredServer = this[PREFERRED_SERVER] ?: defaults.preferredServer,
      bufferProfile = BufferProfile.entries.find { it.name == this[BUFFER_PROFILE] } ?: defaults.bufferProfile,
      maxHeight = this[MAX_HEIGHT] ?: defaults.maxHeight,
      subtitleLanguage = this[SUBTITLE_LANGUAGE] ?: defaults.subtitleLanguage,
      secondSubtitleLanguage = this[SECOND_SUBTITLE_LANGUAGE] ?: defaults.secondSubtitleLanguage,
      subtitleStyle = FIRST_STYLE.read(this, defaults.subtitleStyle),
      secondSubtitleStyle = SECOND_STYLE.read(this, defaults.secondSubtitleStyle),
      subDlApiKey = this[SUBDL_API_KEY] ?: defaults.subDlApiKey,
      hideHomeHeader = this[HIDE_HOME_HEADER] ?: defaults.hideHomeHeader,
      uiScale = this[UI_SCALE] ?: defaults.uiScale,
    )
  }

  private fun MutablePreferences.write(settings: Settings) {
    this[AUTH_TOKEN] = settings.authToken
    this[SIGNED_OUT] = settings.signedOut
    this[ENDPOINT_URL] = settings.endpointUrl
    this[PREFERRED_SERVER] = settings.preferredServer
    this[BUFFER_PROFILE] = settings.bufferProfile.name
    this[MAX_HEIGHT] = settings.maxHeight
    this[SUBTITLE_LANGUAGE] = settings.subtitleLanguage
    this[SECOND_SUBTITLE_LANGUAGE] = settings.secondSubtitleLanguage
    FIRST_STYLE.write(this, settings.subtitleStyle)
    SECOND_STYLE.write(this, settings.secondSubtitleStyle)
    this[SUBDL_API_KEY] = settings.subDlApiKey
    this[HIDE_HOME_HEADER] = settings.hideHomeHeader
    this[UI_SCALE] = settings.uiScale
  }

  private companion object {
    val AUTH_TOKEN = stringPreferencesKey("auth_token")
    val SIGNED_OUT = booleanPreferencesKey("signed_out")
    val ENDPOINT_URL = stringPreferencesKey("endpoint_url")
    val PREFERRED_SERVER = stringPreferencesKey("preferred_server")
    val BUFFER_PROFILE = stringPreferencesKey("buffer_profile")
    val MAX_HEIGHT = intPreferencesKey("max_height")
    val SUBTITLE_LANGUAGE = stringPreferencesKey("subtitle_language")
    val SECOND_SUBTITLE_LANGUAGE = stringPreferencesKey("second_subtitle_language")
    val FIRST_STYLE = SubtitleStyleKeys("subtitle")
    val SECOND_STYLE = SubtitleStyleKeys("second_subtitle")
    val SUBDL_API_KEY = stringPreferencesKey("subdl_api_key")
    val HIDE_HOME_HEADER = booleanPreferencesKey("hide_home_header")
    val UI_SCALE = floatPreferencesKey("ui_scale")
    val RESUME = stringPreferencesKey("positions")
  }
}

internal class SubtitleStyleKeys(prefix: String) {
  private val fontSize = intPreferencesKey("${prefix}_font_size_sp")
  private val textColor = longPreferencesKey("${prefix}_text_color")
  private val background = floatPreferencesKey("${prefix}_background_opacity")
  private val position = stringPreferencesKey("${prefix}_position")

  fun read(from: Preferences, defaults: SubtitleStyle) =
    SubtitleStyle(
      fontSizeSp = from[fontSize] ?: defaults.fontSizeSp,
      textColor = from[textColor] ?: defaults.textColor,
      backgroundOpacity = from[background] ?: defaults.backgroundOpacity,
      position = SubtitlePosition.entries.find { it.name == from[position] } ?: defaults.position,
    )

  fun write(to: MutablePreferences, style: SubtitleStyle) {
    to[fontSize] = style.fontSizeSp
    to[textColor] = style.textColor
    to[background] = style.backgroundOpacity
    to[position] = style.position.name
  }
}
