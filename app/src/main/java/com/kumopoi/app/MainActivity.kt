package com.kumopoi.app

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.webkit.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private lateinit var swipe: SwipeRefreshLayout
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private lateinit var startUrl: String

    private val filePicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        fileCallback?.onReceiveValue(
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        )
        fileCallback = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        webView = WebView(this)
        swipe = SwipeRefreshLayout(this).apply { addView(webView) }
        setContentView(swipe)
        startUrl = getString(R.string.start_url)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            // Samarkan sebagai Chrome biasa (sebagian situs menolak WebView)
            userAgentString = userAgentString.replace("; wv", "")
        }
        DohClient.userAgent = webView.settings.userAgentString
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
                if (!req.isForMainFrame && AdBlocker.isAd(req.url)) return AdBlocker.emptyResponse()
                return DohClient.fetch(req)   // ambil lewat DNS Cloudflare 1.1.1.1
            }

            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val url = req.url
                val scheme = url.scheme ?: ""
                if (AdBlocker.isAd(url)) return true                 // link/redirect iklan: blokir
                if (scheme == "http" || scheme == "https") {
                    // Link luar yang diklik (Shopee, dll) dibuka di browser; sisanya tetap di aplikasi
                    if (req.hasGesture() && url.host?.endsWith("kumopoi.com") != true) {
                        openExternal(url); return true
                    }
                    return false
                }
                openExternal(url)                                    // whatsapp:, tel:, intent:, dll
                return true
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                view.evaluateJavascript(AdBlocker.HIDE_ADS_JS, null)
            }
            override fun onPageFinished(view: WebView, url: String) {
                view.evaluateJavascript(AdBlocker.HIDE_ADS_JS, null)
                swipe.isRefreshing = false
            }

            override fun onReceivedError(view: WebView, req: WebResourceRequest, err: WebResourceError) {
                if (req.isForMainFrame) {
                    swipe.isRefreshing = false
                    // Tampilkan pesan error asli supaya mudah dicari penyebabnya
                    view.loadDataWithBaseURL(null,
                        "<html><body style='font-family:sans-serif;text-align:center;padding:35% 20px 0'>" +
                        "<h3>Halaman gagal dimuat</h3>" +
                        "<p style='color:#c00'>${err.description} (kode ${err.errorCode})</p>" +
                        "<p style='color:#666;font-size:13px'>${req.url}</p>" +
                        "<p>Tarik layar ke bawah untuk mencoba lagi.</p></body></html>",
                        "text/html", "UTF-8", null)
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                return try { filePicker.launch(params.createIntent()); true }
                catch (_: Exception) { fileCallback = null; false }
            }
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean,
                                        resultMsg: android.os.Message): Boolean = false
        }

        swipe.setOnRefreshListener {
            val u = webView.url
            if (u != null && u.startsWith("http")) webView.reload() else webView.loadUrl(startUrl)
        }
        swipe.setOnChildScrollUpCallback { _, _ -> webView.scrollY > 0 }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack() else finish()
            }
        })

        if (savedInstanceState != null) webView.restoreState(savedInstanceState)
        else webView.loadUrl(startUrl)
    }

    private fun openExternal(uri: Uri) {
        try { startActivity(Intent(Intent.ACTION_VIEW, uri)) } catch (_: Exception) {}
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }
}
