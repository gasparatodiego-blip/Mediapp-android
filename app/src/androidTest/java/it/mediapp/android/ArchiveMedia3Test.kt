package it.mediapp.android

import android.graphics.ImageFormat
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class ArchiveMedia3Test {
    @Test fun publicCatalogFixtureRendersVideoAndAdvances() {
        val client = CatalogJourneyTest.fixtureClient()
        val providers = publicSearchProviders(client)
        val video = runBlocking {
            val source = SavedSource("https://archive.org/details/prelinger")
            val item = SearchCoordinator(providers).browse(source).results.single()
            val discovery = CatalogMediaResolver(providers).resolve(item.pageUrl) as MediaResolution.Candidates
            DirectMediaResolver(client).resolve(discovery.urls.single()) as MediaResolution.Video
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val rendered = CountDownLatch(1)
        val error = AtomicReference<PlaybackException?>()
        val reader = ImageReader.newInstance(160, 90, ImageFormat.PRIVATE, 3)
        reader.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, Handler(Looper.getMainLooper()))
        var player: ExoPlayer? = null
        try {
            instrumentation.runOnMainSync {
                player = ExoPlayer.Builder(instrumentation.targetContext).build().apply {
                    trackSelectionParameters = trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                        .build()
                    setVideoSurface(reader.surface)
                    addListener(object : Player.Listener {
                        override fun onRenderedFirstFrame() = rendered.countDown()
                        override fun onPlayerError(playbackError: PlaybackException) {
                            error.set(playbackError)
                            rendered.countDown()
                        }
                    })
                    setMediaSource(createMediaSource(video, client))
                    prepare()
                    play()
                }
            }
            assertTrue("Media3 did not render a frame", rendered.await(45, TimeUnit.SECONDS))
            error.get()?.let { throw AssertionError("Media3 failed while playing the archive fixture", it) }
            val deadline = SystemClock.elapsedRealtime() + 10_000
            var position = 0L
            while (position <= 250 && SystemClock.elapsedRealtime() < deadline) {
                instrumentation.runOnMainSync { position = requireNotNull(player).currentPosition }
                if (position <= 250) Thread.sleep(100)
            }
            assertTrue("Video position did not advance: $position", position > 250)
        } finally {
            instrumentation.runOnMainSync { player?.release() }
            reader.close()
            client.dispatcher.executorService.shutdown()
        }
    }
}
