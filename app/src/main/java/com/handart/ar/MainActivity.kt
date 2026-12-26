package com.handart.ar

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.doOnLayout
import com.handart.ar.camera.CameraController
import com.handart.ar.core.AppConfig
import com.handart.ar.core.GestureController
import com.handart.ar.core.HandSmoother
import com.handart.ar.tracking.HandTrackingEngine
import com.handart.ar.ui.HandOverlayView
import com.handart.ar.ui.YouTubeWindowView

/**
 * HandTube: a full-screen camera view with a **floating YouTube window** and a real-time hand
 * skeleton overlay. The hand is tracked by MediaPipe; its index finger moves a virtual cursor,
 * a pinch clicks / drags / scrolls inside the window, a fist toggles play/pause and two open
 * palms show or hide the window.
 *
 * Threads: CameraX analysis -> HandTrackingEngine (worker + MediaPipe) publishes a [HandFrame];
 * a [Choreographer] loop on the UI thread smooths the landmarks at display refresh rate
 * (`HandSmoother`), runs `GestureController` and redraws `HandOverlayView`.
 */
class MainActivity : ComponentActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var windowView: YouTubeWindowView
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var overlay: HandOverlayView
    private lateinit var permissionCard: FrameLayout

    private var engine: HandTrackingEngine? = null
    private var camera: CameraController? = null
    private var cameraStarted = false
    private var cameraRequested = false

    private val smoother = HandSmoother()
    private lateinit var controller: GestureController

    // ---- Choreographer loop
    private val choreographer: Choreographer = Choreographer.getInstance()
    private var resumed = false
    private var lastTick = -1f
    private var fpsFrames = 0
    private var fpsT0 = 0f

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                permissionCard.visibility = View.GONE
                startCameraWhenReady()
            } else {
                showPermissionCard()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupWindow()
        buildUi()

        controller = GestureController(windowView)
        engine = HandTrackingEngine(this) { state, message ->
            runOnUiThread {
                when (state) {
                    HandTrackingEngine.STATE_READY -> overlay.trackingStatus = message
                    HandTrackingEngine.STATE_ERROR -> overlay.trackingStatus = "خطأ في التتبّع"
                    else -> overlay.trackingStatus = "…"
                }
            }
        }
        engine?.start()

        windowView.onFullscreen = { view ->
            fullscreenContainer.removeAllViews()
            if (view == null) {
                fullscreenContainer.visibility = View.GONE
            } else {
                fullscreenContainer.addView(
                    view,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
                fullscreenContainer.visibility = View.VISIBLE
            }
        }

        previewView.doOnLayout { maybeStartCamera() }
        overlay.doOnLayout { positionWindowOnce() }

        if (!hasCameraPermission()) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // ===================================================================== window

    private fun setupWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        hideSystemBars()
    }

    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        lastTick = -1f
        fpsFrames = 0
        windowView.resumeWeb()
        choreographer.postFrameCallback(frameCallback)
        if (hasCameraPermission()) {
            permissionCard.visibility = View.GONE
            maybeStartCamera()
        }
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        choreographer.removeFrameCallback(frameCallback)
        windowView.pauseWeb()
        // Drop stale tracking data so no "ghost hand" survives the pause.
        engine?.latestFrame = null
        smoother.reset()
        controller.reset()
        overlay.hands = emptyList()
        overlay.cursorVisible = false
        overlay.invalidate()
    }

    override fun onDestroy() {
        super.onDestroy()
        camera?.stop()
        camera = null
        engine?.close()
        engine = null
        windowView.destroyWeb()
    }

    // ===================================================================== camera

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun startCameraWhenReady() {
        previewView.doOnLayout { maybeStartCamera() }
    }

    private fun maybeStartCamera() {
        if (cameraStarted || cameraRequested) return
        if (!hasCameraPermission() || !previewView.isLaidOut) return
        cameraRequested = true
        val cam = CameraController(this, this, previewView) { proxy ->
            val eng = engine
            if (eng != null) eng.submit(proxy) else proxy.close()
        }
        camera = cam
        cam.start(
            onReady = { cameraStarted = true },
            onError = { message ->
                cameraRequested = false
                runOnUiThread {
                    overlay.trackingStatus = "الكاميرا غير متاحة"
                    overlay.message = message
                    overlay.invalidate()
                }
            }
        )
    }

    // ======================================================================== UI

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        root.addView(
            previewView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        windowView = YouTubeWindowView(this).apply { visibility = View.INVISIBLE }
        root.addView(
            windowView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        fullscreenContainer = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.BLACK)
        }
        root.addView(
            fullscreenContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        overlay = HandOverlayView(this)
        root.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        permissionCard = buildPermissionCard()
        root.addView(
            permissionCard,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        setContentView(root)

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            overlay.topInset = bars.top
            insets
        }
    }

    private var windowPositioned = false

    private fun positionWindowOnce() {
        if (windowPositioned || overlay.width == 0 || overlay.height == 0) return
        windowPositioned = true
        val w = (overlay.width * AppConfig.WINDOW_WIDTH_FRACTION).toInt()
        val h = (overlay.height * AppConfig.WINDOW_HEIGHT_FRACTION).toInt()
        val lp = windowView.layoutParams
        lp.width = w
        lp.height = h
        windowView.layoutParams = lp
        windowView.x = (overlay.width - w) * 0.5f
        windowView.y = (overlay.height - h) * 0.33f
        windowView.visibility = View.VISIBLE
    }

    private fun buildPermissionCard(): FrameLayout {
        val cardRoot = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(190, 0, 0, 0))
            visibility = View.GONE
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(22), dp(22), dp(18))
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(Color.argb(238, 16, 20, 28))
                setStroke(dp(1), Color.argb(70, 255, 255, 255))
            }
        }
        val title = TextView(this).apply {
            text = getString(R.string.permission_title)
            setTextColor(Color.WHITE)
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
        }
        val body = TextView(this).apply {
            text = getString(R.string.permission_body)
            setTextColor(Color.argb(220, 255, 255, 255))
            textSize = 14f
            setLineSpacing(0f, 1.15f)
        }
        val allow = TextView(this).apply {
            text = getString(R.string.permission_grant)
            setTextColor(Color.rgb(8, 12, 18))
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(11), dp(18), dp(11))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.rgb(79, 216, 255))
            }
            setOnClickListener { permissionLauncher.launch(Manifest.permission.CAMERA) }
        }
        val settings = TextView(this).apply {
            text = getString(R.string.permission_settings)
            setTextColor(Color.argb(220, 255, 255, 255))
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setOnClickListener {
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        }
        card.addView(title)
        card.addView(body, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        card.addView(allow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(16)
        })
        card.addView(settings, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })
        cardRoot.addView(
            card,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply {
                marginStart = dp(26)
                marginEnd = dp(26)
            }
        )
        return cardRoot
    }

    private fun showPermissionCard() {
        permissionCard.visibility = View.VISIBLE
    }

    // =============================================================== frame loop

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!resumed) return
            tick(frameTimeNanos / 1_000_000_000f)
            choreographer.postFrameCallback(this)
        }
    }

    private fun tick(tSec: Float) {
        val w = overlay.width
        val h = overlay.height
        if (w <= 0 || h <= 0) return
        val dt = if (lastTick < 0f) 0.016f else (tSec - lastTick).coerceIn(0.001f, 0.05f)
        lastTick = tSec

        val hands = smoother.update(engine?.latestFrame, tSec, w, h)
        controller.update(hands, tSec, dt, w, h)

        overlay.hands = hands
        overlay.cursorVisible = controller.cursorVisible
        overlay.cursorX = controller.cursorX
        overlay.cursorY = controller.cursorY
        overlay.pinching = controller.pinching
        overlay.pinchProgress = controller.pinchProgress
        overlay.hoverKind = controller.hoverKind
        overlay.message = controller.message
        overlay.windowHidden = windowView.visibility != View.VISIBLE
        overlay.invalidate()

        fpsFrames++
        if (fpsT0 == 0f) fpsT0 = tSec
        if (tSec - fpsT0 >= 0.5f) {
            overlay.fps = (fpsFrames / (tSec - fpsT0)).toInt()
            fpsFrames = 0
            fpsT0 = tSec
        }
    }
}
