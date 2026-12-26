package com.dlna.rucinema.data

import android.content.Context
import com.dlna.rucinema.data.model.CinemaCollection
import com.dlna.rucinema.data.model.ForumCategory
import com.dlna.rucinema.data.model.ReleaseItem
import com.dlna.rucinema.data.model.RuTrackerUserProfile
import com.dlna.rucinema.data.model.TopicDetails
import com.dlna.rucinema.data.parser.RuTrackerHtmlParser
import com.dlna.rucinema.network.NetworkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

data class EnrichedTopicMeta(
    val posterUrl: String?,
    val magnetUri: String?,
    val ratingKp: String?,
    val ratingImdb: String?
)

class RuTrackerRepository(
    context: Context,
    private val networkManager: NetworkManager,
    private val settingsRepository: SettingsRepository
) {
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefetchSemaphore = Semaphore(3)
    private val inFlightPrefetches = ConcurrentHashMap.newKeySet<String>()
    private val topicLocks = Array(64) { Mutex() }
    private val topicDetailsCache = RecentCache<TopicDetails>(64)
    private val metaCacheFile = File(context.cacheDir, "rutracker_poster_meta_v1.json")

    private val _enrichedMeta = MutableStateFlow<Map<String, EnrichedTopicMeta>>(loadMetaCacheFromDisk())
    val enrichedMeta: StateFlow<Map<String, EnrichedTopicMeta>> = _enrichedMeta.asStateFlow()

    // Cached releases across loaded shelves for instant Guest-mode fallback search
    private val guestCatalog = GuestCatalog()
    @Volatile private var extraForums = emptyList<String>()
    private val pageSlots = Semaphore(2)
    private val searchedPages = RecentCache<Long>(40)

    init {
        repoScope.launch {
            _enrichedMeta.drop(1).collect {
                kotlinx.coroutines.delay(800)
                saveMetaCacheToDisk(_enrichedMeta.value)
            }
        }
    }

    private fun forumBase(): String = settingsRepository.settings.value.forumBaseUrl

    /**
     * Parses https://rutracker.org/forum/index.php to discover live categories and build collections.
     */
    suspend fun loadIndexAndCollections(): Pair<List<ForumCategory>, List<CinemaCollection>> =
        withContext(Dispatchers.IO) {
            val base = forumBase()
            val html = networkManager.getHtml("$base/index.php")

            // Opportunistically detect logged-in session & refresh user profile in background!
            RuTrackerHtmlParser.parseHeaderSessionInfo(html, "$base/")?.let { headerInfo ->
                if (settingsRepository.settings.value.rutrackerUsername != headerInfo.username) {
                    settingsRepository.updateSettings { it.copy(rutrackerUsername = headerInfo.username) }
                }
                repoScope.launch {
                    runCatching { refreshUserProfileFromHeader(headerInfo) }
                }
            }

            val categories = RuTrackerHtmlParser.parseIndexPage(html, "$base/")
            val collections = RuTrackerHtmlParser.buildCollectionsFromIndex(categories)
            extraForums = collections.flatMap { it.forumIds.drop(2) }.distinct()
            categories to collections
        }

    suspend fun fetchAndCacheUserProfile(): RuTrackerUserProfile? = withContext(Dispatchers.IO) {
        val base = forumBase()
        networkManager.syncSessionFromWebView()
        val indexHtml = networkManager.getHtml("$base/index.php")
        val headerInfo = RuTrackerHtmlParser.parseHeaderSessionInfo(indexHtml, "$base/")
            ?: return@withContext null
        settingsRepository.updateSettings { it.copy(rutrackerUsername = headerInfo.username) }
        refreshUserProfileFromHeader(headerInfo)
    }

    private suspend fun refreshUserProfileFromHeader(
        headerInfo: RuTrackerHtmlParser.HeaderSessionInfo
    ): RuTrackerUserProfile = withContext(Dispatchers.IO) {
        val base = forumBase()
        val profileUrl = headerInfo.profileUrl
            ?: if (headerInfo.userId.isNotBlank()) "$base/profile.php?mode=viewprofile&u=${headerInfo.userId}" else null

        val profile = if (!profileUrl.isNullOrBlank()) {
            runCatching {
                val profileHtml = networkManager.getHtml(profileUrl, referer = "$base/index.php")
                RuTrackerHtmlParser.parseUserProfilePage(
                    html = profileHtml,
                    baseUrl = "$base/",
                    fallbackUsername = headerInfo.username,
                    fallbackUserId = headerInfo.userId,
                    pmStatus = headerInfo.pmStatus
                )
            }.getOrElse {
                RuTrackerUserProfile(
                    username = headerInfo.username,
                    userId = headerInfo.userId,
                    pmStatus = headerInfo.pmStatus
                )
            }
        } else {
            RuTrackerUserProfile(
                username = headerInfo.username,
                userId = headerInfo.userId,
                pmStatus = headerInfo.pmStatus
            )
        }
        settingsRepository.saveUserProfile(profile)
        profile
    }

    /**
     * Loads releases for a curated CinemaCollection:
     * - When authenticated, queries tracker.php sorted by active seeders descending (o=10&s=2) across the shelf's
     *   HD/4K forums — and for "hot_new_movies" explicitly queries recent years (e.g. 2026/2025/2024) so classic
     *   1960s-1990s remasters never pollute New Releases.
     * - Falls back cleanly to viewforum.php in Guest mode, still enforcing year freshness & HD preference.
     * - Deduplicates by normalized movie title so shelves show diverse unique titles instead of 5 rips of one movie.
     */
    suspend fun loadCollectionReleases(
        collection: CinemaCollection,
        maxForumsToFetch: Int = 2
    ): List<ReleaseItem> = coroutineScope {
        val base = forumBase()
        val currentYear = Calendar.getInstance().get(Calendar.YEAR).coerceIn(2025, 2030)

        var rawItems: List<ReleaseItem> = emptyList()

        if (networkManager.hasActiveSession()) {
            val trackerForums = collection.forumIds.take(4).joinToString(",")
            if (trackerForums.isNotBlank()) {
                rawItems = if (collection.id == "hot_new_movies") {
                    fetchRecentHotReleasesViaTracker(base, trackerForums, currentYear)
                } else {
                    fetchTopSeededReleasesViaTracker(base, trackerForums)
                }
            }
        }

        // Guest mode or tracker.php fallback -> viewforum.php
        if (rawItems.isEmpty()) {
            val targetForums = collection.forumIds.take(maxForumsToFetch.coerceAtLeast(if (collection.id == "hot_new_movies") 3 else maxForumsToFetch))
            rawItems = targetForums.map { fid ->
                async(Dispatchers.IO) {
                    runCatching { fetchReleasesFromForum(fid, base) }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }

        rawItems.forEach(guestCatalog::add)

        val curated = curateCollectionItems(
            items = rawItems,
            collectionId = collection.id,
            currentYear = currentYear
        )

        curated.map { applyCachedMeta(it) }
    }

    private suspend fun fetchRecentHotReleasesViaTracker(
        base: String,
        trackerForums: String,
        currentYear: Int
    ): List<ReleaseItem> = coroutineScope {
        val primaryYears = listOf(currentYear, currentYear - 1)
        val primaryResults = primaryYears.map { yr ->
            async(Dispatchers.IO) {
                runCatching {
                    val url = "$base/tracker.php?f=$trackerForums&nm=$yr&o=10&s=2"
                    val html = networkManager.getHtml(url, referer = "$base/index.php")
                    RuTrackerHtmlParser.parseSearchPage(html, "$base/")
                }.getOrDefault(emptyList())
            }
        }.awaitAll().flatten()

        val validPrimary = primaryResults.filter { (it.year?.toIntOrNull() ?: 0) >= currentYear - 1 }
        if (validPrimary.distinctBy { normalizeTitleKey(it.cleanTitle) }.size >= 16) {
            return@coroutineScope primaryResults
        }

        // Supplement with (currentYear - 2) if current year is still early or light on releases
        val fallbackYear = currentYear - 2
        val extra = runCatching {
            val url = "$base/tracker.php?f=$trackerForums&nm=$fallbackYear&o=10&s=2"
            val html = networkManager.getHtml(url, referer = "$base/index.php")
            RuTrackerHtmlParser.parseSearchPage(html, "$base/")
        }.getOrDefault(emptyList())

        primaryResults + extra
    }

    private suspend fun fetchTopSeededReleasesViaTracker(
        base: String,
        trackerForums: String
    ): List<ReleaseItem> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "$base/tracker.php?f=$trackerForums&o=10&s=2"
            val html = networkManager.getHtml(url, referer = "$base/index.php")
            RuTrackerHtmlParser.parseSearchPage(html, "$base/")
        }.getOrDefault(emptyList())
    }

    private fun curateCollectionItems(
        items: List<ReleaseItem>,
        collectionId: String,
        currentYear: Int
    ): List<ReleaseItem> {
        val uniqueTopics = items.distinctBy { it.topicId }
        val filtered = if (collectionId == "hot_new_movies") {
            val strictRecent = uniqueTopics.filter { (it.year?.toIntOrNull() ?: 0) >= currentYear - 2 }
            when {
                strictRecent.size >= 6 -> strictRecent
                else -> uniqueTopics.filter { (it.year?.toIntOrNull() ?: 0) >= currentYear - 4 }
                    .ifEmpty { uniqueTopics }
            }
        } else {
            uniqueTopics
        }

        val sorted = if (collectionId == "hot_new_movies") {
            filtered.sortedWith(
                compareByDescending<ReleaseItem> { !isLegacyAviOrSdRelease(it) }
                    .thenByDescending { (it.year?.toIntOrNull() ?: 0) >= currentYear - 1 }
                    .thenByDescending { it.seeders }
                    .thenByDescending { it.year?.toIntOrNull() ?: 0 }
            )
        } else {
            filtered.sortedWith(
                compareByDescending<ReleaseItem> { !isLegacyAviOrSdRelease(it) }
                    .thenByDescending { it.seeders }
            )
        }

        // Deduplicate multiple rips of the exact same movie so each card on a shelf is a distinct title
        val distinctMovies = sorted.distinctBy { normalizeTitleKey(it.cleanTitle) }
        return (if (distinctMovies.size >= 8) distinctMovies else sorted).take(36)
    }

    private fun normalizeTitleKey(title: String): String {
        return title.lowercase()
            .replace('ё', 'е')
            .replace(Regex("""[^a-zа-я0-9]+"""), " ")
            .trim()
    }

    private fun isLegacyAviOrSdRelease(item: ReleaseItem): Boolean {
        val t = item.rawTitle.uppercase()
        if (t.contains("1080P") || t.contains("2160P") || t.contains("720P") || t.contains("4K") || t.contains("UHD")) {
            return false
        }
        return t.contains("XVID") || t.contains("DIVX") || t.contains("DVDRIP") ||
            t.contains("DVD5") || t.contains("DVD9") ||
            (t.contains("WEB-DLRIP") && !t.contains("AVC") && !t.contains("HEVC") && !t.contains("H.264") && !t.contains("H.265"))
    }

    /**
     * Loads releases from any single RuTracker forum ID (viewforum.php?f=ID).
     */
    suspend fun loadForumSection(forumId: String): List<ReleaseItem> = withContext(Dispatchers.IO) {
        val list = fetchReleasesFromForum(forumId, forumBase())
            .sortedByDescending { it.seeders }
            .map { applyCachedMeta(it) }
        list.forEach(guestCatalog::add)
        list
    }

    private suspend fun fetchReleasesFromForum(forumId: String, base: String): List<ReleaseItem> {
        val url = "$base/viewforum.php?f=$forumId"
        val html = networkManager.getHtml(url, referer = "$base/index.php")
        val parsed = RuTrackerHtmlParser.parseForumPage(html, "$base/", forumId = forumId)

        if (parsed.topics.isNotEmpty()) {
            return parsed.topics
        }

        // Container board on index.php -> prioritize newest/HD child subforums (e.g. 2021-2026 before 1990s)
        if (parsed.childForums.isNotEmpty()) {
            val prioritizedChildren = parsed.childForums.sortedByDescending { child ->
                val t = child.title.lowercase()
                when {
                    t.contains("2026") || t.contains("2025") || t.contains("новинк") -> 100
                    t.contains("2024") || t.contains("2023") || t.contains("2022") || t.contains("2021") -> 90
                    t.contains("2020") || t.contains("2016") -> 70
                    t.contains("hd") -> 50
                    else -> 10
                }
            }
            return coroutineScope {
                prioritizedChildren.take(2).map { child ->
                    async(Dispatchers.IO) {
                        runCatching {
                            val childHtml = networkManager.getHtml(
                                "$base/viewforum.php?f=${child.forumId}",
                                referer = url
                            )
                            RuTrackerHtmlParser.parseForumPage(childHtml, "$base/", forumId = child.forumId).topics
                        }.getOrDefault(emptyList())
                    }
                }.awaitAll().flatten()
            }
        }
        return emptyList()
    }

    /**
     * Searches RuTracker via tracker.php?nm=... (when authenticated) with automatic fallback
     * to searching across indexed forum releases in Guest mode.
     */
    suspend fun search(query: String): List<ReleaseItem> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()

        // Allow pasting a direct RuTracker topic URL or topic ID!
        val directTopicMatch = Regex("""viewtopic\.php\?t=(\d+)""").find(trimmed)?.groupValues?.getOrNull(1)
            ?: trimmed.takeIf { it.all(Char::isDigit) && it.length in 5..9 }
        if (directTopicMatch != null) {
            val details = loadTopicDetails(directTopicMatch)
            return@withContext listOf(details.release)
        }

        val base = forumBase()
        if (networkManager.hasActiveSession()) {
            runCatching {
                val encoded = networkManager.encodeWin1251Query(trimmed)
                // o=10&s=2 sorts tracker.php results by seeders descending
                val url = "$base/tracker.php?nm=$encoded&o=10&s=2"
                val html = networkManager.getHtml(url, referer = "$base/index.php")
                val results = RuTrackerHtmlParser.parseSearchPage(html, "$base/")
                if (results.isNotEmpty()) {
                    return@withContext results.take(50).map { applyCachedMeta(it) }
                }
            }
        }

        // Supplement the local index with public boards outside the home shelves.
        val local = guestCatalog.search(trimmed)
        if (local.size < 10) {
            val now = android.os.SystemClock.elapsedRealtime()
            val forums = extraForums.ifEmpty {
                RuTrackerHtmlParser.defaultCollections.flatMap { it.forumIds.drop(2) }.distinct()
            }
            kotlinx.coroutines.withTimeoutOrNull(4500L) {
                forums.filter { now - (searchedPages["$base/$it"] ?: -300000L) >= 300000L }
                    .take(4).map { id ->
                        async {
                            pageSlots.withPermit {
                                val html = try {
                                    networkManager.getHtml("$base/viewforum.php?f=$id", referer = "$base/index.php", timeoutMs = 2100L)
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    return@withPermit
                                }
                                val topics = RuTrackerHtmlParser.parseForumPage(html, "$base/", id).topics
                                topics.forEach(guestCatalog::add)
                                if (topics.isNotEmpty()) searchedPages["$base/$id"] = now
                            }
                        }
                    }.awaitAll()
            }
        }
        (local + guestCatalog.search(trimmed)).distinctBy { it.topicId }
            .sortedByDescending { it.seeders }.take(50).map { applyCachedMeta(it) }
    }

    /**
     * Loads full movie/series details, high-res poster, screenshots, and magnet link from viewtopic.php.
     */
    suspend fun loadTopicDetails(topicId: String, fallbackItem: ReleaseItem? = null): TopicDetails =
        withContext(Dispatchers.IO) {
            val base = forumBase()
            val cacheKey = "$base/${networkManager.hasActiveSession()}/$topicId"
            topicDetailsCache[cacheKey]?.let { return@withContext it }
            // A card can open while its poster is being prefetched.
            topicLocks[cacheKey.hashCode().and(63)].withLock {
                topicDetailsCache[cacheKey]?.let { return@withLock it }
                val url = "$base/viewtopic.php?t=$topicId"
                val html = networkManager.getHtml(url, referer = "$base/index.php")
                val details = RuTrackerHtmlParser.parseTopicDetails(html, "$base/", fallbackItem)

                topicDetailsCache[cacheKey] = details
                cacheEnrichedMeta(
                    topicId = topicId,
                    meta = EnrichedTopicMeta(
                        posterUrl = details.posterUrl,
                        magnetUri = details.magnetUri,
                        ratingKp = details.release.ratingKp,
                        ratingImdb = details.release.ratingImdb
                    )
                )
                guestCatalog.add(details.release)
                settingsRepository.updateFavoriteMetadata(details.release)
                details
            }
        }

    /**
     * Lazily prefetches movie poster & magnet link in background as poster cards scroll into view on TV.
     */
    fun requestPosterPrefetch(item: ReleaseItem) {
        val topicId = item.topicId
        if (_enrichedMeta.value.containsKey(topicId)) return
        if (!inFlightPrefetches.add(topicId)) return

        repoScope.launch {
            try {
                prefetchSemaphore.withPermit {
                    if (!_enrichedMeta.value.containsKey(topicId)) {
                        runCatching { loadTopicDetails(topicId, item) }
                    }
                }
            } finally {
                inFlightPrefetches.remove(topicId)
            }
        }
    }

    fun applyCachedMeta(item: ReleaseItem): ReleaseItem {
        val meta = _enrichedMeta.value[item.topicId] ?: return item
        return item.copy(
            posterUrl = meta.posterUrl ?: item.posterUrl,
            magnetUri = meta.magnetUri ?: item.magnetUri,
            ratingKp = meta.ratingKp ?: item.ratingKp,
            ratingImdb = meta.ratingImdb ?: item.ratingImdb
        )
    }

    private fun cacheEnrichedMeta(topicId: String, meta: EnrichedTopicMeta) {
        _enrichedMeta.update { current ->
            val updated = LinkedHashMap(current)
            updated[topicId] = meta
            // Cap disk metadata entries at 600 items
            while (updated.size > 600) {
                val eldestKey = updated.keys.firstOrNull() ?: break
                updated.remove(eldestKey)
            }
            updated
        }
    }

    private fun loadMetaCacheFromDisk(): Map<String, EnrichedTopicMeta> {
        if (!metaCacheFile.exists()) return emptyMap()
        return runCatching {
            val root = JSONObject(metaCacheFile.readText())
            val map = LinkedHashMap<String, EnrichedTopicMeta>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val obj = root.getJSONObject(key)
                map[key] = EnrichedTopicMeta(
                    posterUrl = obj.optString("p").takeIf { it.isNotBlank() },
                    magnetUri = obj.optString("m").takeIf { it.isNotBlank() },
                    ratingKp = obj.optString("kp").takeIf { it.isNotBlank() },
                    ratingImdb = obj.optString("imdb").takeIf { it.isNotBlank() }
                )
            }
            map
        }.getOrDefault(emptyMap())
    }

    @Synchronized
    private fun saveMetaCacheToDisk(map: Map<String, EnrichedTopicMeta>) {
        runCatching {
            val root = JSONObject()
            map.forEach { (topicId, meta) ->
                root.put(
                    topicId,
                    JSONObject().apply {
                        put("p", meta.posterUrl ?: "")
                        put("m", meta.magnetUri ?: "")
                        put("kp", meta.ratingKp ?: "")
                        put("imdb", meta.ratingImdb ?: "")
                    }
                )
            }
            metaCacheFile.writeText(root.toString())
        }
    }
}
