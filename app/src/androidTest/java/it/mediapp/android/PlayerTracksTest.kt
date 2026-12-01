package it.mediapp.android

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.RunWith
import org.junit.Assert.assertEquals
import org.junit.Test

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class PlayerTracksTest {
    @Test fun optionsUseSupportedIndicesAndKeepTheOriginalGroups() {
        val audio = TrackGroup("audio",
            Format.Builder().setSampleMimeType("audio/mp4a-latm").setLanguage("it").build(),
            Format.Builder().setSampleMimeType("audio/mp4a-latm").setLanguage("en").build())
        val text = TrackGroup("text",
            Format.Builder().setSampleMimeType("text/vtt").setLanguage("it").build())
        val video = TrackGroup("video",
            Format.Builder().setSampleMimeType("video/avc").setHeight(360).build(),
            Format.Builder().setSampleMimeType("video/avc").setHeight(720).build())
        val tracks = Tracks(listOf(
            Tracks.Group(audio, false, intArrayOf(C.FORMAT_UNSUPPORTED_SUBTYPE, C.FORMAT_HANDLED),
                booleanArrayOf(false, true)),
            Tracks.Group(video, true, intArrayOf(C.FORMAT_HANDLED, C.FORMAT_HANDLED),
                booleanArrayOf(true, true)),
            Tracks.Group(text, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false)),
        ))

        assertEquals(listOf(PlayerTrack(audio, 1)), tracks.playableOptions(C.TRACK_TYPE_AUDIO))
        assertEquals(listOf(PlayerTrack(text, 0)), tracks.playableOptions(C.TRACK_TYPE_TEXT))
        assertEquals(listOf(PlayerTrack(video, 0), PlayerTrack(video, 1)), tracks.playableOptions(C.TRACK_TYPE_VIDEO))
    }
}
