package wtf.mahdi.tv30nama.data.repo

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import wtf.mahdi.tv30nama.data.api.Retry
import wtf.mahdi.tv30nama.data.api.ThirtyNamaApiClient
import wtf.mahdi.tv30nama.data.api.continueItem
import wtf.mahdi.tv30nama.data.api.directLinks
import wtf.mahdi.tv30nama.data.api.filterGroups
import wtf.mahdi.tv30nama.data.api.filterParameters
import wtf.mahdi.tv30nama.data.api.first
import wtf.mahdi.tv30nama.data.api.group
import wtf.mahdi.tv30nama.data.api.hlsItems
import wtf.mahdi.tv30nama.data.api.homeFeed
import wtf.mahdi.tv30nama.data.api.isFreeToStream
import wtf.mahdi.tv30nama.data.api.items
import wtf.mahdi.tv30nama.data.api.listsContaining
import wtf.mahdi.tv30nama.data.api.menuEntries
import wtf.mahdi.tv30nama.data.api.orMalformed
import wtf.mahdi.tv30nama.data.api.posts
import wtf.mahdi.tv30nama.data.api.resumePoint
import wtf.mahdi.tv30nama.data.api.streamServers
import wtf.mahdi.tv30nama.data.api.string
import wtf.mahdi.tv30nama.data.api.titleDetail
import wtf.mahdi.tv30nama.data.api.titlePage
import wtf.mahdi.tv30nama.data.api.titleSummary
import wtf.mahdi.tv30nama.data.cache.JsonCache
import wtf.mahdi.tv30nama.domain.AppException
import wtf.mahdi.tv30nama.domain.CatalogRepository
import wtf.mahdi.tv30nama.domain.ContinueItem
import wtf.mahdi.tv30nama.domain.FilterGroup
import wtf.mahdi.tv30nama.domain.HomeFeed
import wtf.mahdi.tv30nama.domain.MenuEntry
import wtf.mahdi.tv30nama.domain.Page
import wtf.mahdi.tv30nama.domain.PlayableSource
import wtf.mahdi.tv30nama.domain.PlaybackCatalog
import wtf.mahdi.tv30nama.domain.PreferencesStore
import wtf.mahdi.tv30nama.domain.SourceResolver
import wtf.mahdi.tv30nama.domain.StreamServer
import wtf.mahdi.tv30nama.domain.TitleDetail
import wtf.mahdi.tv30nama.domain.TitleSummary
import wtf.mahdi.tv30nama.domain.UserListType

class DefaultCatalogRepository(
  private val api: ThirtyNamaApiClient,
  private val preferences: PreferencesStore,
  /** Null keeps nothing between app starts. */
  private val cache: JsonCache? = null,
) : CatalogRepository {
  private class CachedPlayback(val token: String, val catalog: PlaybackCatalog)

  private val playbackMutex = Mutex()
  private var cachedPlayback: CachedPlayback? = null

  /** Titles the server marked as free; `action/stream` wants to be told. */
  private val freeTitles: MutableSet<String> = ConcurrentHashMap.newKeySet()

  override suspend fun home(): HomeFeed {
    val feed =
      try {
        homeFrom("home")
      } catch (_: AppException.Server) {
        null
      }
    if (feed != null && (feed.hero.isNotEmpty() || feed.rows.isNotEmpty())) return feed
    // The official TV app only uses this one, so "home" may not be open to its API key.
    return homeFrom("home_stream")
  }

  private suspend fun homeFrom(action: String): HomeFeed =
    stored(HOME_KEY, action, worthKeeping = { it.hero.isNotEmpty() || it.rows.isNotEmpty() }, map = ::home)

  private fun home(result: JsonElement): HomeFeed {
    result.items.forEach { rememberFree(it.posts) }
    return homeFeed(result)
  }

  override suspend fun cachedHome(): HomeFeed? = cached(HOME_KEY, ::home)

  override suspend fun continueWatching(): List<ContinueItem> =
    stored(CONTINUE_KEY, "continue_watching", map = ::continueItems)

  override suspend fun cachedContinueWatching(): List<ContinueItem>? = cached(CONTINUE_KEY, ::continueItems)

  private fun continueItems(result: JsonElement): List<ContinueItem> {
    val posts = result.orMalformed().posts
    rememberFree(posts)
    return posts.mapNotNull(::continueItem).distinctBy { it.id }
  }

  override suspend fun dismissContinueWatching(id: String) {
    api.call("continue_watching_dismiss", mapOf("id" to id), retry = Retry.IF_UNSENT)
    dropFromCache(CONTINUE_KEY, id)
  }

  override suspend fun menu(): List<MenuEntry> =
    stored(MENU_KEY, "menu", worthKeeping = { it.isNotEmpty() }, map = ::menuEntries)

  override suspend fun cachedMenu(): List<MenuEntry>? = cached(MENU_KEY, ::menuEntries)

  override suspend fun detail(postId: String): TitleDetail = coroutineScope {
    val lists = async { listsOf(postId) }
    val detail =
      mapped("single", mapOf("post_id" to postId)) { result ->
        rememberFree(listOf(result))
        titleDetail(result, postId)
      }
    detail.copy(lists = lists.await() ?: detail.lists)
  }

  /**
   * Null when unknown; must not fail the title page. The `list` of `action/single` is no substitute:
   * it counts how many users have the title in each list.
   */
  private suspend fun listsOf(postId: String): Set<UserListType>? {
    if (preferences.current().authToken.isEmpty()) return emptySet()
    return try {
      mapped("user_mylist") { listsContaining(postId, it.orMalformed()) }
    } catch (_: AppException) {
      null
    }
  }

  override suspend fun search(query: String, page: Int): Page<TitleSummary> {
    val text = query.trim()
    if (text.isEmpty()) return Page(emptyList(), 1, false)
    return titles("search", page, mapOf("query" to text, "streamonly" to false, "page" to page))
  }

  override suspend fun filterGroups(): List<FilterGroup> = mapped("advanced_search_parameters", map = ::filterGroups)

  override suspend fun advancedSearch(filters: Map<String, List<String>>, page: Int): Page<TitleSummary> {
    return titles(
      "advanced_search",
      page,
      mapOf("parameters" to filterParameters(filters).toString(), "orderby" to "relevant", "order" to "DESC", "page" to page),
    )
  }

  override suspend fun browse(slug: String, page: Int): Page<TitleSummary> =
    titles(
      "archive",
      page,
      mapOf("slugs" to slug, "streamonly" to false, "page" to page, "orderby" to "relevant", "order" to "DESC"),
      cacheKey = browseKey(slug),
      worthKeeping = { it.items.isNotEmpty() },
    )

  override suspend fun cachedBrowse(slug: String): Page<TitleSummary>? = cached(browseKey(slug)) { titles(it, 1) }

  override suspend fun userList(type: UserListType, page: Int): Page<TitleSummary> =
    titles(
      "user_list",
      page,
      mapOf("action" to "list", "group" to type.group, "page" to page, "orderby" to "add_list", "order" to "DESC"),
      cacheKey = listKey(type),
    )

  override suspend fun cachedUserList(type: UserListType): Page<TitleSummary>? =
    cached(listKey(type)) { titles(it, 1) }

  override suspend fun toggleUserList(type: UserListType, postId: String) {
    // "add" is also what the official app sends to remove a title.
    api.call("user_list", mapOf("action" to "add", "group" to type.group, "post_id" to postId), retry = Retry.IF_UNSENT)
    // An added title isn't in the stored list yet; the next refresh brings it.
    dropFromCache(listKey(type), postId)
  }

  override suspend fun streamServers(): List<StreamServer> = mapped("stream_servers", map = ::streamServers)

  override suspend fun playback(postId: String, refresh: Boolean): PlaybackCatalog =
    playbackMutex.withLock {
      val token = preferences.current().authToken
      cachedPlayback?.takeIf { !refresh && it.token == token && it.catalog.postId == postId }?.let { return it.catalog }
      cachedPlayback = null
      val catalog = fetchPlayback(postId)
      if (catalog.sources.isNotEmpty()) cachedPlayback = CachedPlayback(token, catalog)
      catalog
    }

  private suspend fun fetchPlayback(postId: String): PlaybackCatalog = coroutineScope {
    val download = async { attempt { mapped("download", mapOf("post_id" to postId), map = ::directLinks) } }
    val free = if (postId in freeTitles) true else null
    val stream = async {
      attempt { mapped("stream", mapOf("post_id" to postId, "free_stream" to free)) { hlsItems(it) to resumePoint(it) } }
    }
    val direct = download.await()
    val hls = stream.await()
    if (direct is Attempt.Failed && hls is Attempt.Failed) throw mostUseful(direct.error, hls.error)
    val (items, resume) = hls.valueOrNull() ?: (emptyList<Nothing>() to null)
    withContext(Dispatchers.Default) { SourceResolver.resolve(postId, direct.valueOrNull().orEmpty(), items, resume) }
  }

  override suspend fun reportProgress(postId: String, source: PlayableSource, positionMs: Long, durationMs: Long) {
    val fileId = source.fileId ?: return
    val observerToken = source.observerToken ?: return
    val userId = api.userId ?: return
    if (positionMs < 1000 || durationMs <= 0) return
    try {
      api.exchange(
        "observer",
        mapOf(
          "post_id" to postId,
          "file_id" to fileId,
          "user_id" to userId,
          "time" to positionMs / 1000,
          "duration" to durationMs / 1000,
          "token" to observerToken,
        ),
        retry = Retry.NEVER,
      )
    } catch (_: AppException) {
      // The next report makes up for it.
    }
  }

  /** Only page 1 is stored under [cacheKey]; the rest is fetched when the viewer scrolls there. */
  private suspend fun titles(
    action: String,
    page: Int,
    params: Map<String, Any?>,
    cacheKey: String? = null,
    worthKeeping: (Page<TitleSummary>) -> Boolean = { true },
  ): Page<TitleSummary> =
    if (cacheKey == null || page != 1) mapped(action, params) { titles(it, page) }
    else stored(cacheKey, action, params, worthKeeping) { titles(it, page) }

  private fun titles(result: JsonElement, page: Int): Page<TitleSummary> {
    val raw = titlePage(result, page)
    rememberFree(raw.items)
    return Page(raw.items.mapNotNull(::titleSummary).distinctBy { it.id }, raw.page, raw.hasMore)
  }

  /** Like [mapped], and keeps the answer for [cached]. An answer that can't be mapped is never kept. */
  private suspend fun <T> stored(
    key: String,
    action: String,
    params: Map<String, Any?> = emptyMap(),
    worthKeeping: (T) -> Boolean = { true },
    map: (JsonElement) -> T,
  ): T {
    val token = preferences.current().authToken
    val result = api.call(action, params)
    val value = withContext(Dispatchers.Default) { map(result) }
    // After a sign-out in the meantime the cache must stay empty.
    if (cache != null && worthKeeping(value) && preferences.current().authToken == token) cache.write(token, key, result)
    return value
  }

  private suspend fun <T> cached(key: String, map: (JsonElement) -> T): T? {
    val result = cache?.read(preferences.current().authToken, key) ?: return null
    return try {
      withContext(Dispatchers.Default) { map(result) }
    } catch (_: AppException) {
      null
    }
  }

  private suspend fun dropFromCache(key: String, postId: String) {
    cache?.update(preferences.current().authToken, key) { it.withoutPost(postId) }
  }

  private suspend fun <T> mapped(action: String, params: Map<String, Any?> = emptyMap(), map: (JsonElement) -> T): T {
    val result = api.call(action, params)
    return withContext(Dispatchers.Default) { map(result) }
  }

  private fun rememberFree(posts: List<JsonElement>) {
    posts.forEach { post -> if (post.isFreeToStream) post.first("id", "post_id").string?.let(freeTitles::add) }
  }

  private sealed interface Attempt<out T> {
    class Done<T>(val value: T) : Attempt<T>

    class Failed(val error: AppException) : Attempt<Nothing>

    fun valueOrNull(): T? = (this as? Done)?.value
  }

  private suspend fun <T> attempt(block: suspend () -> T): Attempt<T> =
    try {
      Attempt.Done(block())
    } catch (e: AppException) {
      Attempt.Failed(e)
    }

  private fun browseKey(slug: String) = "browse/$slug"

  private fun listKey(type: UserListType) = "list/${type.group}"

  private companion object {
    const val HOME_KEY = "home"
    const val CONTINUE_KEY = "continue"
    const val MENU_KEY = "menu"
  }

  /** What the server said about this title beats what went wrong on the way to it. */
  private fun mostUseful(first: AppException, second: AppException): AppException {
    fun weight(error: AppException) =
      when (error) {
        is AppException.Unauthorized -> 0
        is AppException.Server -> 1
        is AppException.Blocked -> 2
        is AppException.Malformed -> 3
        is AppException.Network -> 4
      }
    return if (weight(second) < weight(first)) second else first
  }
}

/** The same answer without one title; the counterpart of [posts]. */
private fun JsonElement.withoutPost(id: String): JsonElement {
  fun isOther(post: JsonElement) = post.first("id", "post_id").string != id
  return when (this) {
    is JsonArray -> JsonArray(filter(::isOther))
    is JsonObject -> {
      val key = listOf("posts", "post", "items").firstOrNull { this[it] is JsonArray || this[it] is JsonObject } ?: return this
      JsonObject(this + (key to JsonArray(this[key].items.filter(::isOther))))
    }
    else -> this
  }
}
