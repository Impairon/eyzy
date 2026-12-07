package com.abo.avatarblackout

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.Toast
import android.view.WindowManager
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.content.res.Configuration
import kotlin.math.max
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun AvatarService.exportAccessibilityTreeInternal(): Uri? {
    lastExportWasUnsupported = false
    if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return null
    val root = rootInActiveWindow ?: return null
    return try {
        val pkg = runCatching { root.packageName?.toString().orEmpty() }.getOrDefault("")
        if (pkg !in AvatarService.TARGETS) {
            lastExportWasUnsupported = true
            Log.w(AvatarService.TAG, "Refusing to export an unsupported package")
            return null
        }
        val snapshot = StructureSanitizer.sanitize(TreeCapture.capture(root))
        val metrics = resources.displayMetrics
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val document = JSONObject().apply {
            put("schemaVersion", 2)
            put("source", "swizy-debug-export")
            put("privacy", "Structure only. No text, descriptions, hints, labels, or user-authored content.")
            put("device", JSONObject().apply {
                put("density", metrics.density.toDouble())
                put("widthPx", metrics.widthPixels)
                put("heightPx", metrics.heightPixels)
                put("sdk", Build.VERSION.SDK_INT)
            })
            put("root", snapshot.toJson())
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "swizy-scan-$stamp.json")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/swizy_scans")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val outputUri = contentResolver.insert(MediaStore.Files.getContentUri("external"), values) ?: return null
        try {
            contentResolver.openOutputStream(outputUri, "w")?.use { stream ->
                stream.write(document.toString().toByteArray(Charsets.UTF_8))
            } ?: throw IllegalStateException("Could not open scan output")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val ready = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                contentResolver.update(outputUri, ready, null, null)
            }
            outputUri
        } catch (error: Exception) {
            runCatching { contentResolver.delete(outputUri, null, null) }
            throw error
        }
    } catch (error: Exception) {
        Log.e(AvatarService.TAG, "Could not export accessibility structure", error)
        null
    } finally {
        runCatching { root.recycle() }
    }
}

/**
 * Key filtering is requested only while the headset feature is on, so with it off the service
 * never sees (or delays) a single key press.
 */
