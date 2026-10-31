package com.example.videosaver

import android.Manifest
import android.app.DownloadManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.*
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var urlInput: EditText
    private lateinit var saveButton: Button
    private lateinit var progress: ProgressBar

    private val detected = LinkedHashSet<String>()
    private var pendingDownload: String? = null

    private val videoExt = Regex(
        """\.(mp4|m4v|webm|mkv|mov|3gp|ts)(\?|#|$)""",
        RegexOption.IGNORE_CASE
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webView)
        urlInput = findViewById(R.id.urlInput)
        saveButton = findViewById(R.id.saveButton)
        progress = findViewById(R.id.progress)

        setupWebView()

        findViewById<Button>(R.id.goButton).setOnClickListener { goFromInput() }
        urlInput.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                goFromInput(); true
            } else false
        }
        saveButton.setOnClickListener { showDetectedDialog() }

        if (savedInstanceState != null) webView.restoreState(savedInstanceState)
        else if (!handleIntent(intent)) webView.loadUrl("https://www.google.com")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    private fun handleIntent(intent: Intent?): Boolean {
        if (intent?.action != Intent.ACTION_SEND) return false
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return false
        val url = Regex("""https?://\S+""").find(text)?.value ?: return false
        webView.loadUrl(url)
        return true
    }

    private fun goFromInput() {
        val raw = urlInput.text.toString().trim()
        if (raw.isEmpty()) return
        val url = when {
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            raw.contains(".") && !raw.contains(" ") -> "https://$raw"
            else -> "https://www.google.com/search?q=" + Uri.encode(raw)
        }
        webView.loadUrl(url)
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(urlInput.windowToken, 0)
    }

    @Suppress("SetJavaScriptEnabled")
    private fun setupWebView() {
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            builtInZoomControls = true
            displayZoomControls = false
        }
        webView.addJavascriptInterface(Bridge(), "VideoSaverBridge")

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                detected.clear()
                updateSaveButton()
                urlInput.setText(url)
            }

            override fun onPageFinished(view: WebView, url: String) {
                view.evaluateJavascript(SCAN_JS, null)
                view.postDelayed({ view.evaluateJavascript(SCAN_JS, null) }, 3000)
            }

            override fun shouldInterceptRequest(
                view: WebView, request: WebResourceRequest
            ): WebResourceResponse? {
                val u = request.url.toString()
                if (videoExt.containsMatchIn(request.url.path.orEmpty())) addDetected(u)
                return null
            }
        }

        webView.setDownloadListener { url, _, _, mimeType, _ ->
            if (mimeType?.startsWith("video/") == true || videoExt.containsMatchIn(url)) {
                startDownload(url)
            }
        }
    }

    private inner class Bridge {
        @JavascriptInterface
        fun onVideos(urls: String) {
            urls.split("\n").filter { it.isNotBlank() }.forEach { addDetected(it) }
        }
    }

    private fun addDetected(url: String) {
        if (!url.startsWith("http")) return
        runOnUiThread {
            if (detected.add(url)) updateSaveButton()
        }
    }

    private fun updateSaveButton() {
        saveButton.isEnabled = detected.isNotEmpty()
        saveButton.text =
            if (detected.isEmpty()) "감지된 동영상 없음"
            else "동영상 저장 (${detected.size}개 감지됨)"
    }

    private fun showDetectedDialog() {
        val list = detected.toList()
        if (list.isEmpty()) return
        val labels = list.map { Uri.parse(it).lastPathSegment ?: it }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("저장할 동영상 선택")
            .setItems(labels) { _, which -> startDownload(list[which]) }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun startDownload(url: String) {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownload = url
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1
            )
            return
        }
        try {
            val uri = Uri.parse(url)
            var name = uri.lastPathSegment?.substringBefore('?')
                ?.takeIf { it.contains('.') } ?: "video_${System.currentTimeMillis()}.mp4"
            name = name.replace(Regex("""[\\/:*?"<>|]"""), "_")

            val req = DownloadManager.Request(uri)
                .setTitle(name)
                .setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETION
                )
                .setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_MOVIES, "VideoSaver/$name"
                )
                .addRequestHeader("User-Agent", webView.settings.userAgentString)
                .addRequestHeader("Referer", webView.url ?: url)
            CookieManager.getInstance().getCookie(url)?.let {
                req.addRequestHeader("Cookie", it)
            }
            (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
            Toast.makeText(this, "다운로드 시작: Movies/VideoSaver/$name", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "다운로드 실패: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            pendingDownload?.let { startDownload(it) }
        } else {
            Toast.makeText(this, "저장소 권한이 필요합니다", Toast.LENGTH_SHORT).show()
        }
        pendingDownload = null
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    companion object {
        private const val SCAN_JS = """
            (function() {
              var urls = [];
              document.querySelectorAll('video, video source, source').forEach(function(el) {
                [el.currentSrc, el.src].forEach(function(u) {
                  if (u && u.indexOf('http') === 0 && urls.indexOf(u) < 0) urls.push(u);
                });
              });
              if (urls.length) VideoSaverBridge.onVideos(urls.join('\n'));
            })();
        """
    }
}
