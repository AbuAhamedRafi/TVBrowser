package com.mytvbrowser.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.Timer
import java.util.TimerTask

/**
 * TV Browser — A full Chromium-engine web browser for Android TV / Google TV.
 *
 * Engine: Android System WebView (same Chromium/Blink engine as Chrome, updated via Play Store).
 * Uses Chrome's desktop User-Agent for maximum site compatibility.
 * Supports: multi-tab, D-pad navigation, fullscreen video, homepage with quick tiles,
 *           built-in ad-domain blocking, and back-key web history navigation.
 *
 * NOTE ON EXTENSIONS: Chrome extension support requires Chrome's native extension framework
 * which is not available in embedded WebView. The underlying engine is identical to Chrome —
 * only the browser chrome extension layer is absent.
 */
class BrowserActivity : AppCompatActivity() {

    // ─── Data ───────────────────────────────────────────────────────────────────

    private data class BrowserTab(
        val webView: WebView,
        var currentUrl: String = "",
        var isLoading: Boolean = false,
        var title: String = "New Tab",
        var tabView: View? = null,
        var tabTitleView: TextView? = null,
        var tabFaviconView: ImageView? = null
    )

    private data class QuickSite(
        val name: String,
        val url: String,
        val colorHex: String,
        val initial: String
    )

    // ─── State ──────────────────────────────────────────────────────────────────

    private val tabs = mutableListOf<BrowserTab>()
    private var activeTabIndex = -1

    // ─── Views ──────────────────────────────────────────────────────────────────

    private lateinit var tabContainer: LinearLayout
    private lateinit var tabScrollView: android.widget.HorizontalScrollView
    private lateinit var webViewContainer: FrameLayout
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var homePageView: View
    private lateinit var btnBack: ImageButton
    private lateinit var btnForward: ImageButton
    private lateinit var btnRefresh: ImageButton
    private lateinit var urlBarContainer: LinearLayout
    private lateinit var tvUrl: TextView
    private lateinit var iconLock: ImageView
    private lateinit var progressBar: ProgressBar

    // ─── Fullscreen video ───────────────────────────────────────────────────────

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    // ─── Clock ──────────────────────────────────────────────────────────────────

    private var clockTimer: Timer? = null

    // ─── Quick Access Sites ──────────────────────────────────────────────────────

    private val quickSites = listOf(
        QuickSite("Google",    "https://www.google.com",    "#4285F4", "G"),
        QuickSite("YouTube",   "https://www.youtube.com",   "#FF0000", "Y"),
        QuickSite("Netflix",   "https://www.netflix.com",   "#E50914", "N"),
        QuickSite("Gmail",     "https://mail.google.com",   "#EA4335", "M"),
        QuickSite("Facebook",  "https://www.facebook.com",  "#1877F2", "F"),
        QuickSite("Reddit",    "https://www.reddit.com",    "#FF4500", "R"),
        QuickSite("Amazon",    "https://www.amazon.com",    "#FF9900", "A"),
        QuickSite("Wikipedia", "https://www.wikipedia.org", "#888888", "W")
    )

    // ─── Built-in Ad/Tracker Blocking ───────────────────────────────────────────
    // A minimal list of common ad/tracking domains. Extend as needed.

    private val blockedDomains = setOf(
        "ads.google.com", "doubleclick.net", "googlesyndication.com",
        "googletagmanager.com", "googletagservices.com", "adservice.google.com",
        "facebook.net", "connect.facebook.net",
        "scorecardresearch.com", "quantserve.com", "omtrdc.net",
        "adnxs.com", "rubiconproject.com", "openx.net",
        "pubmatic.com", "moatads.com", "taboola.com", "outbrain.com",
        "pagead2.googlesyndication.com", "tpc.googlesyndication.com"
    )

    // ════════════════════════════════════════════════════════════════════════════
    //  LIFECYCLE
    // ════════════════════════════════════════════════════════════════════════════

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Keep screen on while browsing
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContentView(R.layout.activity_browser)

        bindViews()
        setupNavListeners()
        setupHomepage()

        // Open initial tab — straight to Google
        openNewTab("https://www.google.com")
    }

    override fun onResume() {
        super.onResume()
        activeTab()?.webView?.onResume()
    }

    override fun onPause() {
        super.onPause()
        activeTab()?.webView?.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopClock()
        tabs.forEach { it.webView.destroy() }
    }

    // ════════════════════════════════════════════════════════════════════════════
    //  View BINDING
    // ════════════════════════════════════════════════════════════════════════════

    private fun bindViews() {
        tabContainer       = findViewById(R.id.tabContainer)
        tabScrollView      = findViewById(R.id.tabScrollView)
        webViewContainer   = findViewById(R.id.webViewContainer)
        fullscreenContainer = findViewById(R.id.fullscreenContainer)
        homePageView       = findViewById(R.id.homePageLayout)
        btnBack            = findViewById(R.id.btnBack)
        btnForward         = findViewById(R.id.btnForward)
        btnRefresh         = findViewById(R.id.btnRefresh)
        urlBarContainer    = findViewById(R.id.urlBarContainer)
        tvUrl              = findViewById(R.id.tvUrl)
        iconLock           = findViewById(R.id.iconLock)
        progressBar        = findViewById(R.id.progressBar)
    }

    // ════════════════════════════════════════════════════════════════════════════
    //  LISTENER SETUP
    // ════════════════════════════════════════════════════════════════════════════

    private fun setupNavListeners() {
        btnBack.setOnClickListener    { activeTab()?.webView?.goBack() }
        btnForward.setOnClickListener { activeTab()?.webView?.goForward() }

        btnRefresh.setOnClickListener {
            activeTab()?.let { tab ->
                if (tab.isLoading) tab.webView.stopLoading()
                else tab.webView.reload()
            }
        }

        // Click or focus on URL bar → open URL dialog
        urlBarContainer.setOnClickListener { showUrlDialog() }
        urlBarContainer.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) showUrlDialog()
        }

        findViewById<ImageButton>(R.id.btnNewTab).setOnClickListener  { openNewTab(null) }
        findViewById<ImageButton>(R.id.btnHome).setOnClickListener    { showHomePage() }
        findViewById<ImageButton>(R.id.btnBookmark).setOnClickListener {
            activeTab()?.let { showBookmarkToast(it.currentUrl, it.title) }
        }

        // Homepage search bar
        homePageView.findViewById<LinearLayout>(R.id.homeSearchBar)?.apply {
            setOnClickListener { showUrlDialog() }
            setOnFocusChangeListener { _, hasFocus -> if (hasFocus) showUrlDialog() }
        }
    }

    // ════════════════════════════════════════════════════════════════════════════
    //  HOMEPAGE
    // ════════════════════════════════════════════════════════════════════════════

    private fun setupHomepage() {
        val grid = homePageView.findViewById<LinearLayout>(R.id.quickAccessGrid) ?: return
        grid.removeAllViews()

        quickSites.forEach { site ->
            val tileView = layoutInflater.inflate(R.layout.item_quick_tile, grid, false)

            // Circular colored background on the initial letter view
            val tileInitial = tileView.findViewById<TextView>(R.id.tileInitial)
            tileInitial.text = site.initial
            val circle = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor(site.colorHex))
            }
            tileInitial.background = circle

            tileView.findViewById<TextView>(R.id.tileName).text = site.name

            // Click handlers
            tileView.setOnClickListener { navigateTo(site.url) }
            tileView.setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER && event.action == KeyEvent.ACTION_UP) {
                    navigateTo(site.url); true
                } else false
            }

            // Scale animation on D-pad focus (TV effect)
            tileView.setOnFocusChangeListener { v, focused ->
                v.animate()
                    .scaleX(if (focused) 1.12f else 1f)
                    .scaleY(if (focused) 1.12f else 1f)
                    .setDuration(150)
                    .start()
            }

            grid.addView(tileView)
        }
    }

    private fun showHomePage() {
        homePageView.visibility    = View.VISIBLE
        webViewContainer.visibility = View.GONE
        updateUrlBar("")
        startClock()
    }

    private fun hideHomePage() {
        homePageView.visibility    = View.GONE
        webViewContainer.visibility = View.VISIBLE
        stopClock()
    }

    // ════════════════════════════════════════════════════════════════════════════
    //  URL DIALOG
    // ════════════════════════════════════════════════════════════════════════════

    private fun showUrlDialog() {
        // Inflate custom dialog view
        val dialogView = layoutInflater.inflate(R.layout.dialog_url_input, null)
        val etUrl = dialogView.findViewById<EditText>(R.id.etUrlInput)

        // Pre-fill with current URL
        val currentUrl = activeTab()?.currentUrl ?: ""
        if (currentUrl.isNotEmpty() && currentUrl != "about:blank") {
            etUrl.setText(currentUrl)
            etUrl.selectAll()
        }

        val dialog = AlertDialog.Builder(this, R.style.UrlDialog)
            .setTitle(R.string.dialog_title)
            .setView(dialogView)
            .setPositiveButton(R.string.dialog_go) { _, _ ->
                val input = etUrl.text.toString().trim()
                if (input.isNotEmpty()) navigateTo(input)
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .create()

        // Allow pressing Enter/Go on keyboard
        etUrl.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                val input = etUrl.text.toString().trim()
                if (input.isNotEmpty()) navigateTo(input)
                dialog.dismiss()
                true
            } else false
        }

        dialog.show()
        etUrl.requestFocus()

        // Force-show soft keyboard
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(etUrl, InputMethodManager.SHOW_IMPLICIT)
    }

    // ════════════════════════════════════════════════════════════════════════════
    //  NAVIGATION
    // ════════════════════════════════════════════════════════════════════════════

    private fun navigateTo(input: String) {
        val url = when {
            input.startsWith("http://") || input.startsWith("https://") -> input
            // Looks like a domain (has dot, no spaces)
            input.contains(".") && !input.contains(" ") -> "https://$input"
            // Treat as Google search query
            else -> "https://www.google.com/search?q=${Uri.encode(input)}"
        }

        val tab = activeTab()
        if (tab != null) {
            hideHomePage()
            tab.webView.loadUrl(url)
        } else {
            openNewTab(url)
        }
    }

    // ════════════════════════════════════════════════════════════════════════════
    //  TAB MANAGEMENT
    // ════════════════════════════════════════════════════════════════════════════

    @SuppressLint("SetJavaScriptEnabled")
    private fun openNewTab(url: String?) {
        val webView = createWebView()
        val tab = BrowserTab(webView = webView)

        // Attach WebViewClient (page navigation events)
        webView.webViewClient = object : WebViewClient() {

            override fun shouldOverrideUrlLoading(
                view: WebView, request: WebResourceRequest
            ): Boolean = false  // Let WebView handle all navigation internally

            override fun shouldInterceptRequest(
                view: WebView, request: WebResourceRequest
            ): android.webkit.WebResourceResponse? {
                // Built-in ad blocking: block requests to known ad domains
                val host = request.url.host ?: return super.shouldInterceptRequest(view, request)
                if (blockedDomains.any { host.endsWith(it) }) {
                    return android.webkit.WebResourceResponse("text/plain", "utf-8",
                        java.io.ByteArrayInputStream(ByteArray(0)))
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                tab.currentUrl = url ?: ""
                tab.isLoading  = true
                if (isActiveTab(tab)) {
                    updateUrlBar(url ?: "")
                    progressBar.visibility = View.VISIBLE
                    btnRefresh.setImageResource(R.drawable.ic_stop)
                    updateNavButtons()
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                tab.currentUrl = url ?: ""
                tab.isLoading  = false
                if (isActiveTab(tab)) {
                    updateUrlBar(url ?: "")
                    progressBar.visibility = View.GONE
                    btnRefresh.setImageResource(R.drawable.ic_refresh)
                    updateNavButtons()
                }
                updateTabTitleDisplay(tab, view.title ?: "New Tab")
            }

            override fun onReceivedError(
                view: WebView, request: WebResourceRequest, error: WebResourceError
            ) {
                if (isActiveTab(tab)) {
                    progressBar.visibility = View.GONE
                    btnRefresh.setImageResource(R.drawable.ic_refresh)
                }
            }
        }

        // Attach WebChromeClient (title, progress, fullscreen video)
        webView.webChromeClient = object : WebChromeClient() {

            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (isActiveTab(tab)) progressBar.progress = newProgress
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                updateTabTitleDisplay(tab, title ?: "New Tab")
            }

            override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
                icon?.let { tab.tabFaviconView?.setImageBitmap(it) }
                tab.tabFaviconView?.visibility = if (icon != null) View.VISIBLE else View.GONE
            }

            // ── Fullscreen video (YouTube, Netflix, etc.) ──────────────────────
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) { callback.onCustomViewHidden(); return }
                customView        = view
                customViewCallback = callback
                fullscreenContainer.addView(view)
                fullscreenContainer.visibility = View.VISIBLE
                webViewContainer.visibility   = View.GONE
                hideSystemUI()
            }

            override fun onHideCustomView() {
                fullscreenContainer.removeAllViews()
                fullscreenContainer.visibility = View.GONE
                webViewContainer.visibility   = View.VISIBLE
                customViewCallback?.onCustomViewHidden()
                customView        = null
                customViewCallback = null
                showSystemUI()
            }
        }

        tabs.add(tab)
        webViewContainer.addView(webView)
        addTabViewToBar(tab)
        switchToTab(tabs.size - 1)

        if (url != null) {
            hideHomePage()
            webView.loadUrl(url)
        } else {
            showHomePage()
        }
    }

    private fun switchToTab(index: Int) {
        // Hide the currently active tab's WebView
        activeTab()?.webView?.visibility = View.INVISIBLE

        activeTabIndex = index
        val tab = tabs.getOrNull(index) ?: return

        tab.webView.visibility = View.VISIBLE
        updateTabBarSelection()
        updateUrlBar(tab.currentUrl)
        updateNavButtons()

        if (tab.currentUrl.isEmpty() || tab.currentUrl == "about:blank") {
            showHomePage()
        } else {
            hideHomePage()
        }

        // Scroll tab bar so active tab is visible
        tabScrollView.post {
            tab.tabView?.let { tv ->
                val left = tv.left
                val right = tv.right
                tabScrollView.smoothScrollTo(
                    left.coerceAtLeast(0), 0
                )
            }
        }
    }

    private fun closeTab(index: Int) {
        // If last tab: show homepage instead of destroying
        if (tabs.size == 1) {
            val tab = tabs[0]
            tab.webView.loadUrl("about:blank")
            tab.currentUrl = ""
            tab.title = "New Tab"
            updateTabTitleDisplay(tab, "New Tab")
            showHomePage()
            return
        }

        val tab = tabs[index]
        webViewContainer.removeView(tab.webView)
        tab.webView.destroy()
        tabs.removeAt(index)
        tabContainer.removeViewAt(index)

        val newIndex = when {
            activeTabIndex >= tabs.size -> tabs.size - 1
            activeTabIndex >  index     -> activeTabIndex - 1
            else                        -> activeTabIndex
        }.coerceAtLeast(0)

        activeTabIndex = -1  // force switch update
        switchToTab(newIndex)
    }

    private fun addTabViewToBar(tab: BrowserTab) {
        val tabView     = layoutInflater.inflate(R.layout.item_tab, tabContainer, false)
        val tabTitle    = tabView.findViewById<TextView>(R.id.tabTitle)
        val tabFavicon  = tabView.findViewById<ImageView>(R.id.tabFavicon)
        val btnClose    = tabView.findViewById<ImageButton>(R.id.btnCloseTab)

        tabTitle.text      = "New Tab"
        tab.tabView        = tabView
        tab.tabTitleView   = tabTitle
        tab.tabFaviconView = tabFavicon

        // Click to switch to this tab
        tabView.setOnClickListener {
            val idx = tabs.indexOf(tab)
            if (idx >= 0) switchToTab(idx)
        }
        tabView.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER && event.action == KeyEvent.ACTION_UP) {
                val idx = tabs.indexOf(tab)
                if (idx >= 0) switchToTab(idx)
                true
            } else false
        }

        // Scale animation on tab focus (TV polish)
        tabView.setOnFocusChangeListener { v, focused ->
            v.animate().scaleY(if (focused) 1.05f else 1f).setDuration(100).start()
        }

        btnClose.setOnClickListener {
            val idx = tabs.indexOf(tab)
            if (idx >= 0) closeTab(idx)
        }

        tabContainer.addView(tabView)
    }

    private fun updateTabBarSelection() {
        for (i in tabs.indices) {
            tabs[i].tabView?.isSelected = (i == activeTabIndex)
        }
    }

    private fun updateTabTitleDisplay(tab: BrowserTab, title: String) {
        tab.title = title
        tab.tabTitleView?.text = title
    }

    // ════════════════════════════════════════════════════════════════════════════
    //  WEBVIEW FACTORY
    // ════════════════════════════════════════════════════════════════════════════

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView = WebView(this).apply {
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        isFocusable             = true
        isFocusableInTouchMode  = true
        isScrollbarFadingEnabled = true

        settings.apply {
            // JavaScript — required for ~99% of modern sites
            javaScriptEnabled           = true
            javaScriptCanOpenWindowsAutomatically = true

            // Storage
            domStorageEnabled  = true
            databaseEnabled    = true

            // Media
            mediaPlaybackRequiresUserGesture = false  // autoplay on TV

            // Mixed content (http assets on https pages — common on TV sites)
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW

            // Viewport
            useWideViewPort     = true
            loadWithOverviewMode = true

            // Zoom
            setSupportZoom(true)
            builtInZoomControls  = true
            displayZoomControls  = false

            // Files / content
            allowFileAccess    = true
            allowContentAccess = true

            // Images
            loadsImagesAutomatically = true

            // Cache
            cacheMode = WebSettings.LOAD_DEFAULT

            // ── Chrome Desktop User-Agent ────────────────────────────────────
            // Impersonates Chrome 131 on Windows 10 — makes almost every site
            // serve the same desktop experience as Chrome.
            userAgentString =
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/131.0.0.0 Safari/537.36"
        }

        // Cookies
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(this@apply, true)
        }
    }

    // ════════════════════════════════════════════════════════════════════════════
    //  UI HELPERS
    // ════════════════════════════════════════════════════════════════════════════

    private fun updateUrlBar(url: String) {
        when {
            url.isEmpty() || url == "about:blank" -> {
                tvUrl.text = ""
                tvUrl.hint = getString(R.string.search_or_url)
                iconLock.visibility = View.GONE
            }
            url.startsWith("https://") -> {
                iconLock.setImageResource(R.drawable.ic_lock)
                iconLock.visibility = View.VISIBLE
                tvUrl.text = url.removePrefix("https://").trimEnd('/')
            }
            else -> {
                iconLock.visibility = View.GONE
                tvUrl.text = url.removePrefix("http://").trimEnd('/')
            }
        }
    }

    private fun updateNavButtons() {
        val tab = activeTab()
        btnBack.alpha    = if (tab?.webView?.canGoBack()    == true) 1f else 0.4f
        btnForward.alpha = if (tab?.webView?.canGoForward() == true) 1f else 0.4f
    }

    private fun showBookmarkToast(url: String, title: String) {
        android.widget.Toast.makeText(
            this,
            "Bookmarked: $title",
            android.widget.Toast.LENGTH_SHORT
        ).show()
        // TODO: persist bookmark to SharedPreferences / Room DB
    }

    // ════════════════════════════════════════════════════════════════════════════
    //  CLOCK (homepage)
    // ════════════════════════════════════════════════════════════════════════════

    private fun startClock() {
        stopClock()
        val tvTime = homePageView.findViewById<TextView>(R.id.tvTime) ?: return
        val tvDate = homePageView.findViewById<TextView>(R.id.tvDate) ?: return

        clockTimer = Timer()
        clockTimer?.scheduleAtFixedRate(object : TimerTask() {
            override fun run() {
                runOnUiThread {
                    val now = Calendar.getInstance()
                    tvTime.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now.time)
                    tvDate.text = SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(now.time)
                }
            }
        }, 0, 1000)
    }

    private fun stopClock() {
        clockTimer?.cancel()
        clockTimer = null
    }

    // ════════════════════════════════════════════════════════════════════════════
    //  FULLSCREEN / SYSTEM UI
    // ════════════════════════════════════════════════════════════════════════════

    private fun hideSystemUI() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.apply {
                hide(android.view.WindowInsets.Type.systemBars())
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )
        }
    }

    private fun showSystemUI() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.show(android.view.WindowInsets.Type.systemBars())
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        }
    }

    // ════════════════════════════════════════════════════════════════════════════
    //  HARDWARE KEY HANDLING (remote control)
    // ════════════════════════════════════════════════════════════════════════════

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_BACK -> {
                // 1. Exit fullscreen video first
                if (customView != null) {
                    activeTab()?.webView?.webChromeClient?.onHideCustomView()
                    return true
                }
                // 2. Navigate back in web history
                val tab = activeTab()
                if (tab?.webView?.canGoBack() == true) {
                    tab.webView.goBack()
                    return true
                }
                // 3. Return to homepage
                if (homePageView.visibility != View.VISIBLE) {
                    showHomePage()
                    return true
                }
                // 4. Let system handle (exit app)
            }

            // TV remote Menu / Search buttons → open URL dialog
            KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_SEARCH -> {
                showUrlDialog()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    // ════════════════════════════════════════════════════════════════════════════
    //  HELPERS
    // ════════════════════════════════════════════════════════════════════════════

    private fun activeTab()           = tabs.getOrNull(activeTabIndex)
    private fun isActiveTab(tab: BrowserTab) = tab == activeTab()
}