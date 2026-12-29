package com.dlna.rucinema.torrent

import android.content.Context
import com.dlna.rucinema.data.SettingsRepository
import com.dlna.rucinema.data.resumePosition
import com.dlna.rucinema.data.model.TorrentVideoFile
import com.dlna.rucinema.network.DirectInterfaceStatus
import com.dlna.rucinema.network.NetworkManager
import com.dlna.rucinema.network.VpnBypassHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.ensureActive
import org.libtorrent4j.AlertListener
import org.libtorrent4j.AnnounceEntry
import org.libtorrent4j.FileStorage
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.FileErrorAlert
import org.libtorrent4j.alerts.HashFailedAlert
import org.libtorrent4j.swig.deadline_flags_t
import org.libtorrent4j.swig.settings_pack
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

// Equal info hashes identify the torrent, not the episode's cache generation.
// libtorrent may return a canonicalized Android path. Each stream directory
// has a unique UUID, so compare its leaf even across storage aliases.
internal fun <H> ownedTorrentHandle(folder: File?, handle: H?, savePath: (H) -> String): H? {
    if (folder == null || handle == null || !folder.name.startsWith("stream_")) return null
    return handle.takeIf { runCatching { File(savePath(it)).name == folder.name }.getOrDefault(false) }
}

class BuiltInTorrentEngine(
    context: Context,
    private val settingsRepository: SettingsRepository,
    private val networkManager: NetworkManager
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Use internal app cacheDir (direct kernel ext4/f2fs) instead of externalCacheDir (Android 11+ FUSE MediaProvider),
    // preventing MediaProvider libfuse_jni SIGABRT crashes under concurrent libtorrent writes + HTTP Range reads.
    private val rootCacheDir: File = File(
        appContext.cacheDir,
        "torrent_stream_cache"
    ).apply { mkdirs() }

    private val legacyExternalCacheDir: File? = appContext.externalCacheDir?.let {
        File(it, "torrent_stream_cache")
    }

    private val cache = StreamCache(rootCacheDir) { settingsRepository.settings.value.maxCacheSizeMb }
    private val sessionManager = SessionManager()
    private val localHttpServer = LocalTorrentHttpServer()

    fun cancelPendingRead(streamUrl: String) = localHttpServer.cancelPendingRead(streamUrl)

    private val _state = MutableStateFlow<TorrentSessionState>(TorrentSessionState.Idle)
    val state: StateFlow<TorrentSessionState> = _state.asStateFlow()

    @Volatile
    private var currentTorrentInfo: TorrentInfo? = null

    @Volatile
    private var currentInfoHash: Sha1Hash? = null

    @Volatile
    private var currentSaveDir: File? = null

    @Volatile
    private var currentVideoFiles: List<TorrentVideoFile> = emptyList()

    @Volatile
    private var currentTopicId: String? = null

    @Volatile
    private var currentTitle: String = ""

    private val sessionLock = Any()
    // Serialize file changes without waiting behind a blocking magnet metadata fetch.
    private val fileSwitch = Mutex()
    private val sessionOperationToken = AtomicLong(0L)
    private val errorTracker = TorrentSessionErrorTracker<TorrentHandle>()
    @Volatile private var activeWindow: DownloadWindow? = null
    private var alertListenerRegistered: Boolean = false

    @Volatile
    private var activeEngineModeBadge: String = "Встроенный (libtorrent)"

    @Volatile
    private var appliedOutgoingInterface: String? = null

    private var monitorJob: Job? = null

    private suspend fun ensureSessionStarted() {
        if (!alertListenerRegistered) {
            alertListenerRegistered = true
            sessionManager.addListener(object : AlertListener {
                override fun types(): IntArray = intArrayOf(
                    AlertType.FILE_ERROR.swig(),
                    AlertType.HASH_FAILED.swig()
                )

                override fun alert(alert: Alert<*>) {
                    when (alert) {
                        is FileErrorAlert -> {
                            val handle = runCatching { alert.handle() }.getOrNull()
                            val isValid = handle != null && runCatching { handle.isValid }.getOrDefault(false)
                            val message = runCatching { alert.error()?.message }.getOrNull()
                            val filename = runCatching { alert.filename() }.getOrNull()
                            errorTracker.onFileError(
                                alertHandle = handle,
                                isAlertHandleValid = isValid,
                                errorMessage = message,
                                filename = filename
                            )
                        }
                        is HashFailedAlert -> {
                            val handle = runCatching { alert.handle() }.getOrNull()
                            val isValid = handle != null && runCatching { handle.isValid }.getOrDefault(false)
                            errorTracker.onHashFailed(
                                alertHandle = handle,
                                isAlertHandleValid = isValid,
                                pieceIndex = alert.pieceIndex()
                            )
                        }
                    }
                }
            })
        }
        if (!sessionManager.isRunning) {
            sessionManager.start()
            applyBaseStreamingSettings()
        }
        configureNetworkInterfaceBinding()
    }

    private fun applyBaseStreamingSettings() {
        runCatching {
            val pack = SettingsPack()
            // The selected pieces can be complete while the movie is still playing.
            // Keep the session's seed connections usable across window changes.
            pack.setBoolean(settings_pack.bool_types.close_redundant_connections.swigValue(), false)
            pack.isEnableDht = true
            pack.isEnableLsd = true
            pack.dhtBootstrapNodes =
                "dht.libtorrent.org:25401,router.bittorrent.com:6881,router.utorrent.com:6881,dht.transmissionbt.com:6881"
            // Enable protocol encryption so routers/ISPs throttling plain BitTorrent handshakes still connect
            pack.setInteger(
                settings_pack.int_types.out_enc_policy.swigValue(),
                settings_pack.enc_policy.pe_enabled.swigValue()
            )
            pack.setInteger(
                settings_pack.int_types.in_enc_policy.swigValue(),
                settings_pack.enc_policy.pe_enabled.swigValue()
            )
            pack.setInteger(
                settings_pack.int_types.allowed_enc_level.swigValue(),
                settings_pack.enc_level.pe_both.swigValue()
            )
            pack.setBoolean(settings_pack.bool_types.prefer_rc4.swigValue(), true)
            sessionManager.applySettings(pack)
        }
    }

    private suspend fun configureNetworkInterfaceBinding() {
        val status = if (settingsRepository.settings.value.preferDirectTorrentInterface) {
            VpnBypassHelper.resolveDirectPhysicalInterface(appContext)
        } else null
        runCatching {
            var desiredInterface = ""
            if (status != null) {
                when (status) {
                    is DirectInterfaceStatus.DirectBypassReady -> {
                        desiredInterface = status.interfaceName
                        activeEngineModeBadge = "Встроенный (мимо VPN • ${status.interfaceName})"
                    }
                    DirectInterfaceStatus.NoVpnActive -> {
                        activeEngineModeBadge = "Встроенный (напрямую)"
                    }
                    DirectInterfaceStatus.StrictVpnBlocksDirectBind -> {
                        activeEngineModeBadge = "Встроенный (через активный VPN)"
                    }
                }
            } else {
                activeEngineModeBadge = "Встроенный (libtorrent)"
            }

            // Only touch listen/outgoing interfaces if binding actually changed, avoiding socket/DHT resets!
            if (appliedOutgoingInterface == desiredInterface) return
            appliedOutgoingInterface = desiredInterface

            val pack = SettingsPack()
            if (desiredInterface.isNotEmpty()) {
                pack.listenInterfaces("$desiredInterface:0")
                pack.setString(settings_pack.string_types.outgoing_interfaces.swigValue(), desiredInterface)
                sessionManager.applySettings(pack)
            } else if (appliedOutgoingInterface != null) {
                pack.setString(settings_pack.string_types.outgoing_interfaces.swigValue(), "")
                sessionManager.applySettings(pack)
            }
        }
    }

    private fun findOwned(hash: Sha1Hash, folder: File?): TorrentHandle? =
        ownedTorrentHandle(folder, sessionManager.find(hash)?.takeIf { it.isValid }) { it.savePath() }

    private suspend fun isCurrentOperation(token: Long): Boolean {
        return sessionOperationToken.get() == token && currentCoroutineContext().isActive
    }

    suspend fun startTorrentSession(
        topicId: String?,
        title: String,
        magnetUri: String?,
        torrentDownloadUrl: String?,
        refererUrl: String?,
        preferredFileIndex: Int? = null
    ) = withContext(Dispatchers.IO) {
        val token = fileSwitch.withLock {
            ensureActive()
            val id = resetActiveSession(cleanFiles = settingsRepository.settings.value.deleteCacheOnExit)
            enforceStorageBudget()
            ensureSessionStarted()
            id
        }
        if (!isCurrentOperation(token)) return@withContext

        currentTopicId = topicId
        currentTitle = title
        _state.value = TorrentSessionState.ResolvingMetadata(
            title = title,
            sourceLabel = if (!torrentDownloadUrl.isNullOrBlank() && networkManager.hasActiveSession()) {
                "Загрузка .torrent метаданных с RuTracker..."
            } else {
                "Получение метаданных по Magnet / DHT..."
            }
        )

        val ti = resolveTorrentInfo(magnetUri, torrentDownloadUrl, refererUrl)
        if (!isCurrentOperation(token)) return@withContext
        if (ti == null) {
            _state.value = TorrentSessionState.Error(
                "Не удалось получить метаданные раздачи. Проверьте наличие сидов или войдите в аккаунт RuTracker."
            )
            return@withContext
        }

        currentTorrentInfo = ti
        currentInfoHash = ti.infoHashes().best
        val files = extractVideoFiles(ti)
        if (!isCurrentOperation(token)) return@withContext
        if (files.isEmpty()) {
            _state.value = TorrentSessionState.Error("В раздаче не найдено видеофайлов для воспроизведения.")
            return@withContext
        }
        currentVideoFiles = files

        when {
            preferredFileIndex != null && files.any { it.index == preferredFileIndex } -> {
                val target = files.first { it.index == preferredFileIndex }
                selectFileAndStream(target)
            }
            files.size == 1 -> {
                selectFileAndStream(files.first())
            }
            else -> {
                _state.value = TorrentSessionState.AwaitingFileSelection(
                    title = title,
                    files = files
                )
            }
        }
    }

    suspend fun selectFileAndStream(videoFile: TorrentVideoFile) = fileSwitch.withLock {
        startFile(videoFile)
    }

    private suspend fun startFile(videoFile: TorrentVideoFile) = withContext(Dispatchers.IO) {
        ensureActive()
        val ti = currentTorrentInfo ?: run {
            _state.value = TorrentSessionState.Error("Сессия торрента устарела. Откройте раздачу заново.")
            return@withContext
        }

        val token: Long
        val previousHash: Sha1Hash?
        val previousSaveDir: File?
        synchronized(sessionLock) {
            if (!isActive || currentTorrentInfo !== ti) return@withContext
            token = sessionOperationToken.incrementAndGet()
            activeWindow = null
            monitorJob?.cancel()
            monitorJob = null
            errorTracker.deactivate()
            localHttpServer.clearStream()
            previousHash = currentInfoHash
            previousSaveDir = currentSaveDir
        }
        ensureSessionStarted()

        // Remove previous handle if switching episodes so we can strictly isolate storage to ONLY this episode
        previousHash?.let { hash ->
            synchronized(sessionLock) {
                if (sessionOperationToken.get() != token) return@withContext
                findOwned(hash, previousSaveDir)?.let { sessionManager.remove(it) }
            }
            for (attempt in 1..50) {
                if (!isCurrentOperation(token)) return@withContext
                if (sessionManager.find(hash)?.isValid != true) break
                delay(50)
            }
        }
        if (!isCurrentOperation(token)) return@withContext

        if (settingsRepository.settings.value.deleteCacheOnExit) {
            previousSaveDir?.deleteRecursively()
        }
        enforceStorageBudget()

        val pieceLen = ti.pieceLength().toLong().coerceAtLeast(16384L)
        val minimum = maxOf(96 * MIB, pieceLen * 5)
        cache.prune(minimum, null)
        if (cache.remaining() < minimum) {
            _state.value = TorrentSessionState.Error("Недостаточно места для буфера. Освободите место или выберите TorrServer.")
            return@withContext
        }
        val sessionFolder = File(rootCacheDir, "stream_${UUID.randomUUID()}").apply { mkdirs() }
        synchronized(sessionLock) {
            if (!isActive || sessionOperationToken.get() != token) {
                runCatching { sessionFolder.deleteRecursively() }
                return@withContext
            }
            currentSaveDir = sessionFolder
        }

        // Ignore ALL files except the chosen movie/episode (critical for 8 GB Xiaomi Mi Box S!)
        val priorities = Priority.array(Priority.IGNORE, ti.numFiles())
        if (videoFile.index in priorities.indices) {
            priorities[videoFile.index] = Priority.TOP_PRIORITY
        }

        val hash = ti.infoHashes().best
        synchronized(sessionLock) {
            if (!isActive || sessionOperationToken.get() != token) {
                sessionFolder.deleteRecursively()
                return@withContext
            }
            sessionManager.download(ti, sessionFolder, null, priorities, null, torrent_flags_t())
            currentInfoHash = hash
        }

        var handle: TorrentHandle? = null
        for (attempt in 1..60) {
            if (!isCurrentOperation(token)) {
                runCatching {
                    findOwned(hash, sessionFolder)?.let { sessionManager.remove(it) }
                }
                runCatching { sessionFolder.deleteRecursively() }
                return@withContext
            }
            handle = findOwned(hash, sessionFolder)
            if (handle?.isValid == true) break
            delay(50)
        }
        val validHandle = handle?.takeIf { it.isValid } ?: run {
            runCatching { sessionFolder.deleteRecursively() }
            if (isCurrentOperation(token)) {
                _state.value = TorrentSessionState.Error("Не удалось инициализировать поток libtorrent.")
            }
            return@withContext
        }

        // Inject public UDP/HTTP/HTTPS backup trackers even when loaded via .torrent (dl.php) & trigger immediate DHT announce!
        injectExtraTrackersAndAnnounce(validHandle)

        val fs = ti.files()
        val fileOffset = fs.fileOffset(videoFile.index)
        val fileSize = fs.fileSize(videoFile.index)
        val firstPiece = (fileOffset / pieceLen).toInt()
        val lastPiece = ((fileOffset + (fileSize - 1L).coerceAtLeast(0L)) / pieceLen).toInt()

        val bookmark = settingsRepository.history.value.firstOrNull {
            it.release.topicId == currentTopicId && it.lastFileIndex == videoFile.index && it.resumePosition() > 0L
        }
        val resume = bookmark != null
        val hints = bookmark?.let {
            resumePieces(fileSize, fileOffset, pieceLen, it.resumePosition(), it.durationMs)
        } ?: IntRange.EMPTY
        val ceiling = settingsRepository.settings.value.prebufferMb
        val opening = OpeningPlan.create(fileSize, fileOffset, pieceLen, ceiling, resume)
        val openingEnd = (firstPiece + opening.pieces - 1).coerceAtMost(lastPiece)

        val window = DownloadWindow(
            ti, videoFile.index, firstPiece, lastPiece, openingEnd, pieceLen, sessionFolder, priorities, hints
        )

        val sessionId = UUID.randomUUID().toString().take(8)

        val bridge = object : PieceAvailabilityBridge {
            override val sessionId: String = sessionId
            override val targetFile: File get() = window.file
            override val fileLength: Long = fileSize
            override val fileTorrentOffset: Long = fileOffset
            override val pieceLength: Long = pieceLen
            override val fileName: String = videoFile.name

            override fun hasPiece(pieceIndex: Int): Boolean {
                if (activeWindow !== window || window.rotating) return false
                val h = sessionManager.find(hash) ?: return false
                return h.isValid && h.havePiece(pieceIndex)
            }

            override val readers = ReaderOrder()
            override fun onReadRequest(fileByteOffset: Long, reader: Long): Boolean {
                if (activeWindow !== window) return false
                val target = ((fileOffset + fileByteOffset.coerceAtLeast(0L)) / pieceLen).toInt()
                synchronized(window) {
                    if (!readers.current(reader)) return hasPiece(target)
                    val h = sessionManager.find(hash) ?: return true
                    if (h.isValid) window.prioritize(h, target)
                }
                return true
            }

            override fun onPieceReady(fileByteOffset: Long, reader: Long) {
                if (readers.current(reader)) onReadRequest(fileByteOffset, reader)
            }

            override fun flushDiskCache() {
                val h = sessionManager.find(hash) ?: return
                if (h.isValid) {
                    runCatching { h.flushCache() }
                }
            }
        }

        val activated = synchronized(sessionLock) {
            if (!isActive || sessionOperationToken.get() != token) {
                false
            } else {
                window.generationId = errorTracker.activate(
                    handle = validHandle,
                    openingPieces = firstPiece..openingEnd,
                    saveDirName = sessionFolder.name
                )
                activeWindow = window
                // Keep a low-priority runway queued while verifying the opening.
                window.prioritize(validHandle, firstPiece, opening = true)
                val streamUrl = localHttpServer.registerStream(bridge)
                startMonitoringProgress(
                    window = window,
                    hash = hash,
                    videoFile = videoFile,
                    streamUrl = streamUrl,
                    firstPiece = firstPiece,
                    lastPiece = lastPiece,
                    pieceLen = pieceLen,
                    opening = opening, fileOffset = fileOffset, ceiling = ceiling, resume = resume
                )
                true
            }
        }
        if (!activated) {
            runCatching { if (validHandle.isValid) sessionManager.remove(validHandle) }
            runCatching { sessionFolder.deleteRecursively() }
            return@withContext
        }
    }

    private fun injectExtraTrackersAndAnnounce(handle: TorrentHandle) {
        runCatching {
            val existing = handle.trackers().map { it.url().lowercase() }.toHashSet()
            for (tr in EXTRA_TRACKERS) {
                if (tr.lowercase() !in existing) {
                    handle.addTracker(AnnounceEntry(tr))
                }
            }
            handle.resume()
            handle.forceDHTAnnounce()
            handle.forceLSDAnnounce()
            handle.forceReannounce()
        }
    }

    // A generation owns one libtorrent handle and one directory. Never punch holes
    // in verified pieces: libtorrent would still report those bytes as available.
    private inner class DownloadWindow(
        val info: TorrentInfo, fileIndex: Int, val first: Int, val last: Int, val openingEnd: Int,
        val length: Long, dir: File, val priorities: Array<Priority>, val hints: IntRange
    ) {
        private val path = info.files().filePath(fileIndex)
        @Volatile var file = File(dir, path)
        @Volatile var rotating = false
        @Volatile var pending: Int? = null
        @Volatile var generationId: Long = 0L
        private var budget = PieceBudget(cache.remaining() - 8 * MIB, length)
        private var starting = true
        private var lastRead = -1
        private var canExpand = false
        private var waitingFor = -1
        private var previous = -1
        private var retry = PieceRetry()
        private var lastDiscovery = android.os.SystemClock.elapsedRealtime()

        @Synchronized fun discover(handle: TorrentHandle, now: Long) {
            if (rotating || !handle.isValid || now - lastDiscovery < 12_000L) return
            lastDiscovery = now
            runCatching {
                handle.forceDHTAnnounce()
                handle.forceReannounce()
            }
        }

        @Synchronized fun expandIfReady(handle: TorrentHandle) {
            if (!canExpand || rotating || pending != null || waitingFor >= 0 || !handle.isValid) return
            if (lastRead < 0 || !PieceWindow.hasRunway(lastRead, last, length, handle::havePiece)) return
            // Only refill once per narrow window. Never move past the actual reader.
            prioritize(handle, lastRead, refill = true)
        }

        @Synchronized fun prioritize(handle: TorrentHandle, requested: Int, opening: Boolean = false, refill: Boolean = false) {
            if (rotating || !handle.isValid) return
            val anchor = requested.coerceIn(first, last)
            val cached = handle.havePiece(anchor)
            if (!budget.reserve(anchor)) {
                if (!cached) pending = anchor
                return
            }
            pending = null
            val now = android.os.SystemClock.elapsedRealtime()
            val stalled = retry.due(if (cached) -1 else anchor, now)
            // A container index probe must not evict playback data even on a cache miss.
            if (anchor == last && previous >= 0) {
                if (!cached) handle.setPieceDeadline(last, 60, deadline_flags_t())
                if (stalled) discover(handle, now)
                return
            }
            val sequential = !starting && lastRead >= 0 && anchor == lastRead + 1
            if (anchor > openingEnd) starting = false
            lastRead = anchor
            val waiting = !opening && !cached
            // A sequential cache miss is not a seek. Keep the existing download
            // queue and promote the next block rather than cancelling in-flight data.
            if (waiting && sequential && previous >= 0 && anchor - previous in 1..2) {
                waitingFor = anchor
                handle.setPieceDeadline(anchor, 0, deadline_flags_t())
                return
            }
            if (waiting && waitingFor == anchor) {
                if (stalled) {
                    handle.setPieceDeadline(anchor, 0, deadline_flags_t())
                    discover(handle, now)
                }
                return
            }
            val leavingOpening = previous <= openingEnd && anchor > openingEnd && !hints.isEmpty()
            if (!refill && !waiting && waitingFor < 0 && previous >= 0 && anchor - previous in 0..2 && !leavingOpening) return
            waitingFor = if (waiting) anchor else -1
            val warmStart = starting && !hints.isEmpty()
            val runway = !opening && !waiting && !warmStart &&
                PieceWindow.hasRunway(anchor, last, length, handle::havePiece)
            val plan = PieceWindow.plan(anchor, last, length, budget,
                if (opening || warmStart) openingEnd else null, waiting, runway)
            val priorities = Priority.array(Priority.IGNORE, info.numPieces())
            plan.tail?.let { priorities[it] = Priority.DEFAULT }
            for (p in plan.range) {
                priorities[p] = when {
                    p in plan.urgent -> Priority.TOP_PRIORITY
                    !runway -> Priority.LOW
                    else -> Priority.DEFAULT
                }
            }
            if (warmStart) {
                for (p in hints) {
                    if (p !in plan.urgent && budget.reserve(p)) priorities[p] = Priority.SIX
                }
            }
            // Never install a temporary "all wanted pieces complete" selection.
            handle.clearPieceDeadlines()
            handle.prioritizePieces(priorities)
            val flags = deadline_flags_t()
            for (p in plan.urgent) {
                if (!handle.havePiece(p)) handle.setPieceDeadline(p, 60 + (p - anchor) * 150, flags)
            }
            // Start the neighbour in parallel while the player waits for the anchor.
            if (waiting && anchor < plan.range.last && !handle.havePiece(anchor + 1)) {
                handle.setPieceDeadline(anchor + 1, 650, flags)
            }
            // Fetch the container cues early. A probe for them would otherwise
            // serialize two network waits before a seek can even be issued.
            plan.tail?.takeIf { it !in plan.urgent && !handle.havePiece(it) && (opening || warmStart) }
                ?.let { handle.setPieceDeadline(it, 500, flags) }
            canExpand = !opening && !waiting && !warmStart && !runway && plan.range.last < last
            previous = if (opening) -1 else anchor
        }

        suspend fun rotate(old: TorrentHandle, hash: Sha1Hash, anchor: Int): Boolean {
            val folder = synchronized(sessionLock) {
                if (activeWindow !== this) return false
                synchronized(this) {
                    if (pending != anchor) return true
                    rotating = true
                }
                errorTracker.deactivate()
                sessionManager.remove(old)
                currentSaveDir ?: return false
            }
            for (attempt in 1..50) {
                if (sessionManager.find(hash)?.isValid != true) break
                delay(100)
            }
            if (sessionManager.find(hash)?.isValid == true) return false
            folder.deleteRecursively()
            val minimum = maxOf(96 * MIB, length * 5)
            val nextDir = synchronized(sessionLock) {
                if (activeWindow !== this) return false
                cache.prune(minimum, null)
                if (cache.remaining() < minimum) return false
                val next = File(rootCacheDir, "stream_${UUID.randomUUID()}")
                if (!next.mkdirs()) return false
                currentSaveDir = next
                file = File(next, path)
                budget = PieceBudget(cache.remaining() - 8 * MIB, length)
                starting = false
                lastRead = -1
                canExpand = false
                waitingFor = -1
                previous = -1
                retry = PieceRetry()
                sessionManager.download(info, next, null, priorities, null, torrent_flags_t())
                next
            }
            for (attempt in 1..50) {
                val next = findOwned(hash, nextDir)
                if (next != null && next.isValid) {
                    if (activeWindow !== this) {
                        runCatching { sessionManager.remove(next) }
                        runCatching { nextDir.deleteRecursively() }
                        return false
                    }
                    injectExtraTrackersAndAnnounce(next)
                    val activated = synchronized(sessionLock) {
                        if (activeWindow !== this) {
                            false
                        } else {
                            synchronized(this) {
                                generationId = errorTracker.activate(
                                    handle = next,
                                    openingPieces = first..openingEnd,
                                    saveDirName = nextDir.name
                                )
                                pending = null
                                rotating = false
                                prioritize(next, anchor)
                                android.util.Log.i("RuCinemaStream", "Cache rotation complete")
                            }
                            true
                        }
                    }
                    if (!activated) {
                        runCatching { if (next.isValid) sessionManager.remove(next) }
                        runCatching { nextDir.deleteRecursively() }
                        return false
                    }
                    return true
                }
                delay(100)
            }
            return false
        }
    }

    private fun startMonitoringProgress(
        window: DownloadWindow,
        hash: Sha1Hash,
        videoFile: TorrentVideoFile,
        streamUrl: String,
        firstPiece: Int,
        lastPiece: Int,
        pieceLen: Long,
        opening: OpeningPlan, fileOffset: Long, ceiling: Int, resume: Boolean
    ) {
        monitorJob = scope.launch {
            var isReady = false
            var target = opening
            var extraUntil: Long? = null
            var noPeersSince: Long? = null
            var lastHashFailureCount = 0
            var peakBufferedBytes = 0L
            val checkEnd = (firstPiece + opening.pieces - 1).coerceAtMost(lastPiece)
            val requiredOpeningPieces = (checkEnd - firstPiece + 1).coerceAtLeast(1)

            while (isActive && activeWindow === window) {
                val h = synchronized(sessionLock) {
                    if (activeWindow === window) sessionManager.find(hash) else null
                }
                if (h == null || !h.isValid) break

                val errorState = errorTracker.snapshot(window.generationId)
                if (!errorState.isActive) break

                val diskErr = errorState.fatalFileError
                if (diskErr != null) {
                    h.pause()
                    _state.value = TorrentSessionState.Error(diskErr)
                    break
                }
                if (!isReady && errorState.openingHashLimitExceeded) {
                    h.pause()
                    _state.value = TorrentSessionState.Error(
                        "Ошибка проверки хеша начальных кусков торрента ($OPENING_HASH_FAILURE_LIMIT попытки). Возможно, повреждён кэш диска или раздача — попробуйте другой релиз или очистите кэш."
                    )
                    break
                }

                val pending = window.pending
                if (pending != null && isReady) {
                    val rotated = try {
                        window.rotate(h, hash, pending)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        false
                    }
                    if (rotated) {
                        lastHashFailureCount = 0
                        continue
                    }
                    if (!isActive || activeWindow !== window) break
                    _state.value = TorrentSessionState.Error("Не удалось обновить буфер. Проверьте свободное место.")
                    break
                }
                if (cache.full()) {
                    h.pause()
                    _state.value = TorrentSessionState.Error("Загрузка остановлена для защиты накопителя. Освободите место или выберите TorrServer.")
                    break
                }
                if (isReady) window.expandIfReady(h)
                val status = h.status()
                var readyOpeningPieces = 0
                if (!isReady) {
                    for (p in firstPiece..checkEnd) if (h.havePiece(p)) readyOpeningPieces++
                }

                if (status.numPeers() == 0 && status.numSeeds() == 0) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (noPeersSince == null) noPeersSince = now
                    window.discover(h, now)
                } else {
                    noPeersSince = null
                }

                if (!isReady && readyOpeningPieces >= requiredOpeningPieces) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (extraUntil == null) {
                        window.prioritize(h, firstPiece)
                        if (!resume) {
                            target = opening.adaptive(videoFile.sizeBytes, fileOffset, pieceLen, ceiling,
                                status.downloadPayloadRate().toLong(), status.numPeers())
                        }
                        extraUntil = now + 5000L
                    }
                    for (i in requiredOpeningPieces until target.pieces) {
                        if (h.havePiece(firstPiece + i)) readyOpeningPieces++
                    }
                    val extraReady = readyOpeningPieces == target.pieces
                    isReady = extraReady || now >= extraUntil
                    if (isReady && !extraReady) target = opening
                }
                val targetBytes = target.bytes
                // Only count blocks from the opening range. Keep progress monotonic during SHA-1 piece verification
                // unless an actual HashFailedAlert resets the piece.
                val smoothBufferedBytes = if (isReady) targetBytes else {
                    val partial = h.getDownloadQueue().sumOf { part ->
                        val index = part.pieceIndex()
                        if (index in firstPiece until (firstPiece + target.pieces) && !h.havePiece(index)) {
                            pieceLen * part.finished() / part.blocksInPiece().coerceAtLeast(1)
                        } else 0L
                    }
                    val currentBytes = (readyOpeningPieces * pieceLen + partial - fileOffset % pieceLen)
                        .coerceIn(0L, targetBytes * 99 / 100)
                    if (errorState.openingHashFailures > lastHashFailureCount) {
                        lastHashFailureCount = errorState.openingHashFailures
                        peakBufferedBytes = readyOpeningPieces * pieceLen
                    }
                    if (currentBytes > peakBufferedBytes) {
                        peakBufferedBytes = currentBytes
                    }
                    peakBufferedBytes
                }

                val liveStats = LiveStreamStats(
                    downloadSpeedBytes = status.downloadPayloadRate().toLong(),
                    uploadSpeedBytes = status.uploadPayloadRate().toLong(),
                    peers = status.numPeers(),
                    seeds = maxOf(status.numSeeds(), status.listSeeds()),
                    bufferedBytes = smoothBufferedBytes,
                    targetBufferBytes = targetBytes,
                    fileDownloadedBytes = status.totalWantedDone(),
                    fileTotalBytes = videoFile.sizeBytes,
                    engineName = activeEngineModeBadge,
                    stalledNoPeersSeconds = noPeersSince?.let { ((android.os.SystemClock.elapsedRealtime() - it) / 1000).toInt() } ?: 0
                )


                val nextState = if (isReady) {
                    TorrentSessionState.Ready(
                        title = currentTitle,
                        file = videoFile,
                        allFiles = currentVideoFiles,
                        streamUrl = streamUrl,
                        stats = liveStats
                    )
                } else {
                    TorrentSessionState.Buffering(
                        title = currentTitle,
                        file = videoFile,
                        streamUrl = streamUrl,
                        stats = liveStats
                    )
                }

                synchronized(sessionLock) {
                    if (activeWindow === window && isActive) _state.value = nextState
                }
                delay(if (isReady) 1000L else 300L)
            }
        }
    }

    private suspend fun resolveTorrentInfo(
        magnetUri: String?,
        torrentDownloadUrl: String?,
        refererUrl: String?
    ): TorrentInfo? {
        // Fast path: download .torrent file directly via authenticated RuTracker session (<0.5s!)
        if (!torrentDownloadUrl.isNullOrBlank() && networkManager.hasActiveSession()) {
            runCatching {
                val bytes = networkManager.downloadBytes(torrentDownloadUrl, referer = refererUrl)
                // Verify it's bencoded torrent data ('d8:announce...' starts with 'd') rather than HTML login page
                if (bytes.isNotEmpty() && bytes[0] == 'd'.code.toByte()) {
                    return TorrentInfo.bdecode(bytes)
                }
            }
        }

        // Guest & universal fallback: fetch metadata via Magnet + DHT + public trackers
        if (!magnetUri.isNullOrBlank()) {
            val boostedMagnet = enrichMagnetWithTrackers(magnetUri)
            val tempMetaDir = File(rootCacheDir, "magnet_meta").apply { mkdirs() }
            val data = sessionManager.fetchMagnet(boostedMagnet, 45, tempMetaDir)
            if (data != null && data.isNotEmpty()) {
                return runCatching { TorrentInfo.bdecode(data) }.getOrNull()
            }
        }
        return null
    }

    private fun extractVideoFiles(ti: TorrentInfo): List<TorrentVideoFile> {
        val fs: FileStorage = ti.files()
        val raw = buildList {
            for (i in 0 until fs.numFiles()) {
                val relPath = fs.filePath(i)
                val name = fs.fileName(i)
                val size = fs.fileSize(i)
                add(
                    TorrentVideoFile(
                        index = i,
                        name = name,
                        relativePath = relPath,
                        sizeBytes = size,
                        episodeLabel = EpisodeNameParser.extractEpisodeLabel(relPath)
                    )
                )
            }
        }
        return EpisodeNameParser.filterAndSortVideoFiles(raw)
    }

    private fun enrichMagnetWithTrackers(magnet: String): String {
        val sb = StringBuilder(magnet.trim())
        for (tr in EXTRA_TRACKERS) {
            if (!magnet.contains(tr, ignoreCase = true)) {
                sb.append("&tr=").append(URLEncoder.encode(tr, "UTF-8"))
            }
        }
        return sb.toString()
    }

    companion object {
        private val EXTRA_TRACKERS = listOf(
            "http://bt.t-ru.org/ann?magnet",
            "http://bt2.t-ru.org/ann?magnet",
            "http://bt3.t-ru.org/ann?magnet",
            "http://bt4.t-ru.org/ann?magnet",
            "udp://tracker.opentrackr.org:1337/announce",
            "udp://open.stealth.si:80/announce",
            "udp://exodus.desync.com:6969/announce",
            "udp://tracker.torrent.eu.org:451/announce",
            "udp://explodie.org:6969/announce",
            "http://tracker.openbittorrent.com:80/announce",
            "https://tracker.tamersunion.org:443/announce"
        )
    }

    private fun resetActiveSession(cleanFiles: Boolean): Long {
        val token: Long
        val oldFolder: File?
        synchronized(sessionLock) {
            token = sessionOperationToken.incrementAndGet()
            activeWindow = null
            monitorJob?.cancel()
            monitorJob = null
            errorTracker.deactivate()
            localHttpServer.clearStream()
            oldFolder = currentSaveDir
            currentInfoHash?.let { hash ->
                runCatching {
                    if (sessionManager.isRunning) {
                        findOwned(hash, oldFolder)?.let { sessionManager.remove(it) }
                    }
                }
            }
            currentInfoHash = null
            currentSaveDir = null
            currentTorrentInfo = null
            _state.value = TorrentSessionState.Idle
        }
        if (cleanFiles) runCatching { oldFolder?.deleteRecursively() }
        return token
    }

    fun stopActiveDownload(cleanFiles: Boolean = settingsRepository.settings.value.deleteCacheOnExit) {
        resetActiveSession(cleanFiles)
    }

    fun clearAllCache(): Long {
        val bytesBefore = calculateCacheSizeBytes()
        stopActiveDownload(cleanFiles = true)
        runCatching {
            rootCacheDir.listFiles()?.forEach { it.deleteRecursively() }
            legacyExternalCacheDir?.deleteRecursively()
        }
        return bytesBefore
    }

    fun calculateCacheSizeBytes(): Long = cache.size()

    private fun enforceStorageBudget() {
        legacyExternalCacheDir?.takeIf { it.exists() }?.deleteRecursively()
        cache.prune(0, currentSaveDir)
    }
}
