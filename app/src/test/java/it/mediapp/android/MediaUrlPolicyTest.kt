package it.mediapp.android

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaUrlPolicyTest {
    @Test fun acceptsPublicHttpsAndPreservesSignedQuery() {
        val url = MediaUrlPolicy.parse("  https://video.example.com/file?sig=a%2Fb&expires=123  ")
        assertEquals("https://video.example.com/file?sig=a%2Fb&expires=123", url.toString())
    }

    @Test fun rejectsUnsupportedUrls() {
        listOf(
            "", "video.example.com/file", "http://video.example.com/a.mp4",
            "file:///tmp/movie.mp4", "content://video.example.com/file", "https:///missing-host",
            "https://user:secret@video.example.com/file", "https://@video.example.com/file",
            "https://video.example.com:8443/file", "https://video.example.com/file#fragment",
            "https://localhost./file", "https://a.localhost./file", "https://192.168.1.5/file",
            "https://127.0.0.1/file", "https://[::1]/file", "https://singlelabel/file",
            "https://video.example.com/bad path",
        ).forEach { assertNull(it, MediaUrlPolicy.parse(it)) }
    }

    @Test fun redirectReappliesUrlPolicy() {
        val from = requireNotNull(MediaUrlPolicy.parse("https://video.example.com/a/index?old=1"))
        assertEquals(
            "https://video.example.com/movie.mp4",
            MediaUrlPolicy.redirect(from, "../movie.mp4").toString(),
        )
        assertEquals(
            "https://cdn.example.com/movie.mp4",
            MediaUrlPolicy.redirect(from, "//cdn.example.com/movie.mp4").toString(),
        )
        assertEquals(
            "https://video.example.com/a/index?new=2",
            MediaUrlPolicy.redirect(from, "?new=2").toString(),
        )
        listOf("http://video.example.com/movie.mp4", "//@cdn.example.com/movie.mp4",
            "//127.0.0.1/movie.mp4", "file:///movie.mp4").forEach {
            assertNull(it, MediaUrlPolicy.redirect(from, it))
        }
    }

    @Test fun blocksNonPublicDnsAnswers() {
        listOf(
            "0.0.0.0", "10.2.3.4", "100.64.0.1", "127.0.0.1", "169.254.169.254",
            "172.31.255.255", "192.168.0.1", "192.0.2.1", "198.19.1.1", "203.0.113.1",
            "224.0.0.1", "::1", "::ffff:127.0.0.1", "fc00::1", "fe80::1", "2001:db8::1", "2002::1",
        ).forEach { assertFalse(it, MediaUrlPolicy.isPublic(InetAddress.getByName(it))) }
        assertTrue(MediaUrlPolicy.isPublic(InetAddress.getByName("8.8.8.8")))
        assertTrue(MediaUrlPolicy.isPublic(InetAddress.getByName("2606:4700::1111")))
    }
}
