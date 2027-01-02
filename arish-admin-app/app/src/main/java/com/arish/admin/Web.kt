package com.arish.admin

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val HOST = Uri.parse(BuildConfig.SITE).host!!

// The app already has a menu and a back button, so the page's own side menu is hidden.
private const val TIDY = "(function(){var s=document.createElement('style');" +
    "s.textContent='.adm-side,.adm-ovl,.adm-burger,#admPalBtn,#admHelpBtn{display:none!important}.adm-main{margin-left:0!important}';" +
    "document.head.appendChild(s)})()"

/** One admin page of the website, already signed in. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebScreen(vm: AdminVm, screen: Screen.Web) {
    var attempt by remember { mutableIntStateOf(0) }
    var ready by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var view by remember { mutableStateOf<WebView?>(null) }
    var pending by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val many = r.data?.clipData?.let { c -> Array(c.itemCount) { c.getItemAt(it).uri } }
        pending?.onReceiveValue(if (r.resultCode == android.app.Activity.RESULT_OK) many ?: WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data) else null)
        pending = null
    }
    LaunchedEffect(attempt) {
        ready = false; error = null; loading = true
        try {
            withContext(Dispatchers.IO) { vm.api.ensureSession() }; ready = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message; loading = false
        }
    }
    val close = { vm.back(); if (screen.path.startsWith("admin_product") || screen.path == "admin_stock.php") vm.loadBooks() else vm.loadOrders() }
    BackHandler(enabled = vm.working == null) { view?.takeIf { it.canGoBack() && error == null }?.goBack() ?: close() }
    Column(Modifier.fillMaxSize()) {
        Bar(screen.title, close) { IconButton({ if (error != null) attempt++ else view?.reload() }) { Icon(Icons.Outlined.Refresh, "Reload") } }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))
        error?.let {
            Column(Modifier.padding(24.dp)) { Text(it); Button({ attempt++ }, Modifier.padding(top = 12.dp)) { Text("Try again") } }
        }
        if (ready && error == null) AndroidView(
            modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding(),
            onRelease = { it.destroy(); view = null },
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                            val ours = r.url.scheme == "https" && r.url.host == HOST
                            if (!ours) runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, r.url)) }
                            return !ours
                        }
                        override fun onPageStarted(v: WebView, url: String, icon: android.graphics.Bitmap?) { loading = true }
                        override fun onPageFinished(v: WebView, url: String) {
                            loading = false
                            if (Uri.parse(url).path.orEmpty().endsWith("admin_login.php")) attempt++ else v.evaluateJavascript(TIDY, null)
                        }
                        override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                            if (r.isForMainFrame) { error = "Could not reach the website. Check your internet connection."; loading = false }
                        }
                        // Keep the app alive if the phone kills the page's process for memory.
                        override fun onRenderProcessGone(v: WebView, d: android.webkit.RenderProcessGoneDetail): Boolean { error = "The page closed unexpectedly."; return true }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                            pending?.onReceiveValue(null); pending = cb
                            return try { chooser.launch(p.createIntent().putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.mode == FileChooserParams.MODE_OPEN_MULTIPLE)); true } catch (_: Exception) { pending = null; false }
                        }
                    }
                    // PDFs and exports: a WebView cannot show them, the phone's browser can.
                    setDownloadListener { url, _, _, _, _ -> runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
                    loadUrl(BuildConfig.SITE + "/" + screen.path)
                    view = this
                }
            },
        )
    }
}
