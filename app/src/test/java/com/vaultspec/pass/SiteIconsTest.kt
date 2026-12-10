package com.vaultspec.pass

import com.vaultspec.pass.data.SiteIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SiteIconsTest {
    @Test fun hostComesFromUrlsAndDomainsOnly() {
        assertEquals("www.amazon.in", SiteIcons.host("https://www.amazon.in/ap/signin?x=1"))
        assertEquals("disneyplus.com", SiteIcons.host("disneyplus.com"))
        assertNull(SiteIcons.host("Amazon"))
        assertNull(SiteIcons.host("AWS Console"))
        assertNull(SiteIcons.host("ftp://files.example.com"))
    }

    @Test fun nothingOnTheLocalNetwork() {
        assertNull(SiteIcons.host("http://192.168.1.1"))
        assertNull(SiteIcons.host("https://nas.local"))
        assertNull(SiteIcons.host("http://[::1]:8080"))
        assertNull(SiteIcons.host("https://router.home"))
    }

    @Test fun pageLinksBestFirstWithoutSvg() {
        val html = """
            <head><link rel="icon" href="/favicon-32.png" sizes="32x32">
            <link rel='apple-touch-icon' href='https://cdn.example.com/touch.png'>
            <link rel="icon" type="image/svg+xml" href="/icon.svg"><link rel="mask-icon" href="/mask.png">
            <link rel="stylesheet" href="/a.css"><link href="/icon-192.png" rel="icon" sizes="192x192"></head>
        """
        assertEquals(listOf("https://cdn.example.com/touch.png", "https://www.example.com/icon-192.png",
                            "https://www.example.com/favicon-32.png"),
                     SiteIcons.links(html, "https://www.example.com/home"))
    }
}
