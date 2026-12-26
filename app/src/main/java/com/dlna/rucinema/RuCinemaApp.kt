package com.dlna.rucinema

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.dlna.rucinema.data.RuTrackerRepository
import com.dlna.rucinema.data.SettingsRepository
import com.dlna.rucinema.network.NetworkManager
import com.dlna.rucinema.torrent.TorrentStreamCoordinator

class RuCinemaApp : Application(), ImageLoaderFactory {

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var networkManager: NetworkManager
        private set

    lateinit var ruTrackerRepository: RuTrackerRepository
        private set

    lateinit var streamCoordinator: TorrentStreamCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(this)
        networkManager = NetworkManager(this, settingsRepository)
        ruTrackerRepository = RuTrackerRepository(this, networkManager, settingsRepository)
        streamCoordinator = TorrentStreamCoordinator(this, settingsRepository, networkManager)
    }

    override fun newImageLoader(): ImageLoader {
        // Delegates every poster/screenshot HTTP call dynamically to NetworkManager's proxy-aware OkHttpClient
        return ImageLoader.Builder(this)
            .callFactory { request -> networkManager.getClient().newCall(request) }
            .crossfade(false)
            .build()
    }
}
