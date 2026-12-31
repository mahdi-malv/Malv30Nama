@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package wtf.mahdi.tv30nama.ui.player

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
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
import wtf.mahdi.tv30nama.AppContainer
import wtf.mahdi.tv30nama.domain.AppException
import wtf.mahdi.tv30nama.domain.EpisodeRef
import wtf.mahdi.tv30nama.domain.OnlineSubtitle
import wtf.mahdi.tv30nama.domain.PlayableSource
import wtf.mahdi.tv30nama.domain.PlaybackCatalog
import wtf.mahdi.tv30nama.domain.PlayerArgs
import wtf.mahdi.tv30nama.domain.SubtitleQuery
import wtf.mahdi.tv30nama.domain.SourceKind
import wtf.mahdi.tv30nama.domain.SubtitleStyle
import wtf.mahdi.tv30nama.domain.SubtitleTrack
import wtf.mahdi.tv30nama.domain.TitleType
import wtf.mahdi.tv30nama.domain.userMessage
import wtf.mahdi.tv30nama.player.PlayerEngine
import wtf.mahdi.tv30nama.player.PlayerPill
import wtf.mahdi.tv30nama.player.ProgressSaver
import wtf.mahdi.tv30nama.player.SUBTITLE_OFFSET_MAX_MS
import wtf.mahdi.tv30nama.player.SeekAccumulator
import wtf.mahdi.tv30nama.player.SubtitleController
import wtf.mahdi.tv30nama.player.SubtitleFrame
import wtf.mahdi.tv30nama.player.SubtitlePick
import wtf.mahdi.tv30nama.player.SubtitleSlot
import wtf.mahdi.tv30nama.player.SubtitleTimeline
import wtf.mahdi.tv30nama.player.closestSource
import wtf.mahdi.tv30nama.player.episodeAfter
import wtf.mahdi.tv30nama.player.episodeBefore
import wtf.mahdi.tv30nama.player.initialEpisode
import wtf.mahdi.tv30nama.player.languageName
import wtf.mahdi.tv30nama.player.matchesLanguage
import wtf.mahdi.tv30nama.player.nextUntried
import wtf.mahdi.tv30nama.player.options
import wtf.mahdi.tv30nama.player.other
import wtf.mahdi.tv30nama.player.pickReleases
import wtf.mahdi.tv30nama.player.pillAt
import wtf.mahdi.tv30nama.player.planSubtitles
import wtf.mahdi.tv30nama.player.playbackMessage
import wtf.mahdi.tv30nama.player.releaseHints
import wtf.mahdi.tv30nama.ui.images.clearImageMemoryCache

class PlayerViewModel(
  private val container: AppContainer,
  private val appContext: Context,
  private val args: PlayerArgs,
) : ViewModel() {
  private val preferences = container.preferences
  private val saver = ProgressSaver(args.postId, preferences, container.catalog)

  private val _state = MutableStateFlow(PlayerUiState(title = args.title))
  val state: StateFlow<PlayerUiState> = _state.asStateFlow()

  private val _progress = MutableStateFlow(Progress())
  val progress: StateFlow<Progress> = _progress.asStateFlow()

  private val _pendingSeek = MutableStateFlow<Long?>(null)
  /** Where a seek in progress will land; null when none is. */
  val pendingSeek: StateFlow<Long?> = _pendingSeek.asStateFlow()

  private val _pill = MutableStateFlow<PlayerPill?>(null)
  val pill: StateFlow<PlayerPill?> = _pill.asStateFlow()

  private val _player = MutableStateFlow<Player?>(null)
  val player: StateFlow<Player?> = _player.asStateFlow()

  private val _exit = MutableStateFlow(false)
  /** Turns true when the video ended and nothing follows it. */
  val exit: StateFlow<Boolean> = _exit.asStateFlow()

  private val subtitles =
    SubtitleController(
      scope = viewModelScope,
      repository = container.subtitles,
      positionMs = { engine?.positionMs ?: 0 },
      isPlaying = { engine?.player?.isPlaying == true },
    )
  val subtitleFrame: StateFlow<SubtitleFrame> = subtitles.frame

  private var engine: PlayerEngine? = null
  private var catalog: PlaybackCatalog? = null
  private val failedSources = mutableSetOf<String>()
  /** From the settings; 0 for no limit. */
  private var maxHeight = 0
  /** The viewer picked the current quality by hand, which outranks [maxHeight] in later episodes too. */
  private var sourceChosen = false
  private val seek = SeekAccumulator()

  /** Language per slot: from the settings, then whatever the viewer picks in this session. None means off. */
  private val wantedLanguages = mutableMapOf<SubtitleSlot, String>()
  /** Slots that automatic selection has yet to fill. */
  private val unresolved = mutableSetOf<SubtitleSlot>()
  private val brokenFiles = mutableSetOf<String>()
  private var tracksKnown = false
  private var onlineSlots = emptySet<SubtitleSlot>()
  /** The last SubDL answer, reused while the episode stays the same. */
  private var online: OnlineResults? = null

  private var foreground = true
  /** The player was stopped to free its buffers while the app is in the background. */
  private var suspended = false
  private var finished = false

  private var loadJob: Job? = null
  private var seekJob: Job? = null
  private val slotJobs = mutableMapOf<SubtitleSlot, Job>()
  private var onlineJob: Job? = null
  private var searchJob: Job? = null
  private var noticeJob: Job? = null

  // Loading

  private fun load(refresh: Boolean = false) {
    launchLoad {
      val settings = preferences.current()
      maxHeight = settings.maxHeight
      val loaded = container.catalog.playback(args.postId, refresh)
      catalog = loaded
      if (loaded.sources.isEmpty()) return@launchLoad fail("There is nothing to play for this title yet.")
      if (engine == null) {
        val first = settings.subtitleLanguage
        val second = settings.secondSubtitleLanguage
        if (first.isNotBlank()) wantedLanguages[SubtitleSlot.PRIMARY] = first
        if (second.isNotBlank() && second != first) wantedLanguages[SubtitleSlot.SECOND] = second
        updatePairLanguages()
        clearImageMemoryCache(appContext)
        val created = PlayerEngine(appContext, container.mediaHttpClient, settings.bufferProfile, maxHeight)
        created.player.addListener(listener)
        engine = created
        _player.value = created.player
        startTicker()
      }
      val episode = _state.value.episode ?: loaded.initialEpisode(args)
      openEpisode(loaded, episode, preferredId = args.sourceId, previous = null)
    }
  }

  private fun launchLoad(block: suspend () -> Unit) {
    loadJob?.cancel()
    _state.update { it.copy(phase = PlayerPhase.Loading) }
    loadJob = viewModelScope.launch {
      try {
        block()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        fail(e.userMessage())
      }
    }
  }

  private suspend fun openEpisode(
    catalog: PlaybackCatalog,
    episode: EpisodeRef?,
    preferredId: String?,
    previous: PlayableSource?,
  ) {
    val sources = catalog.sourcesFor(episode)
    _state.update {
      it.copy(
        episodes = catalog.episodes,
        episode = episode,
        nextEpisode = catalog.episodeAfter(episode),
        sources = sources,
        source = null,
        search = null,
      )
    }
    failedSources.clear()
    val preferred = sources.firstOrNull { it.id == preferredId }
    if (preferred != null) sourceChosen = true
    val limit = if (sourceChosen && previous != null && previous.height > maxHeight) 0 else maxHeight
    val source = preferred ?: closestSource(previous, sources, limit)
    if (source == null) return fail("There is no source for this episode yet.")
    val local = preferences.resumePosition(args.postId, source.season, source.episode)
    start(source, if (local > 0) local else source.resumeMs, keepSubtitle = false)
  }

  private fun start(source: PlayableSource, positionMs: Long, keepSubtitle: Boolean, play: Boolean = true) {
    val engine = engine ?: return
    dropPendingSeek()
    // Only a downloaded file belongs to the title rather than to one source.
    val kept =
      SubtitleSlot.entries.filter { slot ->
        keepSubtitle && (_state.value.slot(slot).choice as? SubtitleChoice.Sideloaded)?.track?.isDownloaded() == true
      }
    val downloaded = if (keepSubtitle) _state.value.sideloadedSubtitles.filter { it.isDownloaded() } else emptyList()
    cancelSubtitleJobs()
    engine.setSource(source, positionMs)
    _state.update {
      it.copy(
        phase = PlayerPhase.Playing,
        source = source,
        videoTracks = emptyList(),
        videoAutomatic = true,
        audioTracks = emptyList(),
        embeddedSubtitles = emptyList(),
        sideloadedSubtitles = source.subtitles + downloaded,
      )
    }
    _pill.value = null
    _progress.value = Progress(positionMs = positionMs)
    selectAutomaticSubtitles(source, SubtitleSlot.entries - kept.toSet())
    if (foreground) {
      suspended = false
      engine.player.playWhenReady = play
      engine.player.prepare()
    } else {
      suspended = true
      engine.player.playWhenReady = false
    }
  }

  private fun fail(message: String) {
    val current = _state.value
    val next = nextUntried(current.source, current.sources, failedSources)
    _state.update { it.copy(phase = PlayerPhase.Failed(message, canTryNext = current.source != null && next != null)) }
  }

  private fun failSource(message: String) {
    dropPendingSeek()
    _state.value.source?.let { failedSources += it.id }
    engine?.player?.stop()
    fail(message)
  }

  /** Asks the server again first, because links expire. */
  fun retry() {
    val failed = _state.value.source ?: return load(refresh = true)
    val position = resumeTarget()
    launchLoad {
      val fresh =
        try {
          container.catalog.playback(args.postId, refresh = true).also { catalog = it }
        } catch (_: AppException) {
          null
        }
      val sources = fresh?.sourcesFor(_state.value.episode).orEmpty().ifEmpty { _state.value.sources }
      _state.update { it.copy(sources = sources) }
      val source = sources.firstOrNull { it.id == failed.id } ?: failed
      failedSources -= source.id
      start(source, position, keepSubtitle = true)
    }
  }

  fun tryNextSource() {
    val current = _state.value
    nextUntried(current.source, current.sources, failedSources)?.let {
      sourceChosen = false
      changeSource(it)
    }
  }

  fun switchSource(source: PlayableSource) {
    sourceChosen = true
    changeSource(source)
  }

  private fun changeSource(source: PlayableSource) {
    if (source.id == _state.value.source?.id && _state.value.phase == PlayerPhase.Playing) return
    val position = resumeTarget()
    val play = _state.value.phase != PlayerPhase.Playing || _state.value.playing
    loadJob?.cancel()
    save()
    failedSources -= source.id
    start(source, position, keepSubtitle = true, play = play)
  }

  fun playEpisode(episode: EpisodeRef) {
    val catalog = catalog ?: return
    if (episode == _state.value.episode) return
    val previous = _state.value.source
    save()
    searchJob?.cancel()
    cancelSubtitleJobs()
    dropPendingSeek()
    engine?.player?.stop()
    _pill.value = null
    launchLoad { openEpisode(catalog, episode, preferredId = null, previous = previous) }
  }

  fun playNextEpisode() {
    _state.value.nextEpisode?.let(::playEpisode)
  }

  fun playPreviousEpisode() {
    catalog?.episodeBefore(_state.value.episode)?.let(::playEpisode)
  }

  // Transport

  fun togglePlay() = setPlaying(!_state.value.playing)

  fun setPlaying(play: Boolean) {
    if (_state.value.phase == PlayerPhase.Playing) engine?.player?.playWhenReady = play
  }

  /** One key event; the seek itself happens once the keys go quiet. */
  fun seekKey(forward: Boolean, repeat: Boolean) {
    val engine = engine ?: return
    if (_state.value.phase != PlayerPhase.Playing || engine.durationMs <= 0) return
    if (!engine.player.isCurrentMediaItemSeekable) {
      if (!repeat) showNotice("This source can't be rewound or skipped.")
      return
    }
    _pendingSeek.value =
      seek.press(forward, repeat, SystemClock.uptimeMillis(), engine.positionMs, engine.durationMs)
    seekJob?.cancel()
    seekJob = viewModelScope.launch {
      delay(SEEK_COMMIT_MS)
      seek.take()?.let(engine::seekBy)
      updateProgress()
      _pendingSeek.value = null
    }
  }

  fun activatePill() {
    when (val pill = _pill.value) {
      is PlayerPill.Skip -> {
        dropPendingSeek()
        engine?.let { it.seekExact(if (it.durationMs > 0) minOf(pill.endMs, it.durationMs) else pill.endMs) }
        updateProgress()
      }
      is PlayerPill.NextEpisode -> playEpisode(pill.episode)
      null -> Unit
    }
  }

  private fun dropPendingSeek() {
    seekJob?.cancel()
    seek.take()
    _pendingSeek.value = null
  }

  private fun resumeTarget(): Long = seek.target ?: engine?.positionMs ?: 0

  // Tracks

  fun selectAudio(track: String) = engine?.selectTrack(C.TRACK_TYPE_AUDIO, track) ?: Unit

  /** Null returns to automatic quality. */
  fun selectVideo(track: String?) {
    val engine = engine ?: return
    if (track == null) engine.useAutomaticVideo() else engine.selectTrack(C.TRACK_TYPE_VIDEO, track)
    _state.update { it.copy(videoAutomatic = track == null) }
  }

  // Subtitles

  /** Points the subtitle drawer at a slot. */
  fun openSubtitleMenu(slot: SubtitleSlot) = _state.update { it.copy(subtitleMenu = slot) }

  fun subtitlesOff(slot: SubtitleSlot) {
    choose(slot, language = null)
    clearSlot(slot)
  }

  fun selectEmbedded(slot: SubtitleSlot, key: String) {
    choose(slot, _state.value.embeddedSubtitles.firstOrNull { it.key == key }?.language)
    if (_state.value.slot(slot.other).choice == SubtitleChoice.Embedded) {
      wantedLanguages.remove(slot.other)
      clearSlot(slot.other)
      updatePairLanguages()
      showNotice("Only one subtitle inside the video can show at a time.")
    }
    showEmbedded(slot, key)
  }

  fun selectSideloaded(slot: SubtitleSlot, track: SubtitleTrack) {
    choose(slot, track.language)
    loadSideloaded(slot, track, onFailure = { showNotice("Couldn't load the subtitles. ${it.userMessage()}") })
  }

  /** The viewer decides about [slot], so automatic selection leaves it alone from here on. */
  private fun choose(slot: SubtitleSlot, language: String?) {
    unresolved -= slot
    if (language == null) wantedLanguages.remove(slot) else wantedLanguages[slot] = language
    // The same language twice is of no use; the new first subtitle takes over from the second.
    val second = wantedLanguages[SubtitleSlot.SECOND]
    if (slot == SubtitleSlot.PRIMARY && language != null && second != null && matchesLanguage(second, null, language)) {
      wantedLanguages.remove(SubtitleSlot.SECOND)
      unresolved -= SubtitleSlot.SECOND
      clearSlot(SubtitleSlot.SECOND)
    }
    updatePairLanguages()
  }

  private fun updatePairLanguages() {
    val first = wantedLanguages[SubtitleSlot.PRIMARY] ?: "fa"
    val second =
      wantedLanguages[SubtitleSlot.SECOND]?.takeIf { !matchesLanguage(it, null, first) }
        ?: if (matchesLanguage(first, null, "en")) "fa" else "en"
    _state.update { it.copy(pairLanguages = first to second) }
  }

  fun changeOffset(slot: SubtitleSlot, deltaMs: Long) {
    val current = _state.value.slot(slot)
    if (current.choice !is SubtitleChoice.Sideloaded) return
    setOffset(slot, (current.offsetMs + deltaMs).coerceIn(-SUBTITLE_OFFSET_MAX_MS, SUBTITLE_OFFSET_MAX_MS))
  }

  fun resetOffset(slot: SubtitleSlot) = setOffset(slot, 0)

  fun setStyle(slot: SubtitleSlot, transform: (SubtitleStyle) -> SubtitleStyle) {
    viewModelScope.launch {
      preferences.update { it.withSubtitleStyle(slot, transform) }
    }
  }

  private fun setOffset(slot: SubtitleSlot, ms: Long) {
    subtitles.setOffset(slot, ms)
    updateSlot(slot) { it.copy(offsetMs = ms) }
  }

  private fun updateSlot(slot: SubtitleSlot, change: (SlotState) -> SlotState) =
    _state.update { it.withSlot(slot, change) }

  /** Leaves what is on screen alone. */
  private fun cancelSubtitleJobs() {
    slotJobs.values.forEach { it.cancel() }
    slotJobs.clear()
    onlineJob?.cancel()
    onlineSlots = emptySet()
    unresolved.clear()
    brokenFiles.clear()
    tracksKnown = false
    SubtitleSlot.entries.forEach { slot -> updateSlot(slot) { it.copy(loadingId = null) } }
  }

  private fun selectAutomaticSubtitles(source: PlayableSource, slots: List<SubtitleSlot>) {
    slots.forEach(::clearSlot)
    val first = wantedLanguages[SubtitleSlot.PRIMARY]
    val second = wantedLanguages[SubtitleSlot.SECOND]
    val repeated = first != null && second != null && matchesLanguage(second, null, first)
    unresolved += slots.filter { it in wantedLanguages && !(repeated && it == SubtitleSlot.SECOND) }
    // A direct file's own tracks fit its timing, so that waits until the file is open. The separate files
    // were made for the stream. Downloaded ones are left out: they may be timed for another release.
    if (source.kind == SourceKind.HLS) fillSlots(planSubtitles(missingLanguages(), emptyList(), source.subtitles, false))
  }

  private fun missingLanguages() = wantedLanguages.filterKeys { it in unresolved }

  private fun fillSlots(plan: Map<SubtitleSlot, SubtitlePick>) {
    unresolved -= plan.keys
    plan.forEach { (slot, pick) ->
      when (pick) {
        is SubtitlePick.Embedded -> showEmbedded(slot, pick.key)
        is SubtitlePick.Separate ->
          loadSideloaded(slot, pick.track) {
            brokenFiles += pick.track.id
            unresolved += slot
            resolveSubtitles()
          }
      }
    }
  }

  /** The embedded tracks are known only once the file is open, so this runs when they arrive. */
  private fun resolveSubtitles() {
    if (!tracksKnown || unresolved.isEmpty()) return
    // Showing a subtitle changes the tracks too, which must not disturb a search under way.
    if (onlineJob?.isActive == true && onlineSlots.containsAll(unresolved)) return
    val current = _state.value
    val source = current.source ?: return
    val embeddedInUse = SubtitleSlot.entries.any { current.slot(it).choice == SubtitleChoice.Embedded }
    fillSlots(
      planSubtitles(
        missingLanguages(),
        embedded = if (embeddedInUse) emptyList() else current.embeddedSubtitles,
        separate = source.subtitles.filter { it.id !in brokenFiles },
        preferEmbedded = source.kind == SourceKind.DIRECT,
      )
    )
    if (unresolved.isNotEmpty()) findOnline(requested = false)
  }

  private fun showEmbedded(slot: SubtitleSlot, key: String) {
    slotJobs.remove(slot)?.cancel()
    engine?.selectTrack(C.TRACK_TYPE_TEXT, key)
    subtitles.showEmbedded(slot)
    updateSlot(slot) { SlotState(SubtitleChoice.Embedded) }
  }

  private fun clearSlot(slot: SubtitleSlot) {
    slotJobs.remove(slot)?.cancel()
    releaseEmbedded(slot)
    subtitles.clear(slot)
    updateSlot(slot) { SlotState() }
  }

  private fun releaseEmbedded(slot: SubtitleSlot) {
    if (_state.value.slot(slot).choice == SubtitleChoice.Embedded) engine?.disableText()
  }

  private fun showSideloaded(slot: SubtitleSlot, track: SubtitleTrack, timeline: SubtitleTimeline) {
    releaseEmbedded(slot)
    subtitles.show(slot, timeline)
    updateSlot(slot) { SlotState(SubtitleChoice.Sideloaded(track)) }
  }

  private fun loadSideloaded(slot: SubtitleSlot, track: SubtitleTrack, onFailure: (Exception) -> Unit) {
    slotJobs.remove(slot)?.cancel()
    updateSlot(slot) { it.copy(loadingId = track.id) }
    slotJobs[slot] = viewModelScope.launch {
      try {
        showSideloaded(slot, track, subtitles.load(track))
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        updateSlot(slot) { it.copy(loadingId = null) }
        onFailure(e)
      }
    }
  }

  // Online subtitles

  private class OnlineResults(val episode: EpisodeRef?, val query: SubtitleQuery, val items: List<OnlineSubtitle>)

  private suspend fun onlineResults(refresh: Boolean): OnlineResults {
    val episode = _state.value.episode
    online?.takeIf { !refresh && it.episode == episode }?.let { return it }
    val query = buildQuery()
    return OnlineResults(episode, query, container.subtitles.search(query)).also { online = it }
  }

  /** Replaces both subtitles with a pair from SubDL, from the same release when there is one. */
  fun findBothOnline() {
    val (first, second) = _state.value.pairLanguages
    slotJobs.values.forEach { it.cancel() }
    slotJobs.clear()
    SubtitleSlot.entries.forEach { slot -> updateSlot(slot) { it.copy(loadingId = null) } }
    wantedLanguages[SubtitleSlot.PRIMARY] = first
    wantedLanguages[SubtitleSlot.SECOND] = second
    unresolved += SubtitleSlot.entries
    findOnline(requested = true)
  }

  /** Downloads a subtitle for every unresolved slot. What shows now stays until its replacement is ready. */
  private fun findOnline(requested: Boolean) {
    onlineJob?.cancel()
    val slots = unresolved.toSet()
    val languages = wantedLanguages.filterKeys { it in slots }
    onlineSlots = slots
    onlineJob = viewModelScope.launch {
      if (!container.subtitles.isConfigured()) {
        unresolved -= slots
        if (requested) showNotice("Subtitle search needs a free SubDL API key. Add yours in Settings.")
        else if (brokenFiles.isNotEmpty()) showNotice("Couldn't load the subtitles.")
        return@launch
      }
      slots.forEach { slot -> updateSlot(slot) { it.copy(loadingId = SlotState.ONLINE) } }
      val added = mutableListOf<String>()
      val missing = mutableListOf<String>()
      var problem: String? = null
      try {
        val results = onlineResults(refresh = false)
        val candidates =
          languages.mapValues { (_, language) -> results.items.filter { matchesLanguage(it.language, null, language) } }
        val source = _state.value.source?.releaseHints().orEmpty()
        fun partnerOf(slot: SubtitleSlot): String? =
          (_state.value.slot(slot.other).choice as? SubtitleChoice.Sideloaded)?.track?.takeIf { it.isDownloaded() }?.label

        val partner = slots.singleOrNull()?.let(::partnerOf)
        val picks =
          withContext(Dispatchers.Default) { pickReleases(candidates, source, partner, results.query.title) }
        for ((slot, language) in languages) {
          val name = languageName(language) ?: language
          var pick = picks[slot]
          var shown = false
          // Some archives hold nothing readable, so a second release gets a chance.
          for (attempt in 1..2) {
            val item = pick ?: break
            try {
              val track = container.subtitles.download(item, results.query)
              val timeline = subtitles.load(track)
              // The viewer may have chosen something else for this slot in the meantime.
              if (slot in unresolved) {
                addDownloaded(track)
                showSideloaded(slot, track, timeline)
                added += name
              }
              shown = true
              break
            } catch (e: AppException) {
              problem = e.userMessage()
              pick = pickReleases(mapOf(slot to candidates.getValue(slot) - item), source, partnerOf(slot), results.query.title)[slot]
            }
          }
          if (!shown && slot in unresolved) missing += name
        }
      } catch (e: AppException) {
        problem = e.userMessage()
        missing += languages.filterKeys { it in unresolved }.values.map { languageName(it) ?: it }
      }
      slots.forEach { slot ->
        unresolved -= slot
        updateSlot(slot) { if (it.loadingId == SlotState.ONLINE) it.copy(loadingId = null) else it }
      }
      val notices =
        listOfNotNull(
          if (added.isEmpty()) null else "Added ${added.joinToString(" and ")} subtitles from SubDL.",
          if (missing.isEmpty()) null
          else "No ${missing.joinToString(" or ")} subtitles. ${problem ?: "SubDL has none for this title."}",
        )
      if (notices.isNotEmpty()) showNotice(notices.joinToString(" "))
    }
  }

  private fun addDownloaded(track: SubtitleTrack) =
    _state.update { it.copy(sideloadedSubtitles = it.sideloadedSubtitles.filterNot { old -> old.id == track.id } + track) }

  fun searchSubtitles() {
    searchJob?.cancel()
    _state.update { it.copy(search = SubtitleSearch.Loading) }
    searchJob = viewModelScope.launch {
      val result =
        try {
          if (!container.subtitles.isConfigured()) SubtitleSearch.Unconfigured
          else {
            val found = onlineResults(refresh = true).items
            if (found.isEmpty()) SubtitleSearch.Empty else SubtitleSearch.Results(found)
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          SubtitleSearch.Failed(e.userMessage())
        }
      _state.update { it.copy(search = result) }
    }
  }

  fun closeSearch() {
    searchJob?.cancel()
    _state.update { it.copy(search = null) }
  }

  fun downloadSubtitle(subtitle: OnlineSubtitle) {
    val results = _state.value.search as? SubtitleSearch.Results ?: return
    val query = online?.query ?: return
    val slot = _state.value.subtitleMenu
    searchJob?.cancel()
    _state.update { it.copy(search = results.copy(downloadingId = subtitle.id, error = null)) }
    searchJob = viewModelScope.launch {
      try {
        val track = container.subtitles.download(subtitle, query)
        addDownloaded(track)
        _state.update { it.copy(search = null) }
        selectSideloaded(slot, track)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _state.update { it.copy(search = results.copy(downloadingId = null, error = e.userMessage())) }
      }
    }
  }

  private suspend fun buildQuery(): SubtitleQuery {
    val episode = _state.value.episode
    // The IMDb id finds far better matches, but the title alone is still worth a search.
    val detail =
      try {
        container.catalog.detail(args.postId)
      } catch (_: AppException) {
        null
      }
    return SubtitleQuery(
      imdbId = detail?.imdbId,
      title = detail?.summary?.title ?: args.title,
      year = detail?.summary?.year,
      type = if (episode != null) TitleType.SERIES else detail?.summary?.type ?: TitleType.MOVIE,
      season = episode?.season,
      episode = episode?.episode,
    )
  }

  // Player events

  private val listener =
    object : Player.Listener {
      override fun onEvents(player: Player, events: Player.Events) {
        if (
          events.containsAny(
            Player.EVENT_PLAY_WHEN_READY_CHANGED,
            Player.EVENT_PLAYBACK_STATE_CHANGED,
            Player.EVENT_IS_PLAYING_CHANGED,
          )
        ) {
          _state.update {
            it.copy(
              playing = player.playWhenReady,
              buffering = player.playbackState == Player.STATE_BUFFERING,
            )
          }
        }
        if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY)) {
          subtitles.refresh()
          updateProgress()
        }
      }

      override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady) save()
      }

      override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState != Player.STATE_ENDED) return
        val next = _state.value.nextEpisode
        if (next != null) playEpisode(next) else _exit.value = true
      }

      override fun onTracksChanged(tracks: Tracks) {
        if (tracks.isEmpty) return
        _state.update {
          it.copy(
            videoTracks = tracks.options(C.TRACK_TYPE_VIDEO).distinctBy { t -> t.title to t.detail },
            audioTracks = tracks.options(C.TRACK_TYPE_AUDIO),
            embeddedSubtitles = tracks.options(C.TRACK_TYPE_TEXT),
          )
        }
        // ExoPlayer would otherwise play the sound over a black screen.
        if (
          tracks.containsType(C.TRACK_TYPE_VIDEO) && !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO, true)
        ) {
          failSource("This device can't decode this video. Try another source.")
          return
        }
        if (tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO, true)) {
          showNotice("This device can't play the audio of this source. Try another source.")
        }
        tracksKnown = true
        resolveSubtitles()
      }

      override fun onCues(cueGroup: CueGroup) = subtitles.onEmbeddedCues(cueGroup)

      override fun onPlayerError(error: PlaybackException) {
        save()
        failSource(error.playbackMessage())
      }
    }

  private fun startTicker() {
    viewModelScope.launch {
      var playedMs = 0L
      while (true) {
        delay(TICK_MS)
        updateProgress()
        if (engine?.player?.isPlaying == true) playedMs += TICK_MS
        if (playedMs >= SAVE_INTERVAL_MS) {
          playedMs = 0
          save()
        }
      }
    }
  }

  private fun updateProgress() {
    val engine = engine ?: return
    val source = _state.value.source ?: return
    if (_state.value.phase != PlayerPhase.Playing || suspended) return
    val position = engine.positionMs
    val duration = engine.durationMs
    _progress.value = Progress(position, duration, engine.player.bufferedPosition.coerceAtLeast(0))
    _pill.value = pillAt(position, duration, source, _state.value.nextEpisode)
  }

  private fun save() {
    val engine = engine ?: return
    val source = _state.value.source ?: return
    // During a source change the player may already hold another file.
    if (engine.player.currentMediaItem?.mediaId != source.id) return
    saver.save(source, resumeTarget(), engine.durationMs)
  }

  private fun showNotice(message: String) {
    noticeJob?.cancel()
    _state.update { it.copy(notice = message) }
    noticeJob = viewModelScope.launch {
      delay(NOTICE_MS)
      _state.update { it.copy(notice = null) }
    }
  }

  // Lifecycle

  fun onForeground() {
    foreground = true
    if (!suspended || finished) return
    suspended = false
    engine?.player?.prepare()
  }

  fun onBackground() {
    foreground = false
    val engine = engine ?: return
    if (finished || _state.value.phase != PlayerPhase.Playing) return
    engine.player.pause()
    // stop() keeps the position and the file but frees the decoders and up to 48 MB of buffers.
    engine.player.stop()
    suspended = true
  }

  /** Saves and silences playback at once; the ViewModel itself lives until the exit transition ends. */
  fun finish() {
    if (finished) return
    save()
    finished = true
    loadJob?.cancel()
    cancelSubtitleJobs()
    engine?.player?.run {
      removeListener(listener)
      stop()
    }
  }

  override fun onCleared() {
    finish()
    _player.value = null
    engine?.release()
    engine = null
  }

  // Last, because load() may run at once and needs every property above.
  init {
    viewModelScope.launch {
      preferences.settings.collect { s ->
        _state.update { it.copy(subtitleStyle = s.subtitleStyle, secondSubtitleStyle = s.secondSubtitleStyle) }
      }
    }
    load()
  }

  private companion object {
    const val TICK_MS = 500L
    const val SAVE_INTERVAL_MS = 15_000L
    const val SEEK_COMMIT_MS = 450L
    const val NOTICE_MS = 5_000L
  }
}

/** SubDL files live in the app's cache; everything 30nama hosts has an http URL. */
internal fun SubtitleTrack.isDownloaded() = url.startsWith("file:")
