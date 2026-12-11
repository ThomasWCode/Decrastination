package com.thomaswcode.decrastination.core

/**
 * What is blocked (Q8): video and social apps; in Chrome and Brave, the
 * same services' sites, read from the address bar; Firefox and Tor outright, since their address
 * bars aren't read. Never on these lists: calls, messages, WhatsApp, Slack, Teams, school and study
 * apps, maps and travel, banking, authenticators, AI assistants, health and support apps, though any
 * app is yours to add in Settings (D-171).
 */
object Blocklist {
    val APPS = listOf(
        "com.google.android.youtube",
        // TikTok's two package names (global and Asian builds).
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill",
        "com.netflix.mediaclient",
        "bbc.iplayer.android",
        "tv.twitch.android.app",
        "com.naver.linewebtoon",
        "com.snapchat.android",
        "xyz.blueskyweb.app",
        "com.discord",
        "com.linkedin.android",
    )

    /** The listed apps' and browsers' names, for showing one that isn't installed, or in the stats. */
    val NAMES = mapOf(
        "com.android.chrome" to "Chrome",
        "com.brave.browser" to "Brave",
        "org.mozilla.firefox" to "Firefox",
        "org.mozilla.firefox_beta" to "Firefox Beta",
        "org.mozilla.fenix" to "Firefox Nightly",
        "org.torproject.torbrowser" to "Tor",
        "com.google.android.youtube" to "YouTube",
        "com.zhiliaoapp.musically" to "TikTok",
        "com.ss.android.ugc.trill" to "TikTok (Asia)",
        "com.netflix.mediaclient" to "Netflix",
        "bbc.iplayer.android" to "BBC iPlayer",
        "tv.twitch.android.app" to "Twitch",
        "com.naver.linewebtoon" to "Webtoon",
        "com.snapchat.android" to "Snapchat",
        "xyz.blueskyweb.app" to "Bluesky",
        "com.discord" to "Discord",
        "com.linkedin.android" to "LinkedIn",
    )

    val SITES = listOf(
        "youtube.com",
        "youtu.be",
        "tiktok.com",
        "netflix.com",
        "bbc.co.uk/iplayer",
        "twitch.tv",
        "webtoons.com",
        "snapchat.com",
        "bsky.app",
        "discord.com",
        "linkedin.com",
    )

    /** Browsers whose address bar has the view id `<package>:id/url_bar` (Chromium's). */
    val CHECKED_BROWSERS = listOf("com.android.chrome", "com.brave.browser")
    val BLOCKED_BROWSERS = listOf("org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.torproject.torbrowser")

    /** An address, as a browser's address bar shows it. */
    data class Address(val host: String, val path: String)

    /**
     * The address in an address bar's text: "m.youtube.com/watch?v=…", "https://www.twitch.tv",
     * "bbc.co.uk/iplayer". Null for anything that isn't one, such as a search being typed.
     */
    fun address(text: String): Address? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
        val rest = trimmed.substringAfter("://", trimmed)
        val host = rest.takeWhile { it != '/' && it != '?' && it != '#' }.substringBefore(':').lowercase().trimEnd('.')
        if ('.' !in host || host.startsWith('.') || host.any { !(it.isLetterOrDigit() || it == '.' || it == '-') }) return null
        val path = rest.drop(rest.takeWhile { it != '/' && it != '?' && it != '#' }.length).takeWhile { it != '?' && it != '#' }
        return Address(host, path.ifEmpty { "/" })
    }

    /** The blocked site [address] is on, or null. A site matches its subdomains, and a path its sub-paths. */
    fun blockedSite(address: Address, sites: List<String>): String? = sites.firstOrNull { site ->
        val host = site.substringBefore('/').lowercase()
        val path = site.drop(host.length).lowercase()
        (address.host == host || address.host.endsWith(".$host")) && (path.isEmpty() || under(address.path.lowercase(), path))
    }

    /** [path] is [entry] or below it: `/iplayer` and `/iplayer/live`, not `/iplayer-news`. */
    private fun under(path: String, entry: String): Boolean {
        val base = entry.trimEnd('/')
        return path == base || path.startsWith("$base/") || path.startsWith("$base?") || path.startsWith("$base#")
    }

    /** The view id of a checked browser's address bar. */
    fun urlBarId(browser: String): String = "$browser:id/url_bar"
}
