package com.kumopoi.app

import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * Semua halaman & gambar diambil lewat DNS Cloudflare (1.1.1.1, DNS-over-HTTPS),
 * jadi tidak kena blokir DNS provider dan tidak perlu aplikasi 1.1.1.1.
 */
object DohClient {
    const val ENABLED = true          // ubah ke false untuk mematikan
    var userAgent: String = ""

    private val client: OkHttpClient by lazy {
        val base = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
        val dns = DnsOverHttps.Builder()
            .client(base)
            .url("https://cloudflare-dns.com/dns-query".toHttpUrl())
            .bootstrapDnsHosts(listOf(
                InetAddress.getByName("1.1.1.1"),
                InetAddress.getByName("1.0.0.1")))
            .build()
        base.newBuilder().dns(dns).followRedirects(true).followSslRedirects(true).build()
    }

    // Domain login Google tidak lewat jalur DNS khusus (tidak diblokir & butuh cookie asli)
    private val NO_DOH = listOf("google.com", "googleapis.com", "gstatic.com",
        "googleusercontent.com", "youtube.com", "facebook.com", "fbcdn.net")

    private val SKIP_HEADERS = setOf("content-encoding", "content-length", "set-cookie", "transfer-encoding")

    fun fetch(req: WebResourceRequest): WebResourceResponse? {
        if (!ENABLED || req.method != "GET") return null
        val url = req.url.toString()
        if (!url.startsWith("http")) return null
        val host = req.url.host ?: return null
        if (NO_DOH.any { host == it || host.endsWith(".$it") }) return null
        return try {
            val b = Request.Builder().url(url)
            req.requestHeaders.forEach { (k, v) ->
                if (!k.equals("Accept-Encoding", true)) b.header(k, v)
            }
            if (userAgent.isNotEmpty()) b.header("User-Agent", userAgent)
            val cm = CookieManager.getInstance()
            cm.getCookie(url)?.let { b.header("Cookie", it) }

            val resp = client.newCall(b.build()).execute()
            resp.headers("Set-Cookie").forEach { cm.setCookie(resp.request.url.toString(), it) }
            if (resp.code in 300..399) { resp.close(); return null }

            val ct = resp.header("Content-Type") ?: "application/octet-stream"
            val mime = ct.substringBefore(";").trim()
            val charset = Regex("charset=([^;]+)", RegexOption.IGNORE_CASE)
                .find(ct)?.groupValues?.get(1)?.trim()
            val headers = HashMap<String, String>()
            resp.headers.names().forEach { n ->
                if (n.lowercase() !in SKIP_HEADERS) headers[n] = resp.headers(n).joinToString(", ")
            }
            WebResourceResponse(mime, charset, resp.code,
                resp.message.ifBlank { "OK" }, headers, resp.body?.byteStream())
        } catch (e: Exception) {
            null   // kalau gagal, biarkan WebView mencoba dengan cara biasa
        }
    }
}
