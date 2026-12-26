package com.handart.ar.camera

import android.content.Context
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Owns the CameraX binding: a [Preview] stream rendered directly into the GL scene through
 * a SurfaceTexture, and an [ImageAnalysis] stream feeding the hand tracker.
 */
class CameraController(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val onAnalysisFrame: (ImageProxy) -> Unit
) {
    private var provider: ProcessCameraProvider? = null
    private var analysisExecutor: ExecutorService? = null

    var isRunning: Boolean = false
        private set

    fun start(
        previewSurfaceProvider: Preview.SurfaceProvider,
        onReady: () -> Unit,
        onError: (String) -> Unit
    ) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val cameraProvider = future.get()
                provider = cameraProvider
                bind(cameraProvider, previewSurfaceProvider)
                isRunning = true
                onReady()
            } catch (t: Throwable) {
                Log.e(TAG, "Camera start failed", t)
                onError(t.message ?: "Camera unavailable")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun bind(cameraProvider: ProcessCameraProvider, surfaceProvider: Preview.SurfaceProvider) {
        // Preview and analysis MUST share the same 4:3 aspect ratio. Hand landmarks are
        // computed on the analysis image; if the preview had a different aspect, its center
        // crop would differ and the fingertip cursor would drift away from the real finger.
        val aspect43 = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY

        val previewSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspect43)
            .setResolutionStrategy(
                ResolutionStrategy(
                    Size(PREVIEW_WIDTH, PREVIEW_HEIGHT),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                )
            )
            .build()
        val preview = Preview.Builder()
            .setResolutionSelector(previewSelector)
            .build()
        preview.setSurfaceProvider(ContextCompat.getMainExecutor(context), surfaceProvider)

        val analysisSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspect43)
            .setResolutionStrategy(
                ResolutionStrategy(
                    Size(ANALYSIS_WIDTH, ANALYSIS_HEIGHT),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                )
            )
            .build()
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(analysisSelector)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()

        val executor = Executors.newSingleThreadExecutor()
        analysisExecutor = executor
        analysis.setAnalyzer(executor) { imageProxy -> onAnalysisFrame(imageProxy) }

        cameraProvider.unbindAll()
        cameraProvider.bindToLifecycle(
            lifecycleOwner,
            CameraSelector.DEFAULT_BACK_CAMERA,
            preview,
            analysis
        )
    }

    fun stop() {
        isRunning = false
        try {
            provider?.unbindAll()
        } catch (t: Throwable) {
            Log.w(TAG, "unbind failed", t)
        }
        analysisExecutor?.let {
            it.shutdown()
            try {
                // Give an in-flight frame callback a moment to finish before the tracker closes.
                it.awaitTermination(300, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        analysisExecutor = null
    }

    companion object {
        private const val TAG = "CameraController"
        private const val PREVIEW_WIDTH = 1280
        private const val PREVIEW_HEIGHT = 960
        private const val ANALYSIS_WIDTH = 640
        private const val ANALYSIS_HEIGHT = 480
    }
}
