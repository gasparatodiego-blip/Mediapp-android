package it.mediapp.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class PlayerTracksTest {
    @get:Rule val compose = createComposeRule()

    @Test fun optionsUseSupportedIndicesAndKeepTheOriginalGroups() {
        val audio = TrackGroup("audio",
            Format.Builder().setSampleMimeType("audio/mp4a-latm").setLanguage("en").build(),
            Format.Builder().setSampleMimeType("audio/mp4a-latm").setLanguage("en").build())
        val text = TrackGroup("text",
            Format.Builder().setSampleMimeType("text/vtt").setLanguage("it").build())
        val tracks = Tracks(listOf(
            Tracks.Group(audio, false, intArrayOf(C.FORMAT_UNSUPPORTED_SUBTYPE, C.FORMAT_HANDLED),
                booleanArrayOf(false, true)),
            Tracks.Group(text, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false)),
        ))

        assertEquals(listOf(PlayerTrack(audio, 1)), tracks.playableOptions(C.TRACK_TYPE_AUDIO))
        assertEquals(listOf(PlayerTrack(text, 0)), tracks.playableOptions(C.TRACK_TYPE_TEXT))
    }

    @Test fun manualQualityUsesTheSelectedRepresentationAndCanReturnToAuto() {
        val video = TrackGroup("video",
            Format.Builder().setSampleMimeType("video/avc").setHeight(360).build(),
            Format.Builder().setSampleMimeType("video/avc").setHeight(720).build())
        val tracks = Tracks(listOf(
            Tracks.Group(video, true, intArrayOf(C.FORMAT_HANDLED, C.FORMAT_HANDLED),
                booleanArrayOf(true, true)),
        ))
        var parameters by mutableStateOf(TrackSelectionParameters.DEFAULT)
        compose.setContent { PlayerTrackControls(tracks, parameters) { parameters = it } }
        compose.onNodeWithText("Qualità").performClick()
        compose.onNodeWithText("720p").performClick()
        compose.runOnIdle { assertEquals(listOf(1), parameters.overrides[video]?.trackIndices) }
        compose.onNodeWithText("Qualità").performClick()
        compose.onNodeWithText("Automatica").performClick()
        compose.runOnIdle { assertTrue(parameters.overrides.isEmpty()) }
    }
}
