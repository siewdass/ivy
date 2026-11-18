package com.nexus.voice.capture

import android.accessibilityservice.AccessibilityService
import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import android.view.Display
import android.view.accessibility.AccessibilityEvent

/**
 * Toma capturas con la API de accesibilidad (Android 11+): no hace falta el
 * diálogo de MediaProjection, pero el usuario debe activar el servicio una vez.
 */
class ScreenshotService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun shot(onDone: (Boolean) -> Unit) {
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                var bitmap: Bitmap? = null
                try {
                    bitmap = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                    onDone(bitmap != null && save(bitmap))
                } finally {
                    result.hardwareBuffer.close()
                }
            }

            override fun onFailure(errorCode: Int) {
                onDone(false)
            }
        })
    }

    private fun save(bitmap: Bitmap): Boolean = try {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "ivy-${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Ivy")
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri == null) false
        else contentResolver.openOutputStream(uri)?.use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        } != null
    } catch (e: Exception) {
        false
    }

    companion object {
        @Volatile
        private var instance: ScreenshotService? = null

        val available: Boolean get() = instance != null && Build.VERSION.SDK_INT >= 30

        /** false = servicio apagado o Android viejo; el tool avisa qué hacer. */
        fun capture(onDone: (Boolean) -> Unit): Boolean {
            val service = instance ?: return false
            if (Build.VERSION.SDK_INT < 30) return false
            service.shot(onDone)
            return true
        }
    }
}
