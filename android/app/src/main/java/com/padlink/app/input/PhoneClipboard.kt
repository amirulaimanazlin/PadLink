package com.padlink.app.input

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.padlink.app.net.Clip
import java.io.ByteArrayOutputStream
import java.io.File

/** Reads and writes the phone's clipboard (text, or an image) for clipboard sync. */
object PhoneClipboard {
    private const val MAX_SIDE = 2560 // bigger images are scaled down before sending
    private const val SCREENSHOT_WINDOW_MS = 30 * 60 * 1000L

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

    /** The permission that lets [readForPc] see screenshots. */
    val screenshotPermission: String =
        if (Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_IMAGES
        else android.Manifest.permission.READ_EXTERNAL_STORAGE

    /** What was sent, for the message on screen. */
    enum class Source { Clipboard, Screenshot }

    /**
     * What to send to the PC: the clipboard, or a screenshot taken after it was set (in the last
     * 30 minutes). Taking a screenshot doesn't copy it on Android, so without this the PC would
     * get whatever picture was copied before. Screenshots are only looked at with permission.
     */
    fun readForPc(context: Context): Pair<Clip, Source>? {
        val cm = context.getSystemService(ClipboardManager::class.java)
        val clipTime = cm?.primaryClipDescription?.timestamp ?: 0L
        val shot = latestScreenshot(context)
        val now = System.currentTimeMillis()
        if (shot != null && shot.second > clipTime && now - shot.second < SCREENSHOT_WINDOW_MS) {
            runCatching { Clip.Image(loadPng(context, shot.first)) }.getOrNull()?.let { return it to Source.Screenshot }
        }
        return read(context)?.let { it to Source.Clipboard }
    }

    /** The newest screenshot and when it was taken (ms), or null (none, or no permission). */
    private fun latestScreenshot(context: Context): Pair<android.net.Uri, Long>? {
        if (ContextCompat.checkSelfPermission(context, screenshotPermission) != PackageManager.PERMISSION_GRANTED) return null
        val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val where = if (Build.VERSION.SDK_INT >= 29) "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
        else "${MediaStore.Images.Media.DATA} LIKE ?"
        return runCatching {
            context.contentResolver.query(
                images,
                arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED),
                where, arrayOf("%Screenshots%"),
                "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { c ->
                if (!c.moveToFirst()) null
                else android.content.ContentUris.withAppendedId(images, c.getLong(0)) to c.getLong(1) * 1000
            }
        }.getOrNull()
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
