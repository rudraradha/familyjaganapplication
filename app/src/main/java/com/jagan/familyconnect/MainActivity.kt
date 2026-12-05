package com.jagan.familyconnect

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private lateinit var loadingView: View
    private lateinit var errorView: View
    private lateinit var errorMessage: TextView

    private var splashDone = false
    private var hasError = false
    private var failedUrl: String? = null

    // File upload state
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var cameraOutputUri: Uri? = null
    private var pendingChooserParams: WebChromeClient.FileChooserParams? = null
    private var cameraPermissionAsked = false

    // Web camera/microphone permission state
    private var pendingWebPermission: PermissionRequest? = null

    // Download state
    private var pendingStorageAction: (() -> Unit)? = null
    private val downloadIds = mutableSetOf<Long>()

    // ---------------------------------------------------------------- Activity result launchers

    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = filePathCallback ?: return@registerForActivityResult
            var uris: Array<Uri>? = null
            if (result.resultCode == RESULT_OK) {
                val data = result.data
                val clip = data?.clipData
                uris = when {
                    clip != null -> Array(clip.itemCount) { clip.getItemAt(it).uri }
                    data?.data != null -> arrayOf(data.data!!)
                    else -> cameraOutputUri?.let { arrayOf(it) }
                }
            }
            callback.onReceiveValue(uris)
            filePathCallback = null
            cameraOutputUri = null
        }

    private val cameraForChooserLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            // Whether or not it was granted, continue to the file chooser (camera option only if granted).
            pendingChooserParams?.let { launchFileChooser(it) }
            pendingChooserParams = null
        }

    private val webPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            val request = pendingWebPermission ?: return@registerForActivityResult
            pendingWebPermission = null
            val grantable = grantableResources(request)
            if (grantable.isEmpty()) request.deny() else request.grant(grantable)
        }

    private val storagePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val action = pendingStorageAction
            pendingStorageAction = null
            if (granted) action?.invoke() else toast(R.string.storage_permission_needed)
        }

    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (!downloadIds.remove(id)) return
            val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            val uri = dm.getUriForDownloadedFile(id)
            if (uri == null) {
                toast(R.string.download_failed)
                return
            }
            toast(R.string.download_complete)
            val mime = dm.getMimeTypeForDownloadedFile(id)
            if (mime == "application/pdf") openFile(uri, mime)
        }
    }

    // ---------------------------------------------------------------- Lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        splash.setKeepOnScreenCondition { !splashDone }
        Handler(Looper.getMainLooper()).postDelayed({ splashDone = true }, AppConfig.SPLASH_MAX_MS)

        // The website is light, so keep dark status/navigation bar icons on a transparent bar.
        val barStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webView)
        progressBar = findViewById(R.id.progressBar)
        loadingView = findViewById(R.id.loadingView)
        errorView = findViewById(R.id.errorView)
        errorMessage = findViewById(R.id.errorMessage)

        applyWindowInsets()
        setupWebView()
        setupBackNavigation()

        findViewById<Button>(R.id.retryButton).setOnClickListener { retry() }

        ContextCompat.registerReceiver(
            this, downloadReceiver,
            IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_EXPORTED
        )

        val restored = savedInstanceState != null && webView.restoreState(savedInstanceState) != null
        if (!restored) webView.loadUrl(AppConfig.WEBSITE_URL)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onPause() {
        CookieManager.getInstance().flush() // keep login sessions
        webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        unregisterReceiver(downloadReceiver)
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- Layout / navigation

    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.updatePadding(
                left = bars.left,
                top = bars.top,
                right = bars.right,
                bottom = maxOf(bars.bottom, ime.bottom)
            )
            WindowInsetsCompat.CONSUMED
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (errorView.visibility != View.VISIBLE && webView.canGoBack()) {
                    webView.goBack()
                } else if (AppConfig.CONFIRM_BEFORE_EXIT) {
                    confirmExit()
                } else {
                    finish()
                }
            }
        })
    }

    private fun confirmExit() {
        if (isFinishing) return
        AlertDialog.Builder(this)
            .setTitle(R.string.exit_title)
            .setMessage(R.string.exit_message)
            .setPositiveButton(R.string.exit_yes) { _, _ -> finish() }
            .setNegativeButton(R.string.exit_no, null)
            .show()
    }

    private fun retry() {
        hasError = false
        errorView.visibility = View.GONE
        loadingView.visibility = View.VISIBLE
        webView.loadUrl(failedUrl ?: AppConfig.WEBSITE_URL)
    }

    private fun showContent() {
        loadingView.visibility = View.GONE
        errorView.visibility = View.GONE
        webView.visibility = View.VISIBLE
        splashDone = true
    }

    private fun showError(url: String?, ssl: Boolean = false) {
        hasError = true
        failedUrl = url
        errorMessage.setText(if (ssl) R.string.error_ssl_message else R.string.error_message)
        webView.visibility = View.INVISIBLE
        loadingView.visibility = View.GONE
        progressBar.visibility = View.GONE
        errorView.visibility = View.VISIBLE
        splashDone = true
    }

    // ---------------------------------------------------------------- WebView

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            WebView.setWebContentsDebuggingEnabled(true) // chrome://inspect, debug builds only
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, AppConfig.ACCEPT_THIRD_PARTY_COOKIES)
        }

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(false)
            setSupportMultipleWindows(false)
            userAgentString = "$userAgentString FamilyConnectApp/1.0"
        }

        webView.addJavascriptInterface(DownloadBridge(), "AndroidBridge")
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            when {
                url.startsWith("blob:") -> downloadBlob(url)
                url.startsWith("data:") -> saveDataUrl(url)
                else -> withStoragePermission {
                    enqueueDownload(url, userAgent, contentDisposition, mimeType)
                }
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                handleUrl(request.url)

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                hasError = false
                progressBar.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView, url: String?) {
                CookieManager.getInstance().flush()
                progressBar.visibility = View.GONE
                if (!hasError) showContent()
            }

            override fun onReceivedError(
                view: WebView, request: WebResourceRequest, error: WebResourceError
            ) {
                if (request.isForMainFrame) showError(request.url.toString())
            }

            override fun onReceivedHttpError(
                view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse
            ) {
                if (request.isForMainFrame && errorResponse.statusCode >= 500) {
                    showError(request.url.toString())
                }
            }

            // Never bypass SSL validation: always cancel, and show the error screen for the website itself.
            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                if (AppConfig.isAllowedHost(Uri.parse(error.url).host)) showError(error.url, ssl = true)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progressBar.progress = newProgress
                progressBar.visibility = if (newProgress < 100 && !hasError) View.VISIBLE else View.GONE
            }

            override fun onShowFileChooser(
                webView: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                params: FileChooserParams?
            ): Boolean {
                if (callback == null || params == null) return false
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                if (acceptsImages(params) && !hasPermission(Manifest.permission.CAMERA) && !cameraPermissionAsked) {
                    cameraPermissionAsked = true // ask once per session, so "take a photo" can be offered
                    pendingChooserParams = params
                    cameraForChooserLauncher.launch(Manifest.permission.CAMERA)
                } else {
                    launchFileChooser(params)
                }
                return true
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                if (!AppConfig.isAllowedHost(request.origin.host)) {
                    request.deny()
                    return
                }
                val needed = mutableListOf<String>()
                for (resource in request.resources) {
                    if (resource == PermissionRequest.RESOURCE_VIDEO_CAPTURE) {
                        needed.add(Manifest.permission.CAMERA)
                    } else if (resource == PermissionRequest.RESOURCE_AUDIO_CAPTURE) {
                        needed.add(Manifest.permission.RECORD_AUDIO)
                    }
                }
                val missing = needed.filter { !hasPermission(it) }
                if (missing.isEmpty()) {
                    val grantable = grantableResources(request)
                    if (grantable.isEmpty()) request.deny() else request.grant(grantable)
                } else {
                    pendingWebPermission?.deny()
                    pendingWebPermission = request
                    webPermissionLauncher.launch(missing.toTypedArray())
                }
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                if (pendingWebPermission == request) pendingWebPermission = null
            }
        }
    }

    /** Decide whether a link stays inside the app (false) or is handed to another app (true). */
    private fun handleUrl(uri: Uri): Boolean {
        return when (uri.scheme?.lowercase()) {
            "http", "https" -> if (AppConfig.isAllowedHost(uri.host)) false else { openExternal(uri); true }
            "about", "blob", "data" -> false
            else -> { openExternal(uri); true } // tel:, mailto:, sms:, whatsapp:, intent:, ...
        }
    }

    private fun openExternal(uri: Uri) {
        try {
            val intent = if (uri.scheme.equals("intent", ignoreCase = true)) {
                Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    component = null
                    selector = null
                }
            } else {
                Intent(Intent.ACTION_VIEW, uri)
            }
            startActivity(intent)
        } catch (e: Exception) {
            toast(R.string.cannot_open_link)
        }
    }

    // ---------------------------------------------------------------- File upload

    private fun acceptsImages(params: WebChromeClient.FileChooserParams): Boolean =
        params.acceptTypes.isEmpty() || params.acceptTypes.any {
            it.isBlank() || it.startsWith("image") || it == "*/*"
        }

    private fun launchFileChooser(params: WebChromeClient.FileChooserParams) {
        val extraIntents = ArrayList<Intent>()
        if (acceptsImages(params) && hasPermission(Manifest.permission.CAMERA)) {
            createCameraIntent()?.let { extraIntents.add(it) }
        }
        val chooser = Intent(Intent.ACTION_CHOOSER).apply {
            putExtra(Intent.EXTRA_INTENT, params.createIntent())
            putExtra(Intent.EXTRA_TITLE, getString(R.string.choose_file))
            if (extraIntents.isNotEmpty()) {
                putExtra(Intent.EXTRA_INITIAL_INTENTS, extraIntents.toTypedArray())
            }
        }
        try {
            fileChooserLauncher.launch(chooser)
        } catch (e: ActivityNotFoundException) {
            filePathCallback?.onReceiveValue(null)
            filePathCallback = null
        }
    }

    private fun createCameraIntent(): Intent? = try {
        val dir = File(cacheDir, "camera").apply { mkdirs() }
        val file = File.createTempFile("IMG_", ".jpg", dir)
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        cameraOutputUri = uri
        Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, uri)
            clipData = ClipData.newRawUri("", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
    } catch (e: Exception) {
        null
    }

    // ---------------------------------------------------------------- Web camera / microphone

    private fun grantableResources(request: PermissionRequest): Array<String> =
        request.resources.filter {
            (it == PermissionRequest.RESOURCE_VIDEO_CAPTURE && hasPermission(Manifest.permission.CAMERA)) ||
                (it == PermissionRequest.RESOURCE_AUDIO_CAPTURE && hasPermission(Manifest.permission.RECORD_AUDIO))
        }.toTypedArray()

    // ---------------------------------------------------------------- Downloads (PDF and other files)

    private fun withStoragePermission(action: () -> Unit) {
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.P ||
            hasPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        ) {
            action()
        } else {
            pendingStorageAction = action
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    private fun enqueueDownload(url: String, userAgent: String?, disposition: String?, mimeType: String?) {
        val fileName = URLUtil.guessFileName(url, disposition, mimeType)
        val cookie = CookieManager.getInstance().getCookie(url)
        toast(R.string.downloading)
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                conn = c
                c.connectTimeout = 15000
                c.readTimeout = 30000
                if (userAgent != null) c.setRequestProperty("User-Agent", userAgent)
                if (cookie != null) c.setRequestProperty("Cookie", cookie)
                if (c.responseCode !in 200..299) throw IOException("HTTP " + c.responseCode)
                val bytes = c.inputStream.use { it.readBytes() }
                val mime = mimeType?.takeIf { it.isNotBlank() }
                    ?: c.contentType?.substringBefore(';')?.trim()
                    ?: "application/octet-stream"
                val saved = writeToDownloads(bytes, mime, fileName)
                runOnUiThread {
                    if (saved == null) {
                        toast(R.string.download_failed)
                    } else {
                        toast(R.string.saved_to_downloads)
                        if (mime == "application/pdf") openFile(saved, mime)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { toast(R.string.download_failed) }
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    /** Files created in the page with JavaScript (blob: URLs) are read in the page and handed to [DownloadBridge]. */
    private fun downloadBlob(blobUrl: String) {
        val js = """
            (function() {
                var xhr = new XMLHttpRequest();
                xhr.open('GET', ${JSONObject.quote(blobUrl)}, true);
                xhr.responseType = 'blob';
                xhr.onload = function() {
                    var reader = new FileReader();
                    reader.onloadend = function() { AndroidBridge.saveDataUrl(reader.result); };
                    reader.readAsDataURL(xhr.response);
                };
                xhr.send();
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun saveDataUrl(dataUrl: String) {
        try {
            val comma = dataUrl.indexOf(',')
            require(dataUrl.startsWith("data:") && comma > 0)
            val header = dataUrl.substring(5, comma)
            val payload = dataUrl.substring(comma + 1)
            val mime = header.substringBefore(';').ifBlank { "application/octet-stream" }
            val bytes = if (header.endsWith(";base64")) {
                Base64.decode(payload, Base64.DEFAULT)
            } else {
                Uri.decode(payload).toByteArray()
            }
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
            val name = "FamilyConnect_${System.currentTimeMillis()}.$ext"
            runOnUiThread {
                withStoragePermission {
                    Thread {
                        val saved = try { writeToDownloads(bytes, mime, name) } catch (e: Exception) { null }
                        runOnUiThread {
                            if (saved == null) {
                                toast(R.string.download_failed)
                            } else {
                                toast(R.string.saved_to_downloads)
                                if (mime == "application/pdf") openFile(saved, mime)
                            }
                        }
                    }.start()
                }
            }
        } catch (e: Exception) {
            runOnUiThread { toast(R.string.download_failed) }
        }
    }

    private fun writeToDownloads(bytes: ByteArray, mime: String, name: String): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return null
            uri
        } else {
            @Suppress("DEPRECATION")
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            dir.mkdirs()
            val file = File(dir, name)
            file.writeBytes(bytes)
            FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        }
    }

    private fun openFile(uri: Uri, mime: String) {
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        } catch (e: ActivityNotFoundException) {
            toast(R.string.no_viewer)
        }
    }

    /** Called from JavaScript (background thread) with a data: URL of the file to save. */
    private inner class DownloadBridge {
        @JavascriptInterface
        fun saveDataUrl(dataUrl: String) {
            this@MainActivity.saveDataUrl(dataUrl)
        }
    }

    // ---------------------------------------------------------------- Helpers

    private fun hasPermission(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun toast(resId: Int) = Toast.makeText(this, resId, Toast.LENGTH_LONG).show()
}
