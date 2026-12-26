package com.dlna.rucinema.torrent

import android.content.Context
import android.os.StatFs
import com.dlna.rucinema.data.SettingsRepository
import com.dlna.rucinema.data.model.TorrentVideoFile
import com.dlna.rucinema.network.DirectInterfaceStatus
import com.dlna.rucinema.network.NetworkManager
import com.dlna.rucinema.network.VpnBypassHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.libtorrent4j.AnnounceEntry
import org.libtorrent4j.FileStorage
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.swig.deadline_flags_t
import org.libtorrent4j.swig.settings_pack
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File
import java.net.URLEncoder
import java.util.UUID
import kotlin.math.abs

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

    private val sessionManager = SessionManager()
    private val localHttpServer = LocalTorrentHttpServer()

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
    private var currentTitle: String = ""

    @Volatile
    private var lastDeadlineAnchorPiece: Int = -1000

    @Volatile
    private var activeEngineModeBadge: String = "Встроенный (libtorrent)"

    @Volatile
    private var appliedOutgoingInterface: String? = null

    private var monitorJob: Job? = null

    private fun ensureSessionStarted() {
        if (!sessionManager.isRunning) {
            sessionManager.start()
            applyBaseStreamingSettings()
        }
        configureNetworkInterfaceBinding()
    }

    private fun applyBaseStreamingSettings() {
        runCatching {
            val pack = SettingsPack()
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

    private fun configureNetworkInterfaceBinding() {
        runCatching {
            var desiredInterface = ""
            if (settingsRepository.settings.value.preferDirectTorrentInterface) {
                when (val status = VpnBypassHelper.resolveDirectPhysicalInterface(appContext)) {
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

    suspend fun startTorrentSession(
        title: String,
        magnetUri: String?,
        torrentDownloadUrl: String?,
        refererUrl: String?,
        preferredFileIndex: Int? = null
    ) = withContext(Dispatchers.IO) {
        stopActiveDownload(cleanFiles = settingsRepository.settings.value.deleteCacheOnExit)
        enforceStorageBudget()
        ensureSessionStarted()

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
        if (ti == null) {
            _state.value = TorrentSessionState.Error(
                "Не удалось получить метаданные раздачи. Проверьте наличие сидов или войдите в аккаунт RuTracker."
            )
            return@withContext
        }

        currentTorrentInfo = ti
        currentInfoHash = ti.infoHashes().best
        val files = extractVideoFiles(ti)
        if (files.isEmpty()) {
            _state.value = TorrentSessionState.Error("В раздаче не найдено видеофайлов для воспроизведения.")
            return@withContext
        }
        currentVideoFiles = files

        when {
            preferredFileIndex != null -> {
                val target = files.firstOrNull { it.index == preferredFileIndex } ?: files.first()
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

    suspend fun selectFileAndStream(videoFile: TorrentVideoFile) = withContext(Dispatchers.IO) {
        val ti = currentTorrentInfo ?: run {
            _state.value = TorrentSessionState.Error("Сессия торрента устарела. Откройте раздачу заново.")
            return@withContext
        }

        monitorJob?.cancel()
        ensureSessionStarted()

        // Remove previous handle if switching episodes so we can strictly isolate storage to ONLY this episode
        currentInfoHash?.let { hash ->
            sessionManager.find(hash)?.let { existing ->
                if (existing.isValid) {
                    sessionManager.remove(existing)
                }
            }
        }
        if (settingsRepository.settings.value.deleteCacheOnExit) {
            currentSaveDir?.deleteRecursively()
        }
        enforceStorageBudget()

        val sessionFolder = File(rootCacheDir, "stream_${System.currentTimeMillis()}").apply { mkdirs() }
        currentSaveDir = sessionFolder

        // Ignore ALL files except the chosen movie/episode (critical for 8 GB Xiaomi Mi Box S!)
        val priorities = Priority.array(Priority.IGNORE, ti.numFiles())
        if (videoFile.index in priorities.indices) {
            priorities[videoFile.index] = Priority.TOP_PRIORITY
        }

        sessionManager.download(
            ti,
            sessionFolder,
            null,
            priorities,
            null,
            torrent_flags_t()
        )

        val hash = ti.infoHashes().best
        currentInfoHash = hash

        var handle: TorrentHandle? = null
        repeat(30) {
            handle = sessionManager.find(hash)
            if (handle?.isValid == true) return@repeat
            delay(100)
        }
        val validHandle = handle?.takeIf { it.isValid } ?: run {
            _state.value = TorrentSessionState.Error("Не удалось инициализировать поток libtorrent.")
            return@withContext
        }

        // Inject public UDP/HTTP/HTTPS backup trackers even when loaded via .torrent (dl.php) & trigger immediate DHT announce!
        injectExtraTrackersAndAnnounce(validHandle)

        val fs = ti.files()
        val fileOffset = fs.fileOffset(videoFile.index)
        val fileSize = fs.fileSize(videoFile.index)
        val pieceLen = ti.pieceLength().toLong().coerceAtLeast(16384L)
        val firstPiece = (fileOffset / pieceLen).toInt()
        val lastPiece = ((fileOffset + (fileSize - 1L).coerceAtLeast(0L)) / pieceLen).toInt()

        // Prioritize opening pieces + final 2 pieces (MKV Cues / MP4 moov atom)
        lastDeadlineAnchorPiece = -1000
        prioritizeWindow(validHandle, firstPiece, firstPiece, lastPiece, pieceLen)

        val targetDiskFile = File(sessionFolder, fs.filePath(videoFile.index))
        val sessionId = UUID.randomUUID().toString().take(8)

        val bridge = object : PieceAvailabilityBridge {
            override val sessionId: String = sessionId
            override val targetFile: File = targetDiskFile
            override val fileLength: Long = fileSize
            override val fileTorrentOffset: Long = fileOffset
            override val pieceLength: Long = pieceLen
            override val fileName: String = videoFile.name

            override fun hasPiece(pieceIndex: Int): Boolean {
                val h = sessionManager.find(hash) ?: return false
                return h.isValid && h.havePiece(pieceIndex)
            }

            override fun onReadRequest(fileByteOffset: Long) {
                val h = sessionManager.find(hash) ?: return
                if (!h.isValid) return
                val targetPiece = ((fileOffset + fileByteOffset.coerceAtLeast(0L)) / pieceLen).toInt()
                prioritizeWindow(h, targetPiece, firstPiece, lastPiece, pieceLen)
            }

            override fun flushDiskCache() {
                val h = sessionManager.find(hash) ?: return
                if (h.isValid) {
                    runCatching { h.flushCache() }
                }
            }
        }

        val streamUrl = localHttpServer.registerStream(bridge)
        val prebufferTargetBytes = (settingsRepository.settings.value.prebufferMb.coerceIn(8, 64)) * 1024L * 1024L
        // For huge 4K BDRemuxes with 16-64 MB pieces, 1 verified opening piece is already plenty to start playback!
        val minOpeningPieces = if (pieceLen >= 16L * 1024L * 1024L) 1 else 2
        val prebufferPiecesNeeded = ((prebufferTargetBytes + pieceLen - 1L) / pieceLen)
            .toInt()
            .coerceIn(minOpeningPieces, (lastPiece - firstPiece + 1).coerceAtLeast(1))

        startMonitoringProgress(
            hash = hash,
            videoFile = videoFile,
            streamUrl = streamUrl,
            firstPiece = firstPiece,
            lastPiece = lastPiece,
            pieceLen = pieceLen,
            prebufferPiecesNeeded = prebufferPiecesNeeded
        )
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

    private fun prioritizeWindow(
        handle: TorrentHandle,
        anchorPiece: Int,
        fileFirstPiece: Int,
        fileLastPiece: Int,
        pieceLen: Long
    ) {
        if (!handle.isValid) return
        val clampedAnchor = anchorPiece.coerceIn(fileFirstPiece, fileLastPiece)

        if (abs(clampedAnchor - lastDeadlineAnchorPiece) <= 2 && lastDeadlineAnchorPiece >= 0) {
            return
        }
        if (abs(clampedAnchor - lastDeadlineAnchorPiece) > 8) {
            runCatching { handle.clearPieceDeadlines() }
        }
        lastDeadlineAnchorPiece = clampedAnchor

        // Urgent deadline window (~32 MB) + max buffered horizon (~320 MB) so 77 GB BDRemuxes never overflow 8 GB Mi Box S storage!
        val urgentPieces = ((32L * 1024L * 1024L) / pieceLen).toInt().coerceIn(2, 48)
        val horizonPieces = ((320L * 1024L * 1024L) / pieceLen).toInt().coerceIn(urgentPieces + 2, 160)

        val urgentEnd = (clampedAnchor + urgentPieces).coerceAtMost(fileLastPiece)
        val horizonEnd = (clampedAnchor + horizonPieces).coerceAtMost(fileLastPiece)
        val tailStart = (fileLastPiece - 1).coerceAtLeast(fileFirstPiece)

        val defaultDeadlineFlags = deadline_flags_t()
        for (p in clampedAnchor..urgentEnd) {
            val idxOffset = p - clampedAnchor
            handle.piecePriority(p, Priority.TOP_PRIORITY)
            handle.setPieceDeadline(p, 80 + idxOffset * 45, defaultDeadlineFlags)
        }
        for (p in (urgentEnd + 1)..horizonEnd) {
            handle.piecePriority(p, Priority.DEFAULT)
        }
        // Cap far-future pieces to IGNORE until playback advances so huge 50-80 GB remuxes don't fill small disks
        if (horizonEnd + 1 < tailStart) {
            for (p in (horizonEnd + 1) until tailStart) {
                handle.piecePriority(p, Priority.IGNORE)
            }
        }
        // Boost tail 2 pieces for container seek index / duration metadata
        for (tail in tailStart..fileLastPiece) {
            handle.piecePriority(tail, Priority.TOP_PRIORITY)
            handle.setPieceDeadline(tail, 300, defaultDeadlineFlags)
        }
    }

    private fun startMonitoringProgress(
        hash: Sha1Hash,
        videoFile: TorrentVideoFile,
        streamUrl: String,
        firstPiece: Int,
        lastPiece: Int,
        pieceLen: Long,
        prebufferPiecesNeeded: Int
    ) {
        monitorJob = scope.launch {
            var isReady = false
            var zeroPeerTicks = 0
            while (isActive) {
                val h = sessionManager.find(hash)
                if (h == null || !h.isValid) break

                val status = h.status()
                var readyOpeningPieces = 0
                val checkEnd = (firstPiece + prebufferPiecesNeeded - 1).coerceAtMost(lastPiece)
                for (p in firstPiece..checkEnd) {
                    if (h.havePiece(p)) readyOpeningPieces++
                }

                if (status.numPeers() == 0 && status.numSeeds() == 0) {
                    zeroPeerTicks++
                    if (zeroPeerTicks % 10 == 0) {
                        runCatching {
                            h.forceDHTAnnounce()
                            h.forceReannounce()
                        }
                    }
                } else {
                    zeroPeerTicks = 0
                }

                val targetBytes = (prebufferPiecesNeeded.toLong() * pieceLen).coerceAtMost(videoFile.sizeBytes)
                val verifiedOpeningBytes = readyOpeningPieces.toLong() * pieceLen
                // Use totalWantedDone() for smooth byte-by-byte progress even while a large 32 MB 4K piece is in flight!
                val smoothBufferedBytes = maxOf(
                    verifiedOpeningBytes,
                    status.totalWantedDone().coerceAtMost((targetBytes * 92L) / 100L)
                ).coerceAtMost(videoFile.sizeBytes)

                val liveStats = LiveStreamStats(
                    downloadSpeedBytes = status.downloadPayloadRate().toLong(),
                    uploadSpeedBytes = status.uploadPayloadRate().toLong(),
                    peers = status.numPeers(),
                    seeds = maxOf(status.numSeeds(), status.listSeeds()),
                    bufferedBytes = if (readyOpeningPieces >= prebufferPiecesNeeded) targetBytes else smoothBufferedBytes,
                    targetBufferBytes = targetBytes,
                    fileDownloadedBytes = status.totalWantedDone(),
                    fileTotalBytes = videoFile.sizeBytes,
                    engineName = activeEngineModeBadge,
                    stalledNoPeersSeconds = (zeroPeerTicks * 750) / 1000
                )

                if (!isReady && readyOpeningPieces >= prebufferPiecesNeeded) {
                    isReady = true
                }

                if (isReady) {
                    _state.value = TorrentSessionState.Ready(
                        title = currentTitle,
                        file = videoFile,
                        allFiles = currentVideoFiles,
                        streamUrl = streamUrl,
                        stats = liveStats
                    )
                } else {
                    _state.value = TorrentSessionState.Buffering(
                        title = currentTitle,
                        file = videoFile,
                        streamUrl = streamUrl,
                        stats = liveStats
                    )
                }

                delay(750)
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

    fun stopActiveDownload(cleanFiles: Boolean = settingsRepository.settings.value.deleteCacheOnExit) {
        monitorJob?.cancel()
        monitorJob = null
        localHttpServer.clearStream()

        currentInfoHash?.let { hash ->
            runCatching {
                if (sessionManager.isRunning) {
                    sessionManager.find(hash)?.let { h ->
                        if (h.isValid) sessionManager.remove(h)
                    }
                }
            }
        }
        currentInfoHash = null

        if (cleanFiles) {
            runCatching { currentSaveDir?.deleteRecursively() }
            currentSaveDir = null
        }
        _state.value = TorrentSessionState.Idle
    }

    fun clearAllCache(): Long {
        stopActiveDownload(cleanFiles = true)
        val bytesBefore = calculateCacheSizeBytes()
        runCatching {
            rootCacheDir.listFiles()?.forEach { it.deleteRecursively() }
            legacyExternalCacheDir?.deleteRecursively()
        }
        return bytesBefore
    }

    fun calculateCacheSizeBytes(): Long {
        return rootCacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /**
     * Protects Xiaomi Mi Box S 2nd Gen's 8 GB storage by pruning oldest cache folders
     * whenever cache exceeds configured maxCacheSizeMb or device free storage drops under 700 MB.
     */
    private fun enforceStorageBudget() {
        runCatching {
            legacyExternalCacheDir?.takeIf { it.exists() }?.deleteRecursively()
            val maxBytes = settingsRepository.settings.value.maxCacheSizeMb.coerceAtLeast(512) * 1024L * 1024L
            val children = rootCacheDir.listFiles()
                ?.filter { it.name != "magnet_meta" }
                ?.sortedBy { it.lastModified() }
                .orEmpty()

            var usedBytes = children.sumOf { dir ->
                dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            }
            val freeDeviceBytes = runCatching { StatFs(rootCacheDir.absolutePath).availableBytes }
                .getOrDefault(Long.MAX_VALUE)

            for (dir in children) {
                if (usedBytes <= maxBytes && freeDeviceBytes > 750L * 1024L * 1024L) break
                val dirBytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                if (dir.deleteRecursively()) {
                    usedBytes = (usedBytes - dirBytes).coerceAtLeast(0L)
                }
            }
        }
    }
}
