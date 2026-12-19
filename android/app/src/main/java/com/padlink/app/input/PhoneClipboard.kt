package com.padlink.app.input

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.content.FileProvider
import com.padlink.app.net.Clip
import java.io.ByteArrayOutputStream
import java.io.File

/** Reads and writes the phone's clipboard (text, or an image) for clipboard sync. */
object PhoneClipboard {
    private const val MAX_SIDE = 2560 // bigger images are scaled down before sending

    /** What's on the phone's clipboard, or null if it's empty / something we can't send. */
    fun read(context: Context): Clip? {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return null
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        val item = clip.getItemAt(0)
        val uri = item.uri
        val type = uri?.let { context.contentResolver.getType(it) } ?: clip.description.getMimeType(0)
        if (uri != null && type?.startsWith("image/") == true) {
            return runCatching { Clip.Image(loadPng(context, uri)) }.getOrNull()
        }
        val text = item.coerceToText(context)?.toString()
        return text?.takeIf { it.isNotEmpty() }?.let { Clip.Text(it) }
    }

    /** Puts [clip] on the phone's clipboard. */
    fun write(context: Context, clip: Clip) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        when (clip) {
            is Clip.Text -> cm.setPrimaryClip(ClipData.newPlainText("From PC", clip.text))
            is Clip.Image -> {
                val dir = File(context.cacheDir, "clipboard").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                // A new name each time, so apps don't show a cached older picture.
                val file = File(dir, "pc-${System.currentTimeMillis()}.png").apply { writeBytes(clip.png) }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                cm.setPrimaryClip(ClipData.newUri(context.contentResolver, "Image from PC", uri))
            }
        }
    }

    private fun loadPng(context: Context, uri: android.net.Uri): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val bitmap = context.contentResolver.openInputStream(uri).use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("not an image")
        val scaled = maxOf(bitmap.width, bitmap.height).let { side ->
            if (side <= MAX_SIDE) bitmap
            else Bitmap.createScaledBitmap(bitmap, bitmap.width * MAX_SIDE / side, bitmap.height * MAX_SIDE / side, true)
        }
        return ByteArrayOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
    }
}
