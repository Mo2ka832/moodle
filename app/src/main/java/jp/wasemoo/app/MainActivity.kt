package jp.wasemoo.app

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var progress: LinearProgressIndicator
    private lateinit var bottomNav: BottomNavigationView
    private lateinit var deadlines: DeadlinesController
    private lateinit var prefs: AppPrefs
    private lateinit var creds: CredentialStore
    private lateinit var downloads: Downloads
    private lateinit var video: VideoController
    private lateinit var fullscreenContainer: FrameLayout
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private val guard = LoginGuard()

    @Volatile private var webAtTop = true
    private var sesskey: String? = null
    private var waitingForSesskey = false
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var seenCredVersion = 0
    private val autoLoginJs by lazy { assets.open("autologin.js").bufferedReader().use { it.readText() } }

    private val fileChooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val cb = fileCallback ?: return@registerForActivityResult
        fileCallback = null
        val data = res.data
        val uris: Array<Uri>? = if (res.resultCode == RESULT_OK && data != null) {
            val clip = data.clipData
            if (clip != null) Array(clip.itemCount) { clip.getItemAt(it).uri } else data.data?.let { arrayOf(it) }
        } else null
        cb.onReceiveValue(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = AppPrefs(this)
        creds = CredentialStore(this)
        downloads = Downloads(this).also { it.register() }
        seenCredVersion = prefs.credVersion
        AutoWatchScheduler.apply(this)

        webView = findViewById(R.id.webview)
        swipe = findViewById(R.id.swipe)
        progress = findViewById(R.id.progress)
        bottomNav = findViewById(R.id.bottom_nav)
        fullscreenContainer = findViewById(R.id.fullscreen_container)

        video = VideoController(
            activity = this,
            webView = webView,
            overlay = findViewById(R.id.video_controls),
            speedButton = findViewById<MaterialButton>(R.id.video_speed),
            fullscreenButton = findViewById<MaterialButton>(R.id.video_fullscreen),
            saveButton = findViewById<MaterialButton>(R.id.video_save),
            prefs = prefs,
            downloads = downloads,
            setImmersive = ::setVideoFullscreen,
        )

        deadlines = DeadlinesController(
            root = findViewById(R.id.deadlines),
            scope = lifecycleScope,
            sesskey = { sesskey },
            userAgent = { webView.settings.userAgentString },
            onOpen = { url -> showWeb(R.id.nav_home); webView.loadUrl(url) },
            onNeedSession = {
                sesskey = null
                waitingForSesskey = true
                webView.loadUrl(Moodle.HOME)
            },
            onLoginRequired = { showLoginNeeded() },
        )

        setupWebView()
        setupBottomNav()
        setupBack()

        if (savedInstanceState != null && webView.restoreState(savedInstanceState) != null) {
            // 復元済み
        } else {
            webView.loadUrl(urlFromIntent(intent) ?: Moodle.HOME)
        }

        if (!creds.hasCredentials()) {
            Toast.makeText(this, "設定タブでWaseda IDを保存すると、自動でログインできます", Toast.LENGTH_LONG).show()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            allowFileAccess = false
            textZoom = prefs.textZoom
            // 「アプリ内ブラウザ」と判定されてログインを拒否されないよう wv 表記を外す
            userAgentString = userAgentString.replace("; wv", "")
        }
        webView.addJavascriptInterface(Bridge(), "WaseMoo")
        video.install()

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                return when (uri.scheme) {
                    "http", "https" -> {
                        if (Hosts.isInternal(uri.host)) false
                        else if (request.hasGesture() && request.isForMainFrame) { openExternal(uri); true }
                        else false // ログイン途中のリダイレクト等はアプリ内で続ける
                    }
                    "intent" -> {
                        try {
                            val i = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME).apply {
                                addCategory(Intent.CATEGORY_BROWSABLE)
                                component = null
                                selector = null
                            }
                            startActivity(i)
                        } catch (_: Exception) {}
                        true
                    }
                    else -> { openExternal(uri); true }
                }
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                webAtTop = true
                video.onPageStarted()
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                video.onRequest(request.url)
                return null
            }

            override fun onPageCommitVisible(view: WebView, url: String) {
                if (Hosts.isMoodle(Uri.parse(url).host)) injectStyle()
            }

            override fun onPageFinished(view: WebView, url: String) {
                swipe.isRefreshing = false
                CookieManager.getInstance().flush()
                val uri = Uri.parse(url)
                if (Hosts.isMoodle(uri.host)) {
                    injectStyle()
                    injectScrollTracker()
                    fetchSesskey(uri)
                } else if (waitingForSesskey && uri.scheme?.startsWith("http") == true) {
                    // Moodle 以外（ログイン画面）に飛ばされた = 未ログイン
                    waitingForSesskey = false
                    deadlines.loginRequired()
                    showLoginNeeded()
                }
                maybeAutoLogin(uri)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.setProgressCompat(newProgress, true)
                progress.isVisible = newProgress < 100 && bottomNav.isVisible
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                fullscreenContainer.addView(
                    view,
                    FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
                )
                fullscreenContainer.isVisible = true
                setVideoFullscreen(true)
            }

            override fun onHideCustomView() {
                hideCustomView()
            }

            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams,
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                val intent = params.createIntent().apply {
                    if (params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                }
                return try {
                    fileChooser.launch(intent)
                    true
                } catch (e: ActivityNotFoundException) {
                    fileCallback = null
                    false
                }
            }
        }

        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            downloads.start(url, userAgent, contentDisposition, mimeType)
        }

        swipe.setOnRefreshListener { webView.reload() }
        swipe.setOnChildScrollUpCallback { _, _ -> !webAtTop || webView.scrollY > 0 }
    }

    private fun setupBottomNav() {
        bottomNav.setOnItemSelectedListener { item -> navigate(item.itemId) }
        bottomNav.setOnItemReselectedListener { item ->
            if (item.itemId == R.id.nav_deadlines) deadlines.load() else navigate(item.itemId)
        }
    }

    private fun navigate(id: Int): Boolean = when (id) {
        R.id.nav_home -> { showWeb(); webView.loadUrl(Moodle.HOME); true }
        R.id.nav_courses -> { showWeb(); webView.loadUrl(Moodle.COURSES); true }
        R.id.nav_notifications -> { showWeb(); webView.loadUrl(Moodle.NOTIFICATIONS); true }
        R.id.nav_deadlines -> { showDeadlines(); true }
        R.id.nav_settings -> { startActivity(Intent(this, SettingsActivity::class.java)); false }
        else -> false
    }

    private fun setupBack() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> hideCustomView()
                    video.pseudoFullscreen -> video.setPseudoFullscreen(false)
                    deadlines.isShown -> showWeb(R.id.nav_home)
                    webView.canGoBack() -> webView.goBack()
                    else -> moveTaskToBack(true)
                }
            }
        })
    }

    /** WebView を表示。checkId を渡すと、そのタブを選択状態にする（ページは読み込み直さない） */
    private fun showWeb(checkId: Int? = null) {
        findViewById<android.view.View>(R.id.deadlines).isVisible = false
        swipe.isVisible = true
        video.setPageShown(true)
        checkId?.let { bottomNav.menu.findItem(it).isChecked = true }
    }

    private fun showDeadlines() {
        swipe.isVisible = false
        video.setPageShown(false)
        findViewById<android.view.View>(R.id.deadlines).isVisible = true
        deadlines.loadIfStale()
    }

    private fun hideCustomView() {
        val v = customView ?: return
        fullscreenContainer.removeView(v)
        fullscreenContainer.isVisible = false
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        if (!video.pseudoFullscreen) setVideoFullscreen(false)
    }

    /** 動画の全画面: システムバーと下部タブを隠し、横向きにする */
    private fun setVideoFullscreen(on: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (on) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            bottomNav.isVisible = false
            progress.isVisible = false
            swipe.isEnabled = false
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
            bottomNav.isVisible = true
            swipe.isEnabled = true
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun showLoginNeeded() {
        showWeb(R.id.nav_home)
        Toast.makeText(this, "ログインが必要です", Toast.LENGTH_SHORT).show()
    }

    private fun fetchSesskey(uri: Uri) {
        webView.evaluateJavascript("(function(){try{return M.cfg.sesskey||''}catch(e){return ''}})()") { raw ->
            val key = raw?.trim()?.trim('"').orEmpty()
            if (key.isEmpty() || key == "null") return@evaluateJavascript
            val onLoginPage = uri.path.orEmpty().startsWith("/login")
            if (!onLoginPage) sesskey = key
            if (waitingForSesskey) {
                waitingForSesskey = false
                if (onLoginPage) {
                    deadlines.loginRequired()
                    showLoginNeeded()
                } else {
                    deadlines.load()
                }
            }
        }
    }

    private fun maybeAutoLogin(uri: Uri) {
        if (!prefs.autoLogin || guard.blocked) return
        if (uri.scheme != "https" || !Hosts.isCredentialHost(uri.host)) return
        // Moodle はログインページだけ
        if (Hosts.isMoodle(uri.host) && !uri.path.orEmpty().startsWith("/login")) return
        val c = creds.load()
        val cred = JSONObject().put("u", c?.first.orEmpty()).put("p", c?.second.orEmpty())
        webView.evaluateJavascript("window.__WM_CRED=$cred;\n$autoLoginJs", null)
    }

    private fun injectStyle() {
        if (!prefs.simplify) return
        val css = "#page-footer,.btn-footer-popover,.footer-popover,[data-region=\"footer-container-popover\"]" +
            "{display:none!important}"
        webView.evaluateJavascript(
            "(function(){if(document.getElementById('wm-style'))return;" +
                "var s=document.createElement('style');s.id='wm-style';s.textContent=${JSONObject.quote(css)};" +
                "(document.head||document.documentElement).appendChild(s);})()",
            null,
        )
    }

    /** Moodle 4 は #page 要素がスクロールするため、引っ張って更新の判定用に JS でスクロール位置を通知する */
    private fun injectScrollTracker() {
        webView.evaluateJavascript(
            """
            (function(){
              if(window.__wmScroll)return;window.__wmScroll=1;
              function top(){
                var p=document.getElementById('page');
                return window.scrollY<=0&&(!p||p.scrollTop<=0);
              }
              function upd(e){
                var t=e&&e.target,v=top();
                if(t&&t.nodeType===1&&t.id!=='page'&&t.scrollTop>0&&t.scrollHeight>window.innerHeight)v=false;
                try{WaseMoo.setAtTop(v);}catch(x){}
              }
              document.addEventListener('scroll',upd,{capture:true,passive:true});
              upd();
            })();
            """.trimIndent(),
            null,
        )
    }

    private fun openExternal(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "開けるアプリがありません", Toast.LENGTH_SHORT).show()
        }
    }

    private fun urlFromIntent(intent: Intent?): String? {
        val data = intent?.data ?: return null
        return if (data.scheme == "https" && Hosts.isMoodle(data.host)) data.toString() else null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        urlFromIntent(intent)?.let {
            showWeb(R.id.nav_home)
            webView.loadUrl(it)
        }
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        webView.settings.textZoom = prefs.textZoom
        if (prefs.credVersion != seenCredVersion) {
            seenCredVersion = prefs.credVersion
            guard.reset()
        }
        if (prefs.consumeReload()) {
            sesskey = null
            guard.reset()
            showWeb(R.id.nav_home)
            webView.clearHistory()
            webView.loadUrl(Moodle.HOME)
        }
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        webView.onPause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onDestroy() {
        downloads.unregister()
        webView.destroy()
        super.onDestroy()
    }

    private inner class Bridge {
        @JavascriptInterface
        fun setAtTop(top: Boolean) {
            webAtTop = top
        }

        @JavascriptInterface
        fun onAutoLogin(step: String) {
            runOnUiThread {
                guard.record(step)?.let { Toast.makeText(this@MainActivity, it, Toast.LENGTH_LONG).show() }
            }
        }
    }
}
