package com.soumah.kelenav

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.URLEncoder

class MainActivity : AppCompatActivity() {

    private data class BrowserTab(
        val id: Long,
        val webView: WebView,
        var title: String = "Accueil",
        var url: String = "kele://home",
        var isPrivate: Boolean = false
    )

    private lateinit var rootLayout: FrameLayout
    private lateinit var browserShell: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var securityBtn: TextView
    private lateinit var urlInput: EditText
    private lateinit var reloadBtn: TextView
    private lateinit var tabsBtn: TextView
    private lateinit var menuBtn: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var webContainer: FrameLayout
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var backBtn: TextView
    private lateinit var forwardBtn: TextView

    private lateinit var prefs: SharedPreferences
    private val tabs = mutableListOf<BrowserTab>()
    private var currentIndex = -1
    private var tabSeq = 1L

    private var desktopMode = false
    private var adBlockEnabled = true
    private var defaultUserAgent = ""

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val desktopUA =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    private val blockedHosts = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "adservice.google.com", "taboola.com", "outbrain.com",
        "popads.net", "adnxs.com", "criteo.com", "ads.yahoo.com"
    )

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uris = if (result.resultCode == RESULT_OK && result.data != null) {
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        } else null
        filePathCallback?.onReceiveValue(uris)
        filePathCallback = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("kele_browser_prefs", Context.MODE_PRIVATE)
        adBlockEnabled = prefs.getBoolean("adblock", true)

        buildUi()
        setContentView(rootLayout)

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customView != null) {
                    hideCustomView()
                    return
                }
                val tab = currentTab()
                if (tab != null && tab.webView.canGoBack()) {
                    tab.webView.goBack()
                } else if (tabs.size > 1) {
                    closeTab(currentIndex)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        val intentUrl = intent?.dataString
        if (!intentUrl.isNullOrBlank()) {
            createNewTab(intentUrl, isPrivate = false)
        } else {
            createNewTab("kele://home", isPrivate = false)
        }
    }

    private fun dp(v: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
        ).toInt()
    }

    private fun makePill(bgHex: String, strokeHex: String, radiusDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            setStroke(dp(1), Color.parseColor(strokeHex))
            cornerRadius = dp(radiusDp).toFloat()
        }
    }

    private fun makeNavButton(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener { onClick() }
        }
    }

    private fun makeNavLp(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }

    private fun buildUi() {
        rootLayout = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0B1120"))
        }

        browserShell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }

        securityBtn = TextView(this).apply {
            text = "🧭"
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(6), dp(6), dp(6))
            setOnClickListener { showQuickStatusDialog() }
        }

        urlInput = EditText(this).apply {
            hint = "Rechercher ou entrer une URL..."
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 14f
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            background = makePill("#1E293B", "#334155", 20)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setSelectAllOnFocus(true)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                    navigateTo(text.toString())
                    hideKeyboard()
                    true
                } else false
            }
        }

        reloadBtn = TextView(this).apply {
            text = "↻"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 19f
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(6), dp(6))
            setOnClickListener {
                val tab = currentTab() ?: return@setOnClickListener
                if (tab.url == "kele://home") loadHomePage(tab) else tab.webView.reload()
            }
        }

        tabsBtn = TextView(this).apply {
            text = "1"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = makePill("#1E293B", "#38BDF8", 6)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setOnClickListener { showTabsDialog() }
        }

        menuBtn = TextView(this).apply {
            text = "⋮"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(8), dp(6))
            setOnClickListener { showMainMenu() }
        }

        topBar.addView(securityBtn)
        topBar.addView(urlInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(reloadBtn)
        topBar.addView(tabsBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(4)
        })
        topBar.addView(menuBtn)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }

        webContainer = FrameLayout(this)

        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }

        backBtn = makeNavButton("◀") {
            currentTab()?.webView?.let { if (it.canGoBack()) it.goBack() }
        }
        forwardBtn = makeNavButton("▶") {
            currentTab()?.webView?.let { if (it.canGoForward()) it.goForward() }
        }
        val homeBtn = makeNavButton("🏠") {
            currentTab()?.let { loadHomePage(it) }
        }
        val favBtn = makeNavButton("★") { showBookmarksDialog() }
        val newTabBtn = makeNavButton("＋") { createNewTab("kele://home", isPrivate = false) }

        bottomBar.addView(backBtn, makeNavLp())
        bottomBar.addView(forwardBtn, makeNavLp())
        bottomBar.addView(homeBtn, makeNavLp())
        bottomBar.addView(favBtn, makeNavLp())
        bottomBar.addView(newTabBtn, makeNavLp())

        browserShell.addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        browserShell.addView(progressBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))
        browserShell.addView(webContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        browserShell.addView(bottomBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        fullscreenContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }

        rootLayout.addView(browserShell, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        rootLayout.addView(fullscreenContainer, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(tabId: Long, isPrivate: Boolean): WebView {
        val wv = WebView(this)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = !isPrivate
            databaseEnabled = !isPrivate
            allowFileAccess = true
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            if (defaultUserAgent.isEmpty()) defaultUserAgent = userAgentString
            userAgentString = if (desktopMode) desktopUA else defaultUserAgent
            if (isPrivate) cacheMode = WebSettings.LOAD_NO_CACHE
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url?.toString() ?: return false
                if (u.startsWith("http://") || u.startsWith("https://") || u.startsWith("about:") || u.startsWith("data:") || u.startsWith("blob:")) {
                    return false
                }
                if (u.startsWith("https://kele.local/")) return false
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
                } catch (_: Exception) {}
                return true
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                if (!adBlockEnabled) return null
                val host = request?.url?.host?.lowercase() ?: return null
                for (bad in blockedHosts) {
                    if (host == bad || host.endsWith("." + bad)) {
                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                }
                return null
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                val tab = tabs.find { it.id == tabId } ?: return
                if (url != null && !url.startsWith("https://kele.local/")) {
                    tab.url = url
                    val pageTitle = view?.title?.takeIf { it.isNotBlank() } ?: url
                    tab.title = pageTitle
                    if (!tab.isPrivate) saveHistoryEntry(pageTitle, url)
                }
                if (currentTab()?.id == tabId) syncToolbarWithCurrentTab()
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (currentTab()?.id == tabId) {
                    if (newProgress in 1..99) {
                        progressBar.visibility = View.VISIBLE
                        progressBar.progress = newProgress
                    } else {
                        progressBar.visibility = View.GONE
                    }
                }
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                val tab = tabs.find { it.id == tabId } ?: return
                if (!title.isNullOrBlank() && tab.url != "kele://home") {
                    tab.title = title
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                params: FileChooserParams?
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                val intent = params?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply { type = "*/*" }
                try {
                    fileChooserLauncher.launch(intent)
                } catch (_: Exception) {
                    filePathCallback = null
                }
                return true
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                fullscreenContainer.addView(view)
                fullscreenContainer.visibility = View.VISIBLE
                browserShell.visibility = View.GONE
            }

            override fun onHideCustomView() {
                hideCustomView()
            }
        }

        wv.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            if (url.startsWith("http://") || url.startsWith("https://")) {
                try {
                    val fileName = URLUtil.guessFileName(url, contentDisposition, mimetype)
                    val req = DownloadManager.Request(Uri.parse(url))
                    req.setMimeType(mimetype)
                    val cookies = CookieManager.getInstance().getCookie(url)
                    if (cookies != null) req.addRequestHeader("Cookie", cookies)
                    req.addRequestHeader("User-Agent", userAgent)
                    req.setTitle(fileName)
                    req.setDescription("Telechargement Kele-Navigateur")
                    req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                    val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                    dm.enqueue(req)
                    Toast.makeText(this, "Telechargement : " + fileName, Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "Erreur : " + e.message, Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(this, "Lien non compatible DownloadManager", Toast.LENGTH_SHORT).show()
            }
        }

        return wv
    }

    private fun hideCustomView() {
        customView?.let { fullscreenContainer.removeView(it) }
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        fullscreenContainer.visibility = View.GONE
        browserShell.visibility = View.VISIBLE
    }

    private fun currentTab(): BrowserTab? {
        return if (currentIndex in tabs.indices) tabs[currentIndex] else null
    }

    private fun createNewTab(initialUrl: String, isPrivate: Boolean) {
        val id = tabSeq++
        val wv = createConfiguredWebView(id, isPrivate)
        val tab = BrowserTab(id = id, webView = wv, isPrivate = isPrivate)
        tabs.add(tab)
        switchToTab(tabs.size - 1)
        if (initialUrl == "kele://home") {
            loadHomePage(tab)
        } else {
            navigateTo(initialUrl)
        }
    }

    private fun switchToTab(index: Int) {
        if (index !in tabs.indices) return
        currentIndex = index
        val tab = tabs[index]
        webContainer.removeAllViews()
        webContainer.addView(
            tab.webView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        syncToolbarWithCurrentTab()
    }

    private fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        val removed = tabs.removeAt(index)
        if (removed.isPrivate) {
            removed.webView.clearHistory()
            removed.webView.clearCache(true)
        }
        removed.webView.destroy()
        if (tabs.isEmpty()) {
            createNewTab("kele://home", isPrivate = false)
        } else {
            val nextIdx = (index - 1).coerceAtLeast(0).coerceAtMost(tabs.size - 1)
            switchToTab(nextIdx)
        }
    }

    private fun syncToolbarWithCurrentTab() {
        val tab = currentTab() ?: return
        tabsBtn.text = tabs.size.toString()
        val barBg = if (tab.isPrivate) "#2E1065" else "#0F172A"
        topBar.setBackgroundColor(Color.parseColor(barBg))
        bottomBar.setBackgroundColor(Color.parseColor(barBg))

        if (tab.url == "kele://home") {
            urlInput.setText("")
            securityBtn.text = if (tab.isPrivate) "🕵️" else "🧭"
        } else {
            urlInput.setText(tab.url)
            securityBtn.text = when {
                tab.isPrivate -> "🕵️"
                tab.url.startsWith("https://") -> "🔒"
                else -> "🌐"
            }
        }
        backBtn.alpha = if (tab.webView.canGoBack()) 1.0f else 0.35f
        forwardBtn.alpha = if (tab.webView.canGoForward()) 1.0f else 0.35f
    }

    private fun navigateTo(raw: String) {
        val tab = currentTab() ?: return
        val q = raw.trim()
        if (q.isEmpty() || q == "kele://home") {
            loadHomePage(tab)
            return
        }
        val target = when {
            q.startsWith("http://") || q.startsWith("https://") -> q
            !q.contains(" ") && q.contains(".") -> "https://" + q
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(q, "UTF-8")
        }
        tab.url = target
        tab.webView.loadUrl(target)
        syncToolbarWithCurrentTab()
    }

    private fun loadHomePage(tab: BrowserTab) {
        tab.url = "kele://home"
        tab.title = if (tab.isPrivate) "Onglet prive" else "Accueil"
        val bg = if (tab.isPrivate) "#1e1035" else "#0b1120"
        val card = if (tab.isPrivate) "#2e1a4d" else "#162033"
        val sub = if (tab.isPrivate) "Navigation privee active • Historique desactive" else "Rapide • Leger • Fait pour Android"
        val html = """
            <!DOCTYPE html>
            <html><head><meta name="viewport" content="width=device-width,initial-scale=1">
            <style>
              body{margin:0;font-family:sans-serif;background:$bg;color:#f1f5f9;padding:28px 18px;text-align:center;}
              h1{font-size:24px;margin:12px 0 4px;}
              p{color:#94a3b8;font-size:13px;margin:0 0 22px;}
              form{display:flex;gap:8px;max-width:460px;margin:0 auto 24px;}
              input{flex:1;padding:12px 14px;border-radius:14px;border:1px solid #334155;background:$card;color:#fff;font-size:15px;outline:none;}
              button{padding:12px 16px;border-radius:14px;border:none;background:#0ea5e9;color:#fff;font-weight:bold;font-size:15px;}
              .grid{display:grid;grid-template-columns:repeat(2,1fr);gap:10px;max-width:460px;margin:0 auto;}
              a{display:block;background:$card;color:#e2e8f0;text-decoration:none;padding:14px 10px;border-radius:14px;font-weight:bold;font-size:14px;border:1px solid #283548;}
            </style></head><body>
              <div style="font-size:44px">🧭</div>
              <h1>Kele-Navigateur</h1>
              <p>$sub</p>
              <form action="https://www.google.com/search" method="GET">
                <input name="q" placeholder="Rechercher sur Google..." required />
                <button type="submit">Go</button>
              </form>
              <div class="grid">
                <a href="https://www.google.com">🔍 Google</a>
                <a href="https://m.youtube.com">▶️ YouTube</a>
                <a href="https://fr.wikipedia.org">📚 Wikipedia</a>
                <a href="https://github.com">💻 GitHub</a>
              </div>
            </body></html>
        """.trimIndent()
        tab.webView.loadDataWithBaseURL("https://kele.local/", html, "text/html", "utf-8", null)
        syncToolbarWithCurrentTab()
    }

    private fun showTabsDialog() {
        val labels = tabs.mapIndexed { idx, t ->
            val mark = if (idx == currentIndex) "● " else "○ "
            val priv = if (t.isPrivate) "🕵️ " else ""
            mark + priv + t.title.take(28)
        }.toMutableList()
        labels.add("＋ Nouvel onglet")
        labels.add("🕵️ Nouvel onglet prive")
        if (tabs.size > 1) labels.add("✕ Fermer l'onglet actif")

        AlertDialog.Builder(this)
            .setTitle("Onglets ouverts (" + tabs.size + ")")
            .setItems(labels.toTypedArray()) { _, which ->
                when {
                    which < tabs.size -> switchToTab(which)
                    which == tabs.size -> createNewTab("kele://home", isPrivate = false)
                    which == tabs.size + 1 -> createNewTab("kele://home", isPrivate = true)
                    else -> closeTab(currentIndex)
                }
            }
            .show()
    }

    private fun showMainMenu() {
        val tab = currentTab() ?: return
        val items = arrayOf(
            "★ Ajouter aux favoris",
            "📚 Voir les favoris",
            "🕘 Historique",
            if (desktopMode) "📱 Passer en mode Mobile" else "🖥 Passer en mode PC",
            if (adBlockEnabled) "🛡 Bloqueur pubs : ACTIF" else "🛡 Bloqueur pubs : INACTIF",
            "🕵️ Nouvel onglet prive",
            "🔗 Copier le lien",
            "🏠 Accueil"
        )
        AlertDialog.Builder(this)
            .setTitle("Menu Kele-Navigateur")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> addBookmark(tab.title, tab.url)
                    1 -> showBookmarksDialog()
                    2 -> showHistoryDialog()
                    3 -> toggleDesktopMode()
                    4 -> toggleAdBlock()
                    5 -> createNewTab("kele://home", isPrivate = true)
                    6 -> copyCurrentUrl(tab.url)
                    7 -> loadHomePage(tab)
                }
            }
            .show()
    }

    private fun showQuickStatusDialog() {
        val tab = currentTab() ?: return
        val msg = StringBuilder()
            .appendLine("URL : " + tab.url)
            .appendLine("Mode PC : " + (if (desktopMode) "Oui" else "Non"))
            .appendLine("Bloqueur pubs : " + (if (adBlockEnabled) "Actif" else "Inactif"))
            .append("Onglet prive : " + (if (tab.isPrivate) "Oui" else "Non"))
            .toString()
        AlertDialog.Builder(this)
            .setTitle("Infos de la page")
            .setMessage(msg)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun toggleDesktopMode() {
        desktopMode = !desktopMode
        tabs.forEach {
            it.webView.settings.userAgentString = if (desktopMode) desktopUA else defaultUserAgent
        }
        currentTab()?.let { if (it.url != "kele://home") it.webView.reload() }
        Toast.makeText(this, if (desktopMode) "Mode PC active" else "Mode Mobile active", Toast.LENGTH_SHORT).show()
    }

    private fun toggleAdBlock() {
        adBlockEnabled = !adBlockEnabled
        prefs.edit().putBoolean("adblock", adBlockEnabled).apply()
        currentTab()?.let { if (it.url != "kele://home") it.webView.reload() }
        Toast.makeText(this, if (adBlockEnabled) "Bloqueur pubs active" else "Bloqueur pubs desactive", Toast.LENGTH_SHORT).show()
    }

    private fun copyCurrentUrl(url: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("URL", url))
        Toast.makeText(this, "Lien copie !", Toast.LENGTH_SHORT).show()
    }

    private fun addBookmark(title: String, url: String) {
        if (url == "kele://home") {
            Toast.makeText(this, "Ouvre un site avant d'ajouter aux favoris", Toast.LENGTH_SHORT).show()
            return
        }
        val arr = JSONArray(prefs.getString("bookmarks", "[]") ?: "[]")
        val obj = JSONObject().put("title", title).put("url", url)
        arr.put(obj)
        prefs.edit().putString("bookmarks", arr.toString()).apply()
        Toast.makeText(this, "Ajoute aux favoris !", Toast.LENGTH_SHORT).show()
    }

    private fun showBookmarksDialog() {
        val arr = JSONArray(prefs.getString("bookmarks", "[]") ?: "[]")
        if (arr.length() == 0) {
            Toast.makeText(this, "Aucun favori enregistre", Toast.LENGTH_SHORT).show()
            return
        }
        val titles = Array(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            "★ " + o.optString("title", o.optString("url"))
        }
        AlertDialog.Builder(this)
            .setTitle("Favoris")
            .setItems(titles) { _, i ->
                navigateTo(arr.getJSONObject(i).optString("url"))
            }
            .setNeutralButton("Tout effacer") { _, _ ->
                prefs.edit().putString("bookmarks", "[]").apply()
                Toast.makeText(this, "Favoris effaces", Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton("Fermer", null)
            .show()
    }

    private fun saveHistoryEntry(title: String, url: String) {
        val arr = JSONArray(prefs.getString("history", "[]") ?: "[]")
        val next = JSONArray()
        next.put(JSONObject().put("title", title).put("url", url))
        for (i in 0 until arr.length().coerceAtMost(39)) {
            val item = arr.getJSONObject(i)
            if (item.optString("url") != url) next.put(item)
        }
        prefs.edit().putString("history", next.toString()).apply()
    }

    private fun showHistoryDialog() {
        val arr = JSONArray(prefs.getString("history", "[]") ?: "[]")
        if (arr.length() == 0) {
            Toast.makeText(this, "Historique vide", Toast.LENGTH_SHORT).show()
            return
        }
        val titles = Array(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            o.optString("title", o.optString("url")).take(42)
        }
        AlertDialog.Builder(this)
            .setTitle("Historique recent")
            .setItems(titles) { _, i ->
                navigateTo(arr.getJSONObject(i).optString("url"))
            }
            .setNeutralButton("Effacer") { _, _ ->
                prefs.edit().putString("history", "[]").apply()
                Toast.makeText(this, "Historique efface", Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton("Fermer", null)
            .show()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(urlInput.windowToken, 0)
    }
}
