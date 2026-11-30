package it.mediapp.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveMediaTest {
    @Test fun identifiesDirectMediaFromMimeAndPrefix() {
        assertEquals(
            MediaFormat.MP4,
            identifyFormat(byteArrayOf(0, 0, 0, 24) + "ftypmp42".toByteArray(), "video/mp4"),
        )
        assertEquals(MediaFormat.HLS, identifyFormat("\uFEFF#EXTM3U\n".toByteArray(), "audio/mpegurl"))
        assertEquals(MediaFormat.DASH, identifyFormat("<MPD type=\"s".toByteArray(), "application/xml"))
        assertNull(identifyFormat("<html><body>".toByteArray(), "application/dash+xml"))
        assertNull(identifyFormat("#EXTM3U\n#EXT".toByteArray(), "text/html"))
    }

    @Test fun identifiesDashRootAfterXmlDeclarationAndComments() {
        val manifest = "\uFEFF<?xml version=\"1.0\"?>\n<!-- generated -->\n<!-- example -->\n<MPD type=\"static\">"
        for (mime in listOf("application/dash+xml", "application/xml", "text/xml", "application/octet-stream", null)) {
            assertEquals(MediaFormat.DASH, identifyFormat(manifest.toByteArray(), mime))
        }
    }

    @Test fun rejectsOtherXmlEvenWhenAdvertisedAsDash() {
        for (xml in listOf("<?xml versio", "<?xml version=\"1.0\"?><Error/>", "<MPD-like/>", "<!-- <MPD>")) {
            assertNull(identifyFormat(xml.toByteArray(), "application/dash+xml"))
        }
    }

    @Test fun blocksProtectedHlsIncludingProtectionOnChildPlaylists() {
        assertTrue(isClearHls("#EXTM3U\n#EXT-X-KEY:METHOD=NONE\n#EXT-X-ENDLIST"))
        assertFalse(isClearHls("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n"))
        assertFalse(isClearHls("#EXTM3U\n#EXT-X-SESSION-KEY:METHOD=SAMPLE-AES,URI=\"key\"\n"))
    }

    @Test fun blocksDashProtectionAtAnyLevelAndRejectsDtd() {
        assertTrue(isClearDash("""<MPD type="static"><Period /></MPD>"""))
        assertFalse(isClearDash("""<MPD><Period><AdaptationSet><ContentProtection/></AdaptationSet></Period></MPD>"""))
        assertFalse(isClearDash("""<MPD xmlns:d="urn:mpeg:dash:schema:mpd:2011"><d:ContentProtection /></MPD>"""))
        assertFalse(isClearDash("""<!DOCTYPE MPD><MPD><Period /></MPD>"""))
    }
}
