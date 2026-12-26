package com.handart.ar.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.handart.ar.R
import com.handart.ar.core.AppConfig

/**
 * Floating glass "window" that hosts a real YouTube session in a [WebView].
 *
 * The window is moved/resized from [com.handart.ar.core.GestureController] by changing
 * `x` / `y` / layout width & height, and receives synthetic touch events at the cursor
 * position, so the whole YouTube UI can be driven by hand without the window ever taking
 * real touch input.
 */
class YouTubeWindowView(context: Context) : FrameLayout(context) {

    companion object {
        const val BUTTON_BACK = 0
        const val BUTTON_HOME = 1
        const val BUTTON_RELOAD = 2
        const val BUTTON_NONE = -1
    }

    val webView: WebView
    private val titleBar: LinearLayout
    private val buttons = ArrayList<ImageView>()
    private val resizeHandle: ImageView
    private var hoverButton = BUTTON_NONE
    private var hoverHandle = false
    private var pressedButton = BUTTON_NONE

    /** Called with a fullscreen view when YouTube enters fullscreen, and null on exit. */
    var onFullscreen: ((View?) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()
    private val tmpRect = Rect()
    private val buttonBg: GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(20).toFloat()
        setColor(Color.argb(56, 255, 255, 255))
    }

    init {
        background = GradientDrawable().apply {
            setColor(Color.argb(232, 10, 13, 18))
            cornerRadius = dp(22).toFloat()
            setStroke(dp(1), Color.argb(70, 255, 255, 255))
        }
        clipToOutline = true
        elevation = dp(14).toFloat()

        // ------------------------------------------------------------- title bar
        titleBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(4), 0)
            setBackgroundColor(Color.argb(28, 255, 255, 255))
        }
        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(255, 0, 51))
            }
        }
        titleBar.addView(dot, LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(8) })
        val title = TextView(context).apply {
            text = "YouTube"
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            isSingleLine = true
        }
        titleBar.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        buttons.add(makeIconButton(R.drawable.ic_back) { webView.goBack() })
        buttons.add(makeIconButton(R.drawable.ic_home) { webView.loadUrl(AppConfig.YOUTUBE_URL) })
        buttons.add(makeIconButton(R.drawable.ic_refresh) { webView.reload() })
        for (b in buttons) {
            titleBar.addView(b, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(2) })
        }

        // --------------------------------------------------------------- web view
        webView = WebView(context)
        setupWebView()

        // ---------------------------------------------------------- resize handle
        resizeHandle = ImageView(context).apply {
            setImageResource(R.drawable.ic_resize)
            setColorFilter(Color.argb(235, 255, 255, 255))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(96, 0, 0, 0))
            }
            setPadding(dp(9), dp(9), dp(9), dp(9))
            alpha = 0.75f
        }

        addView(
            titleBar,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(AppConfig.TITLE_BAR_HEIGHT_DP))
        )
        addView(
            webView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                topMargin = dp(AppConfig.TITLE_BAR_HEIGHT_DP)
            }
        )
        addView(
            resizeHandle,
            LayoutParams(dp(36), dp(36), Gravity.END or Gravity.BOTTOM).apply {
                marginEnd = dp(6)
                bottomMargin = dp(6)
            }
        )
    }

    private fun makeIconButton(icon: Int, onClick: () -> Unit): ImageView =
        ImageView(context).apply {
            setImageResource(icon)
            setColorFilter(Color.WHITE)
            setPadding(dp(9), dp(9), dp(9), dp(9))
            setOnClickListener { onClick() }
        }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.setBackgroundColor(Color.BLACK)
        val s = webView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.setSupportZoom(false)
        s.builtInZoomControls = false
        s.displayZoomControls = false
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.cacheMode = WebSettings.LOAD_DEFAULT

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme?.lowercase()
                // Keep browsing inside the floating window; block intent://, youtube://, market:// …
                return !(scheme == "http" || scheme == "https")
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                onFullscreen?.invoke(view)
            }

            override fun onHideCustomView() {
                onFullscreen?.invoke(null)
            }
        }
        webView.loadUrl(AppConfig.YOUTUBE_URL)
    }

    // ----------------------------------------------------------------- geometry

    private fun rectInRoot(v: View, out: Rect) {
        out.set(0, 0, v.width, v.height)
        offsetDescendantRectToMyCoords(v, out)
        out.offset(x.toInt(), y.toInt())
    }

    fun windowContains(px: Float, py: Float): Boolean {
        if (visibility != VISIBLE) return false
        return px >= x && px <= x + width && py >= y && py <= y + height
    }

    fun titleBarContains(px: Float, py: Float): Boolean {
        if (visibility != VISIBLE) return false
        rectInRoot(titleBar, tmpRect)
        return tmpRect.contains(px.toInt(), py.toInt())
    }

    fun contentContains(px: Float, py: Float): Boolean {
        if (!windowContains(px, py)) return false
        rectInRoot(titleBar, tmpRect)
        return py >= tmpRect.bottom
    }

    fun buttonAt(px: Float, py: Float): Int {
        if (visibility != VISIBLE) return BUTTON_NONE
        for (i in buttons.indices) {
            rectInRoot(buttons[i], tmpRect)
            if (tmpRect.contains(px.toInt(), py.toInt())) return i
        }
        return BUTTON_NONE
    }

    fun resizeHandleContains(px: Float, py: Float): Boolean {
        if (visibility != VISIBLE) return false
        rectInRoot(resizeHandle, tmpRect)
        val slop = dp(10)
        return px >= tmpRect.left - slop && px <= tmpRect.right + slop &&
            py >= tmpRect.top - slop && py <= tmpRect.bottom + slop
    }

    fun contentRectInRoot(out: Rect) {
        rectInRoot(webView, out)
    }

    // -------------------------------------------------------------- interactions

    /** Visual hover feedback from the hand cursor. */
    fun setHover(button: Int, handle: Boolean) {
        if (button == hoverButton && handle == hoverHandle) return
        hoverButton = button
        hoverHandle = handle
        for (i in buttons.indices) {
            buttons[i].background = if (i == button) buttonBg else null
        }
        resizeHandle.alpha = if (handle) 1f else 0.75f
    }

    /** Visual feedback while a button is being "held" by a pinch. */
    fun setPressedButton(index: Int) {
        if (index == pressedButton) return
        pressedButton = index
        for (i in buttons.indices) {
            buttons[i].alpha = if (i == index) 0.55f else 1f
        }
    }

    fun clickButton(index: Int) {
        if (index in buttons.indices) buttons[index].performClick()
    }

    /**
     * Injects a touch event into the WebView at the given root coordinates. [action] is one of
     * MotionEvent.ACTION_DOWN / ACTION_MOVE / ACTION_UP; [downTime] must be the time of the
     * matching DOWN for MOVE / UP.
     */
    fun dispatchTouch(px: Float, py: Float, action: Int, downTime: Long): Boolean {
        rectInRoot(webView, tmpRect)
        val lx = px - tmpRect.left
        val ly = py - tmpRect.top
        val ev = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, lx, ly, 0)
        val handled = webView.dispatchTouchEvent(ev)
        ev.recycle()
        return handled
    }

    /** Toggles the first <video> on the page (YouTube keeps it in the DOM). */
    fun togglePlayPause(callback: (String) -> Unit) {
        val js = "(function(){var v=document.querySelector('video');if(!v)return 'none';" +
            "if(v.paused){v.play();return 'play';}else{v.pause();return 'pause';}})()"
        webView.evaluateJavascript(js) { raw ->
            val result = raw?.trim('"') ?: "none"
            callback(result)
        }
    }

    fun pauseWeb() {
        try {
            webView.onPause()
        } catch (_: Throwable) {
        }
    }

    fun resumeWeb() {
        try {
            webView.onResume()
        } catch (_: Throwable) {
        }
    }

    fun destroyWeb() {
        try {
            webView.destroy()
        } catch (_: Throwable) {
        }
    }
}
