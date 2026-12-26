package com.handart.ar.camera

import android.content.Context
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Owns the CameraX binding: a full-screen [Preview] rendered by [PreviewView] and a
 * YUV_420_888 [ImageAnalysis] stream feeding the hand tracker.
 *
 * The analysis use case is grouped with the preview through the preview's `ViewPort`, so
 * CameraX crops the analysis frames to exactly the same rectangle the user sees. That is
 * what keeps the drawn skeleton glued to the real finger on every screen aspect ratio; no
 * fixed 4:3 assumption is needed.
 */
class CameraController(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val previewView: PreviewView,
    private val onAnalysisFrame: (ImageProxy) -> Unit
) {
    private var provider: ProcessCameraProvider? = null
    private var analysisExecutor: ExecutorService? = null

    var isRunning: Boolean = false
        private set

    fun start(onReady: () -> Unit, onError: (String) -> Unit) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val cameraProvider = future.get()
                provider = cameraProvider
                bind(cameraProvider)
                isRunning = true
                onReady()
            } catch (t: Throwable) {
                Log.e(TAG, "Camera start failed", t)
                onError(t.message ?: "Camera unavailable")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun bind(cameraProvider: ProcessCameraProvider) {
        val preview = Preview.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .build()
            )
            .build()
        preview.setSurfaceProvider(ContextCompat.getMainExecutor(context), previewView.surfaceProvider)

        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(ANALYSIS_WIDTH, ANALYSIS_HEIGHT),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
            .build()

        val executor = Executors.newSingleThreadExecutor()
        analysisExecutor = executor
        analysis.setAnalyzer(executor) { imageProxy -> onAnalysisFrame(imageProxy) }

        val group = UseCaseGroup.Builder()
            .addUseCase(preview)
            .addUseCase(analysis)
        // The view port is only known once PreviewView has been laid out; when it is missing
        // the hand smoother falls back to a center-crop mapping derived from the aspect ratio.
        previewView.viewPort?.let { group.setViewPort(it) }

        cameraProvider.unbindAll()
        cameraProvider.bindToLifecycle(
            lifecycleOwner,
            CameraSelector.DEFAULT_BACK_CAMERA,
            group.build()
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
        private const val ANALYSIS_WIDTH = 640
        private const val ANALYSIS_HEIGHT = 480
    }
}
