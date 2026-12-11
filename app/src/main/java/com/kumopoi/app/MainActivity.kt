package com.kumopoi.app

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.webkit.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private lateinit var swipe: SwipeRefreshLayout
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var popupDialog: Dialog? = null
    private lateinit var startUrl: String

    // Domain yang boleh dibuka di dalam aplikasi / jendela login
    private val LOGIN_HOSTS = listOf("kumopoi.com", "google.com", "googleapis.com",
        "gstatic.com", "googleusercontent.com", "facebook.com")

    private fun isLoginHost(u: Uri?): Boolean {
        val h = u?.host ?: return false
        return LOGIN_HOSTS.any { h == it || h.endsWith(".$it") }
    }

    private val filePicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        fileCallback?.onReceiveValue(
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        )
        fileCallback = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun applySettings(w: WebView) {
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            // Popup diizinkan (untuk login Google), tapi disaring di onCreateWindow
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            userAgentString = userAgentString.replace("; wv", "")
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        webView = WebView(this)
        swipe = SwipeRefreshLayout(this).apply { addView(webView) }
        setContentView(swipe)
        startUrl = getString(R.string.start_url)

        applySettings(webView)
        CookieManager.getInstance().setAcceptCookie(true)
        DohClient.userAgent = webView.settings.userAgentString

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
                if (!req.isForMainFrame && AdBlocker.isAd(req.url)) return AdBlocker.emptyResponse()
                return DohClient.fetch(req)   // ambil lewat DNS Cloudflare 1.1.1.1
            }

            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val url = req.url
                val scheme = url.scheme ?: ""
                if (AdBlocker.isAd(url)) return true
                if (scheme == "http" || scheme == "https") {
                    if (isLoginHost(url)) return false                 // situs & login Google tetap di aplikasi
                    if (req.hasGesture()) { openExternal(url); return true }  // link luar yang diklik
                    return false
                }
                openExternal(url)
                return true
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                view.evaluateJavascript(AdBlocker.HIDE_ADS_JS, null)
            }
            override fun onPageFinished(view: WebView, url: String) {
                view.evaluateJavascript(AdBlocker.HIDE_ADS_JS, null)
                CookieManager.getInstance().flush()
                swipe.isRefreshing = false
            }

            override fun onReceivedError(view: WebView, req: WebResourceRequest, err: WebResourceError) {
                if (req.isForMainFrame) {
                    swipe.isRefreshing = false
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

            // Jendela popup: hanya untuk login (Google dll). Popup iklan langsung ditutup.
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean,
                                        resultMsg: Message): Boolean {
                if (!isUserGesture) return false
                val popup = WebView(this@MainActivity)
                applySettings(popup)
                popup.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest) =
                        DohClient.fetch(r)
                    override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                        if (isLoginHost(r.url) && !AdBlocker.isAd(r.url)) return false
                        closePopup(false); return true
                    }
                    override fun onPageStarted(v: WebView, url: String, f: Bitmap?) {
                        if (url.startsWith("about:")) return
                        val u = Uri.parse(url)
                        if (AdBlocker.isAd(u) || !isLoginHost(u)) closePopup(false)
                    }
                }
                popup.webChromeClient = object : WebChromeClient() {
                    override fun onCloseWindow(window: WebView) { closePopup(true) }
                }
                popupDialog?.dismiss()
                popupDialog = Dialog(this@MainActivity, android.R.style.Theme_DeviceDefault_NoActionBar).apply {
                    setContentView(popup)
                    setOnDismissListener { popup.destroy(); popupDialog = null }
                    show()
                }
                (resultMsg.obj as WebView.WebViewTransport).webView = popup
                resultMsg.sendToTarget()
                return true
            }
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

    private fun closePopup(reload: Boolean) {
        popupDialog?.dismiss()
        popupDialog = null
        if (reload) webView.reload()   // selesai login: muat ulang supaya sudah masuk
    }

    private fun openExternal(uri: Uri) {
        try { startActivity(Intent(Intent.ACTION_VIEW, uri)) } catch (_: Exception) {}
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }
}
