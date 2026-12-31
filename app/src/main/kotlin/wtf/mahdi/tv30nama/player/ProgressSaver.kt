package wtf.mahdi.tv30nama.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import wtf.mahdi.tv30nama.domain.CatalogRepository
import wtf.mahdi.tv30nama.domain.PlayableSource
import wtf.mahdi.tv30nama.domain.PreferencesStore

/** Process-wide scope, so that the last save finishes after the player's ViewModel is gone. */
private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

// Shared by all savers and fair; with one thread launching in order, an older position can't overwrite a newer one.
private val localLock = Mutex()
private val remoteLock = Mutex()

class ProgressSaver(
  private val postId: String,
  private val preferences: PreferencesStore,
  private val catalog: CatalogRepository,
  private val scope: CoroutineScope = saveScope,
) {
  fun save(source: PlayableSource, positionMs: Long, durationMs: Long) {
    // An unknown duration means that playback never started, and the position is not news.
    if (durationMs <= 0) return
    scope.launch {
      bestEffort {
        localLock.withLock {
          preferences.saveResumePosition(postId, source.season, source.episode, positionMs, durationMs)
        }
      }
    }
    scope.launch {
      bestEffort {
        remoteLock.withLock {
          withTimeoutOrNull(10_000) { catalog.reportProgress(postId, source, positionMs, durationMs) }
        }
      }
    }
  }

  private suspend fun bestEffort(block: suspend () -> Unit) {
    try {
      block()
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // Losing one save must not interrupt playback; the next one follows within seconds.
    }
  }
}
