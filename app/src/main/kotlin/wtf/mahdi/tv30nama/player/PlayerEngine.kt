@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package wtf.mahdi.tv30nama.player

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import okhttp3.OkHttpClient
import wtf.mahdi.tv30nama.domain.BufferProfile
import wtf.mahdi.tv30nama.domain.PlayableSource
import wtf.mahdi.tv30nama.domain.SourceKind

/** Owns the ExoPlayer instance. Main thread only. [maxHeight] limits adaptive streams; 0 allows up to 4K. */
class PlayerEngine(context: Context, httpClient: OkHttpClient, profile: BufferProfile, maxHeight: Int = 0) {
  private val trackSelector =
    DefaultTrackSelector(context).apply {
      val height = if (maxHeight > 0) maxHeight else 2160
      // 16:9, rounded up so that 480p allows a width of 854.
      val width = (height * 16 + 8) / 9
      setParameters(
        buildUponParameters().setMaxVideoSize(width, height).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
      )
    }

  val player: ExoPlayer =
    ExoPlayer.Builder(
        context,
        // ON, not PREFER: HDMI passthrough and platform decoders cost no CPU; FFmpeg covers the rest.
        DefaultRenderersFactory(context)
          .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
          .setEnableDecoderFallback(true),
      )
      .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(httpClient)))
      .setTrackSelector(trackSelector)
      .setLoadControl(loadControl(profile))
      .setAudioAttributes(
        AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
        /* handleAudioFocus = */ true,
      )
      .setHandleAudioBecomingNoisy(true)
      .setWakeMode(C.WAKE_MODE_NETWORK)
      .build()

  val positionMs: Long
    get() = player.currentPosition.coerceAtLeast(0)

  /** 0 while unknown. */
  val durationMs: Long
    get() = player.duration.takeIf { it != C.TIME_UNSET } ?: 0

  /** Does not prepare, so nothing is buffered until [ExoPlayer.prepare]. */
  fun setSource(source: PlayableSource, startMs: Long) {
    // Overrides name tracks of the previous file; the preferred audio language carries over instead.
    editTracks { clearOverrides().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true) }
    val item =
      MediaItem.Builder()
        .setMediaId(source.id)
        .setUri(source.url)
        .apply { if (source.kind == SourceKind.HLS) setMimeType(MimeTypes.APPLICATION_M3U8) }
        .build()
    player.setMediaItem(item, startMs)
  }

  /**
   * Seeks to a keyframe in the direction of travel: quick on large files, and unlike CLOSEST_SYNC it
   * can't snap back to where it started when keyframes are far apart.
   */
  fun seekBy(targetMs: Long) {
    player.setSeekParameters(
      if (targetMs >= positionMs) SeekParameters.NEXT_SYNC else SeekParameters.PREVIOUS_SYNC
    )
    player.seekTo(targetMs)
  }

  fun seekExact(targetMs: Long) {
    player.setSeekParameters(SeekParameters.EXACT)
    player.seekTo(targetMs)
  }

  fun selectTrack(type: Int, key: String) {
    val (groupIndex, trackIndex) = key.split(':').map(String::toInt)
    val group = player.currentTracks.groups.getOrNull(groupIndex)?.takeIf { it.type == type } ?: return
    editTracks {
      setTrackTypeDisabled(type, false)
      setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
      if (type == C.TRACK_TYPE_AUDIO) setPreferredAudioLanguage(group.getTrackFormat(trackIndex).language)
      this
    }
  }

  fun useAutomaticVideo() = editTracks { clearOverridesOfType(C.TRACK_TYPE_VIDEO) }

  fun disableText() = editTracks {
    clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
  }

  fun release() = player.release()

  private fun editTracks(edit: TrackSelectionParameters.Builder.() -> TrackSelectionParameters.Builder) {
    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().edit().build()
  }
}

private fun loadControl(profile: BufferProfile): DefaultLoadControl {
  val builder = DefaultLoadControl.Builder()
  val megabytes =
    when (profile) {
      BufferProfile.LOW_16MB -> 16.also { builder.setBufferDurationsMs(10_000, 25_000, 1_500, 3_000) }
      BufferProfile.BALANCED_32MB -> 32.also { builder.setBufferDurationsMs(15_000, 45_000, 2_000, 4_000) }
      BufferProfile.HIGH_48MB_4K -> 48.also { builder.setBufferDurationsMs(20_000, 60_000, 2_500, 5_000) }
    }
  // Size wins over time: a hard memory ceiling matters more here than a long buffer.
  return builder
    .setTargetBufferBytes(megabytes * 1024 * 1024)
    .setPrioritizeTimeOverSizeThresholds(false)
    .build()
}

fun PlaybackException.playbackMessage(): String {
  val status =
    generateSequence<Throwable>(this) { it.cause }
      .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
      .firstOrNull()
      ?.responseCode
  return when {
    status in listOf(401, 403, 410) -> "The server refused this link (HTTP $status). It may have expired."
    status == 404 -> "This file is no longer on the server."
    status != null -> "The video server answered with an error (HTTP $status)."
    errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
      errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
      "Can't reach the video server. Check the connection."
    errorCode in 3000..3999 -> "This file is damaged or in a format this app can't read."
    errorCode in 4000..4999 -> "This device can't decode this video. Try another source."
    errorCode in 5000..5999 -> "This device can't play this audio. Try another source."
    else -> "Playback failed ($errorCodeName)."
  }
}
