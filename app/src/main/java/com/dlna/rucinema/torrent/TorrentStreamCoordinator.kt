package com.dlna.rucinema.torrent

import android.content.Context
import com.dlna.rucinema.data.SettingsRepository
import com.dlna.rucinema.data.model.StreamEngineMode
import com.dlna.rucinema.data.model.TorrentVideoFile
import com.dlna.rucinema.network.NetworkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// Never hold the launch lock across network I/O. Both success and failure
// must still belong to the current launch when published.
internal suspend fun <T> resolveTorrServer(
    lock: Any,
    owner: () -> Job?,
    resolve: suspend () -> T,
    publish: (Result<T>) -> Unit
) {
    val job = currentCoroutineContext().job
    val result = try {
        Result.success(resolve())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }
    synchronized(lock) {
        if (job.isActive && owner() === job) publish(result)
    }
}

class TorrentStreamCoordinator(
    private val appContext: Context,
    private val settingsRepository: SettingsRepository,
    networkManager: NetworkManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val builtInEngine = BuiltInTorrentEngine(appContext, settingsRepository, networkManager)
    val torrServerClient = TorrServerClient(settingsRepository)

    private val _state = MutableStateFlow<TorrentSessionState>(TorrentSessionState.Idle)
    val state: StateFlow<TorrentSessionState> = _state.asStateFlow()

    private val launchLock = Any()
    private var activeLaunchJob: Job? = null
    private var torrServerMonitorJob: Job? = null
    private var activeTorrServerHash: String? = null
    private var activeTorrServerFiles: List<TorrentVideoFile> = emptyList()
    private var activeTitle: String = ""

    init {
        // Mirror built-in engine states whenever BUILT_IN mode is active
        scope.launch {
            builtInEngine.state.collect { engineState ->
                if (settingsRepository.settings.value.streamEngineMode == StreamEngineMode.BUILT_IN) {
                    _state.value = engineState
                }
            }
        }
    }

    fun startStream(
        title: String,
        magnetUri: String?,
        torrentDownloadUrl: String?,
        posterUrl: String?,
        refererUrl: String?,
        topicId: String? = null,
        preferredFileIndex: Int? = null
    ) {
        if (magnetUri.isNullOrBlank() && torrentDownloadUrl.isNullOrBlank()) {
            _state.value = TorrentSessionState.Error(
                "В этой раздаче не найдена Magnet-ссылка. Авторизуйтесь в настройках RuTracker."
            )
            return
        }

        TorrentStreamService.start(appContext, title)
        val mode = settingsRepository.settings.value.streamEngineMode

        synchronized(launchLock) {
            activeLaunchJob?.cancel()
            activeTitle = title
            activeTorrServerHash = null
            activeTorrServerFiles = emptyList()
            torrServerMonitorJob?.cancel()
            torrServerMonitorJob = null
            activeLaunchJob = scope.launch {
                if (mode == StreamEngineMode.TORRSERVER) {
                    startViaTorrServer(
                        title = title,
                        link = magnetUri ?: torrentDownloadUrl.orEmpty(),
                        posterUrl = posterUrl,
                        preferredFileIndex = preferredFileIndex
                    )
                } else {
                    builtInEngine.startTorrentSession(
                        topicId = topicId,
                        title = title,
                        magnetUri = magnetUri,
                        torrentDownloadUrl = torrentDownloadUrl,
                        refererUrl = refererUrl,
                        preferredFileIndex = preferredFileIndex
                    )
                }
            }
        }
    }

    fun selectEpisodeOrFile(file: TorrentVideoFile) {
        val mode = settingsRepository.settings.value.streamEngineMode
        synchronized(launchLock) {
            activeLaunchJob?.cancel()
            activeLaunchJob = scope.launch {
                if (mode == StreamEngineMode.TORRSERVER) {
                    synchronized(launchLock) {
                        if (!isActive) return@launch
                        val hash = activeTorrServerHash ?: return@launch
                        launchTorrServerFile(hash, file)
                    }
                } else {
                    builtInEngine.selectFileAndStream(file)
                }
            }
        }
    }

    private suspend fun startViaTorrServer(
        title: String,
        link: String,
        posterUrl: String?,
        preferredFileIndex: Int?
    ) {
        val job = currentCoroutineContext().job
        synchronized(launchLock) {
            if (job !== activeLaunchJob || !job.isActive) return
            _state.value = TorrentSessionState.ResolvingMetadata(
                title = title,
                sourceLabel = "Подключение к TorrServer (${settingsRepository.settings.value.torrServerUrl})..."
            )
        }
        resolveTorrServer(launchLock, { activeLaunchJob }, {
            torrServerClient.addAndResolveFiles(link, title, posterUrl)
        }) { response ->
            val result = response.getOrElse {
                _state.value = TorrentSessionState.Error(it.localizedMessage ?: "Не удалось подключиться к TorrServer")
                return@resolveTorrServer
            }
            activeTorrServerHash = result.hash
            activeTorrServerFiles = result.files

            when {
                preferredFileIndex != null && result.files.any { it.index == preferredFileIndex } -> {
                    val target = result.files.first { it.index == preferredFileIndex }
                    launchTorrServerFile(result.hash, target)
                }
                result.files.size == 1 -> {
                    launchTorrServerFile(result.hash, result.files.first())
                }
                else -> {
                    _state.value = TorrentSessionState.AwaitingFileSelection(
                        title = title,
                        files = result.files
                    )
                }
            }
        }
    }

    private fun launchTorrServerFile(hash: String, file: TorrentVideoFile) {
        torrServerMonitorJob?.cancel()
        val streamUrl = try {
            torrServerClient.buildStreamUrl(hash, file)
        } catch (error: IllegalArgumentException) {
            _state.value = TorrentSessionState.Error(error.message ?: "Проверьте адрес TorrServer")
            return
        }

        _state.value = TorrentSessionState.Ready(
            title = activeTitle,
            file = file,
            allFiles = activeTorrServerFiles,
            streamUrl = streamUrl,
            stats = LiveStreamStats(engineName = "TorrServer (ОЗУ)")
        )

        torrServerMonitorJob = scope.launch {
            while (isActive) {
                delay(1500)
                val stats = torrServerClient.getLiveStats(hash, file.sizeBytes) ?: continue
                synchronized(launchLock) {
                    val current = _state.value
                    if (isActive && current is TorrentSessionState.Ready && current.streamUrl == streamUrl) {
                        _state.value = current.copy(stats = stats)
                    }
                }
            }
        }
    }

    fun stopSession() {
        synchronized(launchLock) {
            activeLaunchJob?.cancel()
            activeLaunchJob = null
            torrServerMonitorJob?.cancel()
            torrServerMonitorJob = null
        }
        activeTorrServerHash?.let { hash ->
            scope.launch { torrServerClient.dropTorrent(hash) }
        }
        activeTorrServerHash = null

        builtInEngine.stopActiveDownload(cleanFiles = settingsRepository.settings.value.deleteCacheOnExit)
        _state.value = TorrentSessionState.Idle
        TorrentStreamService.stop(appContext)
    }

    fun clearLocalCache(): Long = builtInEngine.clearAllCache()

    fun getLocalCacheBytes(): Long = builtInEngine.calculateCacheSizeBytes()
}
