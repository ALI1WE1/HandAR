package com.handart.ar

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.handart.ar.camera.CameraController
import com.handart.ar.core.ViewMapper
import com.handart.ar.render.ArRenderer
import com.handart.ar.render.CameraBackgroundRenderer
import com.handart.ar.scene.SceneController
import com.handart.ar.tracking.HandTrackingEngine
import com.handart.ar.ui.GlassButton
import com.handart.ar.ui.GlassPanelView
import com.handart.ar.ui.HudOverlayView
import com.handart.ar.ui.PropertiesPanelView

/**
 * Single-screen AR experience:
 *
 *   GLSurfaceView (camera + 3D scene + bloom)
 *     |- HudOverlayView (fingertip cursor, pinch/fist indicators, status chip)
 *     |- overlayContainer (glass buttons, properties panel, permission card)
 *
 * All simulation happens on the GL thread; UI callbacks are marshalled with
 * [GLSurfaceView.queueEvent] and [runOnUiThread].
 */
class MainActivity : ComponentActivity() {

    private lateinit var glView: GLSurfaceView
    private lateinit var hudView: HudOverlayView
    private lateinit var overlayContainer: FrameLayout
    private lateinit var bottomContainer: LinearLayout
    private lateinit var panel: GlassPanelView
    private lateinit var propertiesPanel: PropertiesPanelView
    private lateinit var hideButton: GlassButton
    private lateinit var permissionOverlay: FrameLayout

    private lateinit var mapper: ViewMapper
    private lateinit var scene: SceneController
    private lateinit var cameraBackground: CameraBackgroundRenderer
    private lateinit var renderer: ArRenderer

    private var engine: HandTrackingEngine? = null
    private var camera: CameraController? = null
    private var cameraStarted = false
    private var uiHidden = false
    private var propertiesVisible = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCameraAndTracking() else showPermissionOverlay()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupWindow()

        mapper = ViewMapper()
        scene = SceneController(mapper)
        cameraBackground = CameraBackgroundRenderer(this)
        renderer = ArRenderer(mapper, scene, cameraBackground) { snapshot -> hudView.submit(snapshot) }

        buildUi()

        scene.onSelectionChanged = { info ->
            runOnUiThread { if (propertiesVisible) propertiesPanel.bind(info) }
        }
        scene.onHudToggleRequested = {
            runOnUiThread { setUiHidden(!uiHidden) }
        }

        if (hasCameraPermission()) {
            startCameraAndTracking()
        } else {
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
        glView.onResume()
        // The user may have granted the permission from the system settings screen.
        if (!cameraStarted && hasCameraPermission()) startCameraAndTracking()
    }

    override fun onPause() {
        super.onPause()
        // Destroying the GL context invalidates the camera SurfaceTexture; retire it and
        // drop stale tracking data so the scene does not keep a "ghost" hand after resume.
        glView.onPause()
        cameraBackground.onGlPaused()
        engine?.latestFrame = null
    }

    override fun onDestroy() {
        super.onDestroy()
        camera?.stop()
        cameraBackground.release()
        engine?.close()
    }

    // ======================================================================= UI

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 24, 0)
            preserveEGLContextOnPause = false
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        root.addView(glView, FrameLayout.LayoutParams(MATCH, MATCH))

        hudView = HudOverlayView(this)
        root.addView(hudView, FrameLayout.LayoutParams(MATCH, MATCH))

        overlayContainer = FrameLayout(this)
        root.addView(overlayContainer, FrameLayout.LayoutParams(MATCH, MATCH))

        // ---- hide-UI pill (top right)
        hideButton = makeButton(getString(R.string.btn_hide_ui)) { setUiHidden(true) }
        overlayContainer.addView(
            hideButton,
            FrameLayout.LayoutParams(WRAP, dp(38)).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = dp(14)
                marginEnd = dp(14)
            }
        )

        // ---- bottom area: properties panel + main glass panel
        bottomContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        propertiesPanel = PropertiesPanelView(this).apply { visibility = View.GONE }
        propertiesPanel.onClose = { showProperties(false) }
        propertiesPanel.onScaleChanged = { s -> glView.queueEvent { scene.setSelectedScale(s) } }
        propertiesPanel.onColorChanged = { i -> glView.queueEvent { scene.setSelectedColorIndex(i) } }
        bottomContainer.addView(
            propertiesPanel,
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10) }
        )

        panel = GlassPanelView(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(
            makeButton(getString(R.string.btn_create), accent = true) { glView.queueEvent { scene.createCubeCenter() } },
            LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(4) }
        )
        row1.addView(
            makeButton(getString(R.string.btn_delete)) { glView.queueEvent { scene.deleteSelected() } },
            LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(4) }
        )
        panel.addView(row1, LinearLayout.LayoutParams(MATCH, WRAP))

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(
            makeButton(getString(R.string.btn_reset)) {
                glView.queueEvent { scene.resetScene() }
                showProperties(false)
            },
            LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(4) }
        )
        row2.addView(
            makeButton(getString(R.string.btn_props)) { showProperties(!propertiesVisible) },
            LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(4) }
        )
        panel.addView(row2, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })

        bottomContainer.addView(panel, LinearLayout.LayoutParams(MATCH, WRAP))
        overlayContainer.addView(
            bottomContainer,
            FrameLayout.LayoutParams(MATCH, WRAP).apply {
                gravity = Gravity.BOTTOM
                marginStart = dp(12)
                marginEnd = dp(12)
                bottomMargin = dp(14)
            }
        )

        // ---- permission card
        permissionOverlay = buildPermissionOverlay()
        permissionOverlay.visibility = View.GONE
        root.addView(permissionOverlay, FrameLayout.LayoutParams(MATCH, MATCH))

        setContentView(root)

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            hudView.insetTop = bars.top
            (hideButton.layoutParams as FrameLayout.LayoutParams).apply {
                topMargin = bars.top + dp(12)
            }
            (bottomContainer.layoutParams as FrameLayout.LayoutParams).apply {
                bottomMargin = bars.bottom + dp(14)
            }
            insets
        }
    }

    private fun makeButton(label: String, accent: Boolean = false, onClick: () -> Unit): GlassButton =
        GlassButton(this).apply {
            this.label = label
            this.accent = accent
            setOnClickListener { onClick() }
        }

    private fun buildPermissionOverlay(): FrameLayout {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(196, 4, 8, 18))
            isClickable = true
        }
        val card = GlassPanelView(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(20))
        }
        val title = TextView(this).apply {
            text = getString(R.string.permission_title)
            textSize = 17f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        card.addView(title, LinearLayout.LayoutParams(MATCH, WRAP))

        val body = TextView(this).apply {
            text = getString(R.string.permission_body)
            textSize = 13f
            setTextColor(Color.argb(220, 255, 255, 255))
            setLineSpacing(0f, 1.2f)
        }
        card.addView(body, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })

        val allow = GlassButton(this).apply {
            label = getString(R.string.permission_grant)
            accent = true
            setOnClickListener { permissionLauncher.launch(Manifest.permission.CAMERA) }
        }
        card.addView(allow, LinearLayout.LayoutParams(MATCH, dp(46)).apply { topMargin = dp(18) })

        val settings = GlassButton(this).apply {
            label = getString(R.string.permission_settings)
            setOnClickListener {
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                )
                startActivity(intent)
            }
        }
        card.addView(settings, LinearLayout.LayoutParams(MATCH, dp(46)).apply { topMargin = dp(8) })

        overlay.addView(
            card,
            FrameLayout.LayoutParams(MATCH, WRAP).apply {
                gravity = Gravity.CENTER
                marginStart = dp(22)
                marginEnd = dp(22)
            }
        )
        return overlay
    }

    private fun showPermissionOverlay() {
        permissionOverlay.visibility = View.VISIBLE
        hudView.statusText = "Camera permission is required"
    }

    private fun setUiHidden(hidden: Boolean) {
        uiHidden = hidden
        hudView.uiHidden = hidden
        overlayContainer.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        if (hidden) showProperties(false)
    }

    private fun showProperties(show: Boolean) {
        propertiesVisible = show
        if (show) {
            propertiesPanel.bind(null)
            propertiesPanel.visibility = View.VISIBLE
            propertiesPanel.alpha = 0f
            propertiesPanel.translationY = dp(16).toFloat()
            propertiesPanel.animate().alpha(1f).translationY(0f).setDuration(180).start()
            glView.queueEvent {
                val info = scene.selectedInfoNow()
                runOnUiThread { if (propertiesVisible) propertiesPanel.bind(info) }
            }
        } else {
            propertiesPanel.animate()
                .alpha(0f)
                .translationY(dp(16).toFloat())
                .setDuration(140)
                .withEndAction {
                    if (!propertiesVisible) propertiesPanel.visibility = View.GONE
                }
                .start()
        }
    }

    // ================================================================ camera + AI

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun startCameraAndTracking() {
        if (cameraStarted) return
        cameraStarted = true
        permissionOverlay.visibility = View.GONE
        hudView.statusText = "Loading hand tracking…"

        val eng = HandTrackingEngine(this) { state, message ->
            runOnUiThread {
                when (state) {
                    HandTrackingEngine.STATE_READY -> hudView.statusText = ""
                    HandTrackingEngine.STATE_ERROR -> hudView.statusText = "Hand tracking unavailable: $message"
                    else -> hudView.statusText = "Loading hand tracking…"
                }
            }
        }
        engine = eng
        renderer.engine = eng
        eng.start()

        val cam = CameraController(this, this) { imageProxy -> eng.submit(imageProxy) }
        camera = cam
        cam.start(
            previewSurfaceProvider = cameraBackground.surfaceProvider,
            onReady = {
                if (!eng.isReady) hudView.statusText = "Loading hand tracking…"
            },
            onError = { msg ->
                hudView.statusText = "Camera error: $msg"
            }
        )
    }

    companion object {
        private const val MATCH = FrameLayout.LayoutParams.MATCH_PARENT
        private const val WRAP = FrameLayout.LayoutParams.WRAP_CONTENT
    }
}
