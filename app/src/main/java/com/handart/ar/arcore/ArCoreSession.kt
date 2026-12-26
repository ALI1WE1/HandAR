package com.handart.ar.arcore

import android.app.Activity
import android.util.Log
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException

/**
 * Owns the ARCore [Session] and the "is ARCore installed?" dance.
 *
 * Call [prepare] and then [resume] from `Activity.onResume` (after the camera permission has
 * been granted), [pause] from `Activity.onPause` and [close] from `Activity.onDestroy`.
 * [prepare] may launch ARCore's install UI; it returns false in that case and the next
 * `onResume` (after the user returns) finishes the setup.
 */
class ArCoreSession(private val activity: Activity) {

    var session: Session? = null
        private set

    /** Human-readable status / error for the HUD, or null when everything is ready. */
    @Volatile
    var status: String? = null
        private set

    private var installRequested = false

    fun prepare(): Boolean {
        status = null
        try {
            if (ArCoreApk.getInstance().checkAvailability(activity) ==
                ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE
            ) {
                status = "This device does not support ARCore"
                return false
            }
            when (ArCoreApk.getInstance().requestInstall(activity, !installRequested)) {
                ArCoreApk.InstallStatus.INSTALL_REQUESTED -> {
                    installRequested = true
                    status = "Installing ARCore…"
                    return false
                }
                ArCoreApk.InstallStatus.INSTALLED -> Unit
                else -> Unit
            }
        } catch (e: UnavailableDeviceNotCompatibleException) {
            status = "This device does not support ARCore"
            return false
        } catch (e: UnavailableUserDeclinedInstallationException) {
            status = "ARCore installation was declined"
            return false
        } catch (t: Throwable) {
            status = "ARCore unavailable: ${t.message}"
            return false
        }

        if (session == null) {
            try {
                val s = Session(activity)
                val config = Config(s).apply {
                    planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                    updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                    lightEstimationMode = Config.LightEstimationMode.AMBIENT_INTENSITY
                    focusMode = Config.FocusMode.AUTO
                    depthMode = Config.DepthMode.DISABLED
                }
                s.configure(config)
                session = s
            } catch (t: Throwable) {
                Log.e(TAG, "Session creation failed", t)
                status = "ARCore session failed: ${t.message}"
                return false
            }
        }
        return true
    }

    /** Resumes the camera / motion tracking. Returns false and sets [status] on failure. */
    fun resume(): Boolean {
        val s = session ?: return false
        return try {
            s.resume()
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Session resume failed", t)
            status = "Camera unavailable: ${t.message}"
            false
        }
    }

    fun pause() {
        try {
            session?.pause()
        } catch (t: Throwable) {
            Log.w(TAG, "Session pause failed", t)
        }
    }

    fun close() {
        try {
            session?.close()
        } catch (t: Throwable) {
            Log.w(TAG, "Session close failed", t)
        }
        session = null
    }

    companion object {
        private const val TAG = "ArCoreSession"
    }
}
