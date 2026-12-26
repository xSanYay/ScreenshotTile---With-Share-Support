package com.github.cvzi.screenshottile.services

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.content.FileProvider
import com.github.cvzi.screenshottile.BuildConfig
import java.io.File

internal class AresScreenshotPreview {
    private val main = Handler(Looper.getMainLooper())
    private var overlay: View? = null
    private var window: WindowManager? = null
    private val expire = Runnable { dismiss() }

    fun dismiss() {
        main.removeCallbacks(expire)
        overlay?.let { window?.removeViewImmediate(it) }
        overlay = null
        window = null
    }

    fun show(context: Context, manager: WindowManager, bitmap: Bitmap) {
        dismiss()
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.rgb(33, 36, 42))
                cornerRadius = dp(16).toFloat()
            }
            setPadding(dp(12), dp(12), dp(12), dp(8))
        }
        panel.addView(ImageView(context).apply {
            setImageBitmap(bitmap)
            contentDescription = "Screenshot preview"
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, dp(220), dp(145))
        val controls = LinearLayout(context).apply { gravity = Gravity.CENTER }
        val send = Button(context).apply {
            text = "Send to Ares"
            setOnClickListener {
                dismiss()
                val app = context.applicationContext
                Thread {
                    val error = runCatching { enqueue(app, bitmap) }
                        .getOrElse { "Couldn’t send. Install an Ares build signed with the same key." }
                    main.post {
                        Toast.makeText(app, error ?: "Queued in Ares", Toast.LENGTH_LONG).show()
                    }
                }.start()
            }
        }
        controls.addView(send)
        controls.addView(Button(context).apply {
            text = "Done"
            setOnClickListener { dismiss() }
        })
        panel.addView(controls)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_SECURE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(48)
        }
        try {
            manager.addView(panel, params)
            window = manager
            overlay = panel
            main.postDelayed(expire, 20_000)
        } catch (_: WindowManager.BadTokenException) {
            // The accessibility connection ended before the preview could show.
        }
    }

    private fun enqueue(context: Context, bitmap: Bitmap): String? {
        val base = "com.hermesagent.hermes_android"
        val candidates = if (BuildConfig.DEBUG) listOf("$base.dev", base) else listOf(base)
        val target = candidates.firstOrNull { pkg ->
            context.packageManager.resolveContentProvider("$pkg.screenshot_intake", 0)?.packageName == pkg &&
                context.packageManager.checkSignatures(context.packageName, pkg) == PackageManager.SIGNATURE_MATCH
        } ?: return "Install an Ares build signed with the same key."
        val directory = File(context.cacheDir, "ares-intake").apply { mkdirs() }
        val image = File.createTempFile("capture-", ".jpg", directory)
        try {
            image.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 94, it)) }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", image)
            val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
            context.grantUriPermission(target, uri, read)
            try {
                val result = context.contentResolver.call(
                    Uri.parse("content://$target.screenshot_intake"), "enqueue", uri.toString(), null
                )
                return if (result?.getBoolean("queued") == true) null
                    else result?.getString("error") ?: "Ares couldn’t queue the screenshot."
            } finally {
                context.revokeUriPermission(uri, read)
            }
        } finally {
            image.delete()
        }
    }
}
