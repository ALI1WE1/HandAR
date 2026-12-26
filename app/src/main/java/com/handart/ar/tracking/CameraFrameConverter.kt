package com.handart.ar.tracking

import android.graphics.Bitmap
import androidx.camera.core.ImageProxy
import com.handart.ar.core.YuvConverter
import com.handart.ar.nativecore.NativeCore
import java.nio.ByteBuffer

/**
 * Converts CameraX YUV_420_888 analysis frames to an ARGB_8888 [Bitmap] that MediaPipe can
 * consume.
 *
 * One Bitmap and one direct output buffer are reused across frames: the MediaPipe task
 * graph copies the bitmap pixels synchronously inside `detectAsync()`, so the bitmap is safe
 * to overwrite on the next frame. Only touched from the tracking worker thread.
 */
class CameraFrameConverter {

    private var bitmap: Bitmap? = null
    private var out: ByteBuffer? = null
    private var width = 0
    private var height = 0

    fun toBitmap(image: ImageProxy): Bitmap {
        val w = image.width
        val h = image.height
        if (bitmap == null || width != w || height != h) {
            bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            out = ByteBuffer.allocateDirect(w * h * 4)
            width = w
            height = h
        }
        val planes = image.planes
        val y = planes[0]
        val u = planes[1]
        val v = planes[2]
        // Each plane's buffer is positioned at its first sample; pass that offset explicitly
        // (the V plane of an interleaved YUV_420_888 image starts one byte into the buffer).
        val yBuf = y.buffer
        val uBuf = u.buffer
        val vBuf = v.buffer
        val yOff = yBuf.position()
        val uOff = uBuf.position()
        val vOff = vBuf.position()
        val dst = out!!
        val rowStride = w * 4
        dst.clear()
        if (NativeCore.available) {
            NativeCore.nativeYuvToRgba(
                yBuf, yOff, y.rowStride, y.pixelStride,
                uBuf, uOff, u.rowStride, u.pixelStride,
                vBuf, vOff, v.rowStride, v.pixelStride,
                w, h, dst, rowStride
            )
        } else {
            YuvConverter.convertToRgba(
                yBuf, yOff, y.rowStride, y.pixelStride,
                uBuf, uOff, u.rowStride, u.pixelStride,
                vBuf, vOff, v.rowStride, v.pixelStride,
                w, h, dst, rowStride
            )
        }
        val bmp = bitmap!!
        dst.position(0)
        bmp.copyPixelsFromBuffer(dst)
        return bmp
    }
}
