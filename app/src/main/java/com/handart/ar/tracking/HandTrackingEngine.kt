package com.handart.ar.tracking

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import com.handart.ar.core.AppConfig
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Wraps MediaPipe's HandLandmarker in LIVE_STREAM mode.
 *
 * Camera frames arrive on the CameraX analysis thread ([submit]); MediaPipe runs inference
 * on its own threads and delivers results through [handleResult], which publishes an
 * immutable [HandFrame] for the render thread. Nothing here blocks the GL thread or the
 * camera pipeline.
 */
class HandTrackingEngine(
    context: Context,
    private val onState: (state: Int, message: String) -> Unit
) {

    companion object {
        const val STATE_LOADING = 0
        const val STATE_READY = 1
        const val STATE_ERROR = 2
        private const val TAG = "HandTrackingEngine"
    }

    private val appContext = context.applicationContext
    private val initExecutor = Executors.newSingleThreadExecutor()
    private val sequence = AtomicLong(0)

    @Volatile
    private var landmarker: HandLandmarker? = null

    @Volatile
    var isReady: Boolean = false
        private set

    /** Latest tracking result, consumed by the render thread. */
    @Volatile
    var latestFrame: HandFrame? = null

    /** Minimum interval between two inference calls (adaptive, see ArRenderer). */
    @Volatile
    var minIntervalMs: Long = (1000L / AppConfig.ANALYSIS_FPS_NORMAL)

    @Volatile
    var framesSubmitted: Long = 0L
        private set

    @Volatile
    var resultsReceived: Long = 0L
        private set

    @Volatile
    var usingGpu: Boolean = false
        private set

    private val lock = Any()
    private var lastSubmitMs = 0L
    private var lastTimestampMs = 0L

    @Volatile
    private var closed = false

    /** Loads the model asynchronously. GPU delegate is preferred, CPU is the fallback. */
    fun start() {
        initExecutor.execute {
            var created: HandLandmarker? = null
            var gpu = true
            try {
                created = create(Delegate.GPU)
            } catch (t: Throwable) {
                Log.w(TAG, "GPU delegate unavailable, falling back to CPU", t)
                gpu = false
                try {
                    created = create(Delegate.CPU)
                } catch (t2: Throwable) {
                    Log.e(TAG, "CPU delegate failed too", t2)
                }
            }
            if (created == null) {
                onState(STATE_ERROR, "Hand tracking model could not be loaded")
                return@execute
            }
            if (closed) {
                try { created.close() } catch (_: Throwable) { }
                return@execute
            }
            landmarker = created
            usingGpu = gpu
            isReady = true
            onState(STATE_READY, if (gpu) "GPU" else "CPU")
        }
    }

    private fun create(delegate: Delegate): HandLandmarker {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(AppConfig.MODEL_ASSET)
            .setDelegate(delegate)
            .build()

        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(AppConfig.MAX_HANDS)
            .setMinHandDetectionConfidence(0.5f)
            .setMinHandPresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setResultListener { result, _ -> handleResult(result) }
            .build()

        return HandLandmarker.createFromOptions(appContext, options)
    }

    /**
     * Called on the CameraX analysis thread. Converts the frame to an upright bitmap,
     * throttles the inference rate and hands the image to MediaPipe. Always closes the proxy.
     */
    fun submit(imageProxy: ImageProxy) {
        try {
            if (landmarker == null || closed) return
            val now = SystemClock.uptimeMillis()
            if (now - lastSubmitMs < minIntervalMs) return
            lastSubmitMs = now

            val rotation = imageProxy.imageInfo.rotationDegrees
            var bitmap: Bitmap = imageProxy.toBitmap()
            if (rotation != 0) {
                val matrix = Matrix()
                matrix.postRotate(rotation.toFloat())
                val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                if (rotated !== bitmap) bitmap = rotated
            }

            // MediaPipe requires strictly increasing timestamps.
            var ts = SystemClock.uptimeMillis()
            synchronized(lock) {
                if (closed) return
                val active = landmarker ?: return
                if (ts <= lastTimestampMs) ts = lastTimestampMs + 1
                lastTimestampMs = ts
                framesSubmitted++
                active.detectAsync(BitmapImageBuilder(bitmap).build(), ts)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "detectAsync failed: ${t.message}")
        } finally {
            imageProxy.close()
        }
    }

    private fun handleResult(result: HandLandmarkerResult) {
        if (closed) return
        val landmarkLists = result.landmarks()
        val handednessLists = result.handedness()
        val hands = ArrayList<HandObservation>(landmarkLists.size)
        val usedSlots = BooleanArray(2)

        for (i in landmarkLists.indices) {
            val lms = landmarkLists[i]
            if (lms.size < HandLandmark.COUNT) continue
            val arr = FloatArray(HandLandmark.COUNT * 3)
            for (j in 0 until HandLandmark.COUNT) {
                val p = lms[j]
                arr[j * 3] = p.x()
                arr[j * 3 + 1] = p.y()
                arr[j * 3 + 2] = p.z()
            }
            val category = handednessLists.getOrNull(i)?.firstOrNull()
            val label = category?.categoryName() ?: "Unknown"
            val score = category?.score() ?: 0f

            var slot = if (label == "Left") 0 else 1
            if (usedSlots[slot]) slot = 1 - slot
            if (usedSlots[slot]) continue
            usedSlots[slot] = true

            hands.add(HandObservation(slot, arr, label, score))
        }

        resultsReceived++
        latestFrame = HandFrame(hands, SystemClock.uptimeMillis(), sequence.incrementAndGet())
    }

    fun close() {
        synchronized(lock) {
            closed = true
            latestFrame = null
        }
        initExecutor.execute {
            // Wait for any in-flight submit() before tearing the native graph down.
            synchronized(lock) {
                try {
                    landmarker?.close()
                } catch (_: Throwable) {
                }
                landmarker = null
                isReady = false
            }
        }
        initExecutor.shutdown()
    }
}
