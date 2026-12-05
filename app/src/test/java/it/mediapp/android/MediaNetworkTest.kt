package it.mediapp.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class MediaNetworkTest {
    @Test
    fun acceptsPublicIpv6Literal() {
        assertNotNull(MediaUrlPolicy.parse("https://[2606:4700:4700::1111]/video.mp4"))
    }

    @Test
    fun rejectsNonPublicIpv6Literals() {
        listOf(
            "https://[::1]/video.mp4",
            "https://[fd00::1]/video.mp4",
            "https://[fe80::1]/video.mp4",
            "https://[2001:db8::1]/video.mp4",
        ).forEach { assertNull(it, MediaUrlPolicy.parse(it)) }
    }

    @Test
    fun stillRejectsNonCompliantUrls() {
        listOf(
            "http://video.example.com/a.mp4",
            "https://video.example.com:8443/a.mp4",
            "https://user:secret@video.example.com/a.mp4",
            "https://video.example.com/a.mp4#t=10",
            "https://192.168.1.5/a.mp4",
        ).forEach { assertNull(it, MediaUrlPolicy.parse(it)) }
    }

    @Test
    fun probeClientKeepsShortReadTimeout() {
        assertEquals(10_000, mediaClient().readTimeoutMillis)
    }

    @Test
    fun playbackClientGetsLongerReadTimeout() {
        assertEquals(60_000, mediaClient(60).readTimeoutMillis)
    }

    @Test
    fun pinningDnsRejectsNonPublicAnswers() {
        assertThrows(BlockedMediaRequest::class.java) { PinningDns().lookup("localhost") }
    }
}
