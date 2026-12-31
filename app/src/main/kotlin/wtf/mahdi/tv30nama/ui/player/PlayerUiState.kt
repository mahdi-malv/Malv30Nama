package wtf.mahdi.tv30nama.ui.player

import wtf.mahdi.tv30nama.domain.EpisodeRef
import wtf.mahdi.tv30nama.domain.OnlineSubtitle
import wtf.mahdi.tv30nama.domain.PlayableSource
import wtf.mahdi.tv30nama.domain.SubtitleStyle
import wtf.mahdi.tv30nama.domain.SubtitleTrack
import wtf.mahdi.tv30nama.player.SubtitleSlot
import wtf.mahdi.tv30nama.player.TrackOption

sealed interface PlayerPhase {
  data object Loading : PlayerPhase
  data object Playing : PlayerPhase
  data class Failed(val message: String, val canTryNext: Boolean) : PlayerPhase
}

sealed interface SubtitleChoice {
  data object Off : SubtitleChoice
  data class Sideloaded(val track: SubtitleTrack) : SubtitleChoice
  /** The selected track is the one marked in [PlayerUiState.embeddedSubtitles]. */
  data object Embedded : SubtitleChoice
}

data class SlotState(
  val choice: SubtitleChoice = SubtitleChoice.Off,
  /** Id of the [SubtitleTrack] on its way, or [ONLINE] while one is looked for. */
  val loadingId: String? = null,
  val offsetMs: Long = 0,
) {
  companion object {
    const val ONLINE = "online"
  }
}

sealed interface SubtitleSearch {
  data object Loading : SubtitleSearch
  data object Unconfigured : SubtitleSearch
  data object Empty : SubtitleSearch
  data class Failed(val message: String) : SubtitleSearch
  data class Results(val items: List<OnlineSubtitle>, val downloadingId: String? = null, val error: String? = null) :
    SubtitleSearch
}

/** Everything except the position, which changes too often and lives in [Progress]. */
data class PlayerUiState(
  val phase: PlayerPhase = PlayerPhase.Loading,
  val title: String = "",
  val sources: List<PlayableSource> = emptyList(),
  val source: PlayableSource? = null,
  val episodes: List<EpisodeRef> = emptyList(),
  val episode: EpisodeRef? = null,
  val nextEpisode: EpisodeRef? = null,
  /** What the viewer asked for; stays true while buffering. */
  val playing: Boolean = false,
  val buffering: Boolean = false,
  val videoTracks: List<TrackOption> = emptyList(),
  val videoAutomatic: Boolean = true,
  val audioTracks: List<TrackOption> = emptyList(),
  val embeddedSubtitles: List<TrackOption> = emptyList(),
  val sideloadedSubtitles: List<SubtitleTrack> = emptyList(),
  val primarySubtitle: SlotState = SlotState(),
  val secondSubtitle: SlotState = SlotState(),
  /** The slot the subtitle drawer works on, search included. */
  val subtitleMenu: SubtitleSlot = SubtitleSlot.PRIMARY,
  /** Two languages that a paired online search would get. */
  val pairLanguages: Pair<String, String> = "fa" to "en",
  val subtitleStyle: SubtitleStyle = SubtitleStyle(),
  val secondSubtitleStyle: SubtitleStyle = SubtitleStyle(),
  val search: SubtitleSearch? = null,
  val notice: String? = null,
) {
  fun slot(slot: SubtitleSlot): SlotState = if (slot == SubtitleSlot.PRIMARY) primarySubtitle else secondSubtitle

  fun style(slot: SubtitleSlot): SubtitleStyle =
    if (slot == SubtitleSlot.PRIMARY) subtitleStyle else secondSubtitleStyle

  fun withSlot(slot: SubtitleSlot, change: (SlotState) -> SlotState): PlayerUiState =
    if (slot == SubtitleSlot.PRIMARY) copy(primarySubtitle = change(primarySubtitle))
    else copy(secondSubtitle = change(secondSubtitle))
}

data class Progress(val positionMs: Long = 0, val durationMs: Long = 0, val bufferedMs: Long = 0)

fun EpisodeRef.label(): String = "S$season · E$episode"

fun PlayableSource.label(): String =
  listOfNotNull(quality, if (hdr) "HDR" else null, codec).filter(String::isNotBlank).joinToString(" · ")
