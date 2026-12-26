package com.handart.ar.tracking

import android.content.Context
import android.media.Image
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import com.handart.ar.core.AppConfig
import com.handart.ar.core.HandScreenMapper
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Wraps MediaPipe's HandLandmarker in LIVE_STREAM mode, fed by ARCore camera frames.
 *
 * The GL thread calls [submit] with each ARCore CPU image (`frame.acquireCameraImage()`);
 * the image is converted to RGBA on a worker thread (C++ core on a device) and handed to
 * MediaPipe, which delivers results through [handleResult]. Results are published as an
 * immutable [HandFrame] for the render thread, with every landmark already mapped to screen
 * coordinates (see [HandScreenMapper]) so the HUD cursor and the gesture rays line up with
 * the real finger.
 *
 * The engine never blocks the GL thread: frames are dropped while a submission is in
 * flight or when the adaptive rate limiter says it is too early.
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
    private val worker = Executors.newSingleThreadExecutor()
    private val sequence = AtomicLong(0)
    private val inFlight = AtomicBoolean(false)
    private val converter = CameraFrameConverter()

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

    // Screen mapping for the landmarks: raw-image-normalized -> view-normalized.
    @Volatile
    private var screenAffine: FloatArray? = null

    @Volatile
    private var rotationDegrees: Int = 0

    @Volatile
    private var imageAspect: Float = 0.75f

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
     * Installs the mapping used to project landmarks onto the screen. [affine] maps raw
     * (unrotated) image-normalized coordinates to view-normalized coordinates:
     * `u = a0 + a1*x + a2*y`, `v = a3 + a4*x + a5*y`. [rotationDegrees] is the clockwise
     * rotation MediaPipe must apply to the raw image to make it upright. The upright image
     * aspect is derived from the submitted image dimensions (see [submit]).
     */
    fun setScreenMapping(affine: FloatArray, rotationDegrees: Int) {
        screenAffine = affine.copyOf()
        this.rotationDegrees = rotationDegrees
    }

    /**
     * Called on the GL thread with an ARCore CPU image. Takes ownership of [image] and
     * always closes it. Throttled / dropped frames are closed immediately.
     */
    fun submit(image: Image) {
        val active = landmarker
        if (active == null || closed) {
            image.close()
            return
        }
        val now = SystemClock.uptimeMillis()
        if (now - lastSubmitMs < minIntervalMs) {
            image.close()
            return
        }
        if (!inFlight.compareAndSet(false, true)) {
            image.close()
            return
        }
        lastSubmitMs = now
        val rotation = rotationDegrees
        imageAspect = HandScreenMapper.uprightAspect(image.width, image.height, rotation)
        val task = Runnable {
            try {
                val bitmap = converter.toBitmap(image)
                val options = ImageProcessingOptions.builder()
                    .setRotationDegrees(rotation)
                    .build()
                var ts = SystemClock.uptimeMillis()
                synchronized(lock) {
                    if (closed) return@Runnable
                    val lm = landmarker ?: return@Runnable
                    if (ts <= lastTimestampMs) ts = lastTimestampMs + 1
                    lastTimestampMs = ts
                    framesSubmitted++
                    lm.detectAsync(BitmapImageBuilder(bitmap).build(), options, ts)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "detectAsync failed: ${t.message}")
            } finally {
                image.close()
                inFlight.set(false)
            }
        }
        try {
            worker.execute(task)
        } catch (t: Throwable) {
            // Executor already shut down: release the ARCore image buffer.
            image.close()
            inFlight.set(false)
        }
    }

    private fun handleResult(result: HandLandmarkerResult) {
        if (closed) return
        val landmarkLists = result.landmarks()
        val handednessLists = result.handedness()
        val hands = ArrayList<HandObservation>(landmarkLists.size)
        val usedSlots = BooleanArray(2)
        val affine = screenAffine
        val rotation = rotationDegrees
        val tmp = FloatArray(2)

        for (i in landmarkLists.indices) {
            val lms = landmarkLists[i]
            if (lms.size < HandLandmark.COUNT) continue
            val arr = FloatArray(HandLandmark.COUNT * 3)
            val screen = FloatArray(HandLandmark.COUNT * 2)
            for (j in 0 until HandLandmark.COUNT) {
                val p = lms[j]
                val x = p.x()
                val y = p.y()
                arr[j * 3] = x
                arr[j * 3 + 1] = y
                arr[j * 3 + 2] = p.z()
                if (affine != null) {
                    HandScreenMapper.map(x, y, rotation, affine, tmp)
                    screen[j * 2] = tmp[0]
                    screen[j * 2 + 1] = tmp[1]
                } else {
                    screen[j * 2] = x
                    screen[j * 2 + 1] = y
                }
            }
            val category = handednessLists.getOrNull(i)?.firstOrNull()
            val label = category?.categoryName() ?: "Unknown"
            val score = category?.score() ?: 0f

            var slot = if (label == "Left") 0 else 1
            if (usedSlots[slot]) slot = 1 - slot
            if (usedSlots[slot]) continue
            usedSlots[slot] = true

            hands.add(HandObservation(slot, arr, label, score, screen))
        }

        resultsReceived++
        latestFrame = HandFrame(hands, SystemClock.uptimeMillis(), sequence.incrementAndGet(), imageAspect)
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
        worker.shutdown()
    }
}
