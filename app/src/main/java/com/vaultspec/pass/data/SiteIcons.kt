package com.vaultspec.pass.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Website icons for items with no bundled brand logo, fetched straight from the item's own website (never from a
 * third-party icon service), so only that site sees the request. No cookies or referrer are sent. Results, including
 * "no icon", are cached on the device. Same order as SiteIcons.swift and the web app (spec/protocol.md § Website icons).
 */
object SiteIcons {
    private val LOCAL_SUFFIXES = listOf("local", "internal", "lan", "home", "localhost")

    /** The host to fetch an icon for: from a URL or a bare domain ("amazon.in"), never from a plain name. */
    fun host(query: String): String? {
        val text = query.trim().lowercase()
        if (text.isEmpty() || text.contains(' ')) return null
        val uri = runCatching { URI(if ("://" in text) text else "https://$text") }.getOrNull() ?: return null
        if (uri.scheme !in setOf("http", "https")) return null
        val host = uri.host ?: return null
        if ('.' !in host || host.startsWith("[") || host.all { it.isDigit() || it == '.' || it == ':' }) return null
        if (LOCAL_SUFFIXES.any { host.endsWith(".$it") }) return null
        val tld = host.substringAfterLast('.')
        return host.takeIf { tld.length >= 2 && tld.all { it.isLetter() } }
    }

    private val TAG = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
    private fun attribute(name: String, tag: String): String? =
        Regex("\\b$name\\s*=\\s*(\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE).find(tag)?.groupValues
            ?.drop(2)?.firstOrNull { it.isNotEmpty() }?.replace("&amp;", "&")

    /** `<link rel="…icon…">` URLs from a page's head, best first: apple-touch-icon, then larger sizes; no SVG. */
    fun links(html: String, base: String): List<String> {
        val baseUrl = base.toHttpUrlOrNull() ?: return emptyList()
        return TAG.findAll(html).mapNotNull { m ->
            val t = m.value
            val rel = attribute("rel", t)?.lowercase() ?: return@mapNotNull null
            if ("icon" !in rel || "mask" in rel || attribute("type", t)?.contains("svg") == true) return@mapNotNull null
            val url = attribute("href", t)?.let { baseUrl.resolve(it) } ?: return@mapNotNull null
            if (url.scheme != "https" || url.encodedPath.lowercase().endsWith(".svg")) return@mapNotNull null
            val size = attribute("sizes", t)?.lowercase()?.substringBefore('x')?.toIntOrNull() ?: 32
            (if ("apple-touch-icon" in rel) 1000 + size else minOf(size, 512)) to url.toString()
        }.sortedByDescending { it.first }.map { it.second }.toList()
    }

    // Decoded icons this launch, by host; a null Bitmap means "looked, none"
    private val images = ConcurrentHashMap<String, Any>()
    private object None
    private val running = ConcurrentHashMap<String, CompletableDeferred<Bitmap?>>()

    /** Known result for host: Bitmap, or None when there's no icon, or null when not looked up yet. */
    fun cached(host: String): Bitmap? = images[host] as? Bitmap
    fun looked(host: String) = images.containsKey(host)

    private val client by lazy {
        OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS).followRedirects(true).build()   // OkHttp keeps no cookies unless given a jar
    }

    suspend fun image(context: Context, host: String): Bitmap? {
        images[host]?.let { return it as? Bitmap }
        val mine = CompletableDeferred<Bitmap?>()
        val other = running.putIfAbsent(host, mine)
        if (other != null) return other.await()
        val result = withContext(Dispatchers.IO) { runCatching { load(context.applicationContext, host) }.getOrNull() }
        images[host] = result ?: None
        running.remove(host)
        mine.complete(result)
        return result
    }

    private fun load(context: Context, host: String): Bitmap? {
        val dir = File(context.cacheDir, "site_icons").apply { mkdirs() }
        val hit = File(dir, host); val none = File(dir, "$host.none")
        val now = System.currentTimeMillis()
        if (hit.exists() && now - hit.lastModified() < 30 * DAY) decode(hit.readBytes())?.let { return it }
        if (none.exists() && now - none.lastModified() < 7 * DAY) return null
        val data = download(host)
        if (data != null) { hit.writeBytes(data); none.delete() } else { none.writeBytes(ByteArray(0)); hit.delete() }
        return data?.let(::decode)
    }

    /** The site's apple-touch-icon, then the icons its home page links to, then /favicon.ico. */
    private fun download(host: String): ByteArray? {
        val root = "https://$host/"
        fetchImage(root + "apple-touch-icon.png")?.let { return it }
        page(root)?.let { (html, base) -> links(html, base).take(3).forEach { url -> fetchImage(url)?.let { return it } } }
        return fetchImage(root + "favicon.ico")
    }

    private fun request(url: String) = Request.Builder().url(url)
        .header("Accept", "image/avif,image/webp,image/png,image/*;q=0.8,text/html;q=0.5,*/*;q=0.2").build()

    private fun fetchImage(url: String): ByteArray? = runCatching {
        client.newCall(request(url)).execute().use { r ->
            if (r.code != 200) return null
            val body = r.body ?: return null
            if (body.contentLength() > 1_000_000) return null
            body.source().apply { request(1_000_001) }.buffer.takeIf { it.size <= 1_000_000 }?.readByteArray()
        }
    }.getOrNull()?.takeIf { decode(it) != null }

    /** The start of the home page (its head), after redirects. */
    private fun page(url: String): Pair<String, String>? = runCatching {
        client.newCall(request(url)).execute().use { r ->
            if (r.code != 200) return null
            val src = r.body?.source() ?: return null
            src.request(256_000)
            val html = src.buffer.snapshot().utf8().let { val end = it.indexOf("</head>", ignoreCase = true); if (end > 0) it.take(end) else it }
            html to r.request.url.toString()
        }
    }.getOrNull()

    /** PNG, ICO, JPEG, GIF or WebP, if at least 16 px. */
    private fun decode(data: ByteArray): Bitmap? =
        BitmapFactory.decodeByteArray(data, 0, data.size)?.takeIf { it.width >= 16 && it.height >= 16 }

    private const val DAY = 86_400_000L
}
