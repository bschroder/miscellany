package app.marginalia.net

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

object Net {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
    const val ACCEPT_FEED = "application/rss+xml, application/atom+xml, application/xml;q=0.9, text/xml;q=0.9, */*;q=0.8"
    const val ACCEPT_HTML = "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8"
    private const val MAX_BYTES = 10L * 1024 * 1024

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    class Page(val finalUrl: String, val contentType: String?, val bytes: ByteArray) {
        val charsetName: String? get() = contentType?.toMediaTypeOrNull()?.charset()?.name()
    }

    /** Blocking GET. Call from an IO dispatcher. */
    fun get(url: String, accept: String): Page {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept", accept)
            .header("Accept-Language", "en;q=1.0, de;q=0.8")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("The site answered HTTP ${response.code}.")
            val body = response.body ?: throw IOException("The site sent an empty page.")
            if (body.contentLength() > MAX_BYTES) throw IOException("The page is too large.")
            return Page(response.request.url.toString(), response.header("Content-Type"), body.bytes())
        }
    }

    /**
     * Blocking POST of a text body. Call from an IO dispatcher. Apps Script answers a POST with a redirect, which
     * OkHttp follows as a GET to fetch the reply.
     */
    fun post(url: String, contentType: String, body: String): Page {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .post(body.toRequestBody(contentType.toMediaTypeOrNull()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("The server answered HTTP ${response.code}.")
            val bytes = response.body?.bytes() ?: throw IOException("The server sent an empty reply.")
            return Page(response.request.url.toString(), response.header("Content-Type"), bytes)
        }
    }
}

object Urls {
    private val trackingParams = setOf("fbclid", "gclid", "mc_cid", "mc_eid", "ref_src", "igshid")

    /** Adds https:// if missing and drops tracking parameters and the #fragment. */
    fun normalize(input: String): String {
        var s = input.trim()
        if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "https://$s"
        val url = s.toHttpUrlOrNull() ?: throw IllegalArgumentException("That doesn't look like a web address.")
        val b = url.newBuilder().fragment(null)
        url.queryParameterNames
            .filter { it.startsWith("utm_") || it in trackingParams }
            .forEach { b.removeAllQueryParameters(it) }
        return b.build().toString()
    }

    fun resolve(base: String, link: String): String =
        base.toHttpUrlOrNull()?.resolve(link.trim())?.toString() ?: link.trim()

    fun host(url: String): String = url.toHttpUrlOrNull()?.host?.removePrefix("www.") ?: url

    /** First http(s) link in a piece of shared text. */
    fun findIn(text: String): String? =
        Regex("""https?://[^\s<>"]+""").find(text)?.value?.trimEnd(')', ']', '.', ',', ';', '!', '?', '\'', '"')
}
