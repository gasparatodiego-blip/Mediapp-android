package it.mediapp.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.media3.common.C
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import java.util.Locale

@androidx.annotation.OptIn(UnstableApi::class)
internal data class PlayerTrack(val group: TrackGroup, val index: Int) {
    val format get() = group.getFormat(index)
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun Tracks.playableOptions(type: Int): List<PlayerTrack> =
    groups.filter { it.type == type }.flatMap { group ->
        (0 until group.length).filter { group.isTrackSupported(it) }
            .map { PlayerTrack(group.mediaTrackGroup, it) }
    }

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun PlayerTrackControls(
    tracks: Tracks,
    selection: TrackSelectionParameters,
    onSelectionChanged: (TrackSelectionParameters) -> Unit,
) {
    FlowRow {
        val video = tracks.playableOptions(C.TRACK_TYPE_VIDEO).filter { it.format.height > 0 }
        val audio = tracks.playableOptions(C.TRACK_TYPE_AUDIO)
        val subtitles = tracks.playableOptions(C.TRACK_TYPE_TEXT)
        if (video.size > 1) TrackMenu(R.string.player_quality, C.TRACK_TYPE_VIDEO, video, selection, onSelectionChanged)
        if (audio.size > 1) TrackMenu(R.string.player_audio, C.TRACK_TYPE_AUDIO, audio, selection, onSelectionChanged)
        if (subtitles.isNotEmpty()) {
            TrackMenu(R.string.player_subtitles, C.TRACK_TYPE_TEXT, subtitles, selection, onSelectionChanged)
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun TrackMenu(
    label: Int,
    type: Int,
    options: List<PlayerTrack>,
    selection: TrackSelectionParameters,
    onSelectionChanged: (TrackSelectionParameters) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val disabled = type in selection.disabledTrackTypes
    val current = options.firstOrNull { it.index in selection.overrides[it.group]?.trackIndices.orEmpty() }
    fun choose(track: PlayerTrack?, turnOff: Boolean = false) {
        val builder = selection.buildUpon().clearOverridesOfType(type).setTrackTypeDisabled(type, turnOff)
        if (track != null) builder.setOverrideForType(TrackSelectionOverride(track.group, track.index))
        onSelectionChanged(builder.build())
        expanded = false
    }
    Box {
        TextButton(onClick = { expanded = true }) { Text(stringResource(label)) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            TrackItem(stringResource(R.string.quality_auto), current == null && !disabled) { choose(null) }
            if (type == C.TRACK_TYPE_TEXT) {
                TrackItem(stringResource(R.string.track_disabled), disabled) { choose(null, turnOff = true) }
            }
            val names = options.mapIndexed { index, track -> trackName(track, type, index) }
            options.forEachIndexed { index, track ->
                val name = names[index]
                val title = if (names.count { it == name } > 1) "$name · ${index + 1}" else name
                TrackItem(title, current == track && !disabled) { choose(track) }
            }
        }
    }
}

@Composable
private fun TrackItem(title: String, active: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(title) },
        leadingIcon = { RadioButton(selected = active, onClick = null) },
        modifier = Modifier.semantics { selected = active },
        onClick = onClick,
    )
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun trackName(track: PlayerTrack, type: Int, index: Int): String {
    val format = track.format
    if (type == C.TRACK_TYPE_VIDEO) {
        val resolution = stringResource(R.string.track_resolution, format.height)
        return if (format.bitrate > 0) {
            "$resolution · ${stringResource(R.string.track_bitrate, format.bitrate / 1_000)}"
        } else resolution
    }
    val language = format.language?.takeIf { it.isNotBlank() && it != "und" }
        ?.let { Locale.forLanguageTag(it).displayLanguage.takeIf(String::isNotBlank) ?: it }
    return format.label?.takeIf(String::isNotBlank) ?: language ?: stringResource(R.string.track_number, index + 1)
}
