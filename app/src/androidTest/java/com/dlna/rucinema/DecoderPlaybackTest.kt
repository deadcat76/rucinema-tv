package com.dlna.rucinema

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@UnstableApi
class DecoderPlaybackTest {
    @Test fun ac3WithVideo() = play("ac3")
    @Test fun eac3WithVideo() = play("eac3")

    private fun play(codec: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val clip = File.createTempFile("decoder", ".mkv", instrumentation.targetContext.cacheDir)
        try {
            instrumentation.context.assets.open("test-$codec.mkv").use { input ->
                clip.outputStream().use { input.copyTo(it) }
            }
            assertTrue("FFmpeg JNI missing", FfmpegLibrary.isAvailable())
            val finished = CountDownLatch(1)
            var failure: PlaybackException? = null
            var decoder = ""
            var audioBuffers = 0
            var videoFrames = 0
            lateinit var player: ExoPlayer
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    // Force the extension in this test even if the device has a hardware decoder.
                    val factory = DefaultRenderersFactory(activity)
                        .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                    player = ExoPlayer.Builder(activity, factory).build()
                    activity.setContentView(PlayerView(activity).apply { this.player = player })
                    player.addAnalyticsListener(object : AnalyticsListener {
                        override fun onAudioDecoderInitialized(
                            eventTime: AnalyticsListener.EventTime, decoderName: String,
                            initializedTimestampMs: Long, initializationDurationMs: Long
                        ) {
                            decoder = decoderName
                        }
                    })
                    player.addListener(object : Player.Listener {
                        override fun onPlayerError(error: PlaybackException) {
                            failure = error
                            finished.countDown()
                        }

                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_ENDED) {
                                audioBuffers = player.audioDecoderCounters?.renderedOutputBufferCount ?: 0
                                videoFrames = player.videoDecoderCounters?.renderedOutputBufferCount ?: 0
                                finished.countDown()
                            }
                        }
                    })
                    player.setMediaItem(MediaItem.fromUri(Uri.fromFile(clip)))
                    player.prepare()
                    player.play()
                }
                try {
                    assertTrue("Playback timed out: $codec", finished.await(20, TimeUnit.SECONDS))
                    failure?.let { throw it }
                    assertTrue("Unexpected decoder: $decoder", decoder.contains("ffmpeg", ignoreCase = true))
                    assertTrue("No audio buffers for $codec", audioBuffers > 0)
                    assertTrue("No video frames for $codec", videoFrames > 0)
                } finally {
                    scenario.onActivity { player.release() }
                }
            }
        } finally {
            clip.delete()
        }
    }
}
