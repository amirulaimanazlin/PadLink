package com.padlink.app.companion

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.padlink.app.R
import com.padlink.app.net.ConnectionState
import com.padlink.app.net.InputEvent
import com.padlink.app.net.toJson
import com.padlink.app.net.PcConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.Base64
import java.util.UUID

/** One file or text going to or coming from the PC, as the Transfers list shows it. */
data class Transfer(
    val id: String,
    val name: String,
    val outgoing: Boolean,
    val done: Long = 0,
    val total: Long = -1,
    val state: State = State.Waiting,
    val message: String? = null,
    /** A received file, to open. */
    val uri: Uri? = null,
) {
    enum class State { Waiting, Running, Done, Failed }
    val progress: Float get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
}

/**
 * Files and text between the phone and the PC. See docs/PROTOCOL.md, "Sending files and links".
 * Sending: Android's share menu → [share]; it waits for the PC if PadLink isn't connected yet.
 * Receiving: files land in Downloads/PadLink, with a notification that opens them.
 */
class Transfers(private val context: Context, private val connection: PcConnection, private val scope: CoroutineScope) {
    private val _items = MutableStateFlow<List<Transfer>>(emptyList())
    /** Newest first; finished ones stay until cleared. */
    val items: StateFlow<List<Transfer>> = _items.asStateFlow()

    private sealed interface Outgoing {
        val id: String
        data class Text(override val id: String, val text: String) : Outgoing
        data class FileRef(override val id: String, val uri: Uri) : Outgoing
    }

    private val queue = ArrayDeque<Outgoing>()
    private var worker: Job? = null

    private class Incoming(
        val id: String, val name: String, val size: Long, val out: OutputStream,
        val uri: Uri, val pendingUri: Uri?, var written: Long = 0, var next: Int = 0,
    )
    private val incoming = HashMap<String, Incoming>()

    // ------------------------------------------------------------ phone → PC

    /** Queues shared [texts] and files ([uris]); sends them as soon as the PC is connected. */
    fun share(texts: List<String>, uris: List<Uri>) {
        val added = ArrayList<Transfer>()
        synchronized(queue) {
            texts.map { it.trim() }.filter { it.isNotEmpty() }.forEach { text ->
                val id = UUID.randomUUID().toString().replace("-", "")
                queue += Outgoing.Text(id, text.take(100_000))
                added += Transfer(id, if (looksLikeLink(text)) text.take(80) else "Text: " + text.take(60), outgoing = true)
            }
            uris.forEach { uri ->
                val id = UUID.randomUUID().toString().replace("-", "")
                queue += Outgoing.FileRef(id, uri)
                val (name, size) = describe(uri)
                added += Transfer(id, name, outgoing = true, total = size)
            }
        }
        _items.update { (added.reversed() + it).take(MAX_LISTED) }
        if (worker?.isActive != true) worker = scope.launch(Dispatchers.IO) { sendQueued() }
    }

    private suspend fun sendQueued() {
        while (true) {
            val next = synchronized(queue) { queue.firstOrNull() } ?: return
            connection.state.first { it is ConnectionState.Connected }
            try {
                when (next) {
                    is Outgoing.Text -> {
                        connection.sendNow(InputEvent.ShareText(next.text).toJson())
                        set(next.id) { it.copy(state = Transfer.State.Running, message = "Sent to the PC") }
                    }
                    is Outgoing.FileRef -> sendFile(next.id, next.uri)
                }
                synchronized(queue) { queue.removeFirstOrNull() }
            } catch (e: IOException) {
                if (connection.state.value is ConnectionState.Connected) {
                    // The file itself couldn't be read: skip it.
                    synchronized(queue) { queue.removeFirstOrNull() }
                    set(next.id) { it.copy(state = Transfer.State.Failed, message = "Couldn't read it on this phone.") }
                } else {
                    set(next.id) { it.copy(state = Transfer.State.Waiting, done = 0, message = "Waiting for the PC…") }
                }
            }
        }
    }

    private fun sendFile(id: String, uri: Uri) {
        val (name, size) = describe(uri)
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("can't open")
        input.use { stream ->
            set(id) { it.copy(state = Transfer.State.Running, total = size, done = 0, message = null) }
            // The PC needs the size first; if Android doesn't say, count it (one extra read).
            val total = if (size >= 0) size else countBytes(uri)
            connection.sendNow(JSONObject().put("type", "file_start").put("id", id).put("name", name).put("size", total))
            val buffer = ByteArray(PART_BYTES)
            var index = 0
            var sent = 0L
            var shown = -1
            while (true) {
                val n = readFully(stream, buffer)
                if (n <= 0) break
                connection.sendNow(
                    JSONObject().put("type", "file_part").put("id", id).put("index", index++)
                        .put("data", Base64.getEncoder().encodeToString(buffer.copyOf(n)))
                )
                sent += n
                val percent = if (total > 0) (sent * 100 / total).toInt() else 0
                if (percent != shown) {
                    shown = percent
                    set(id) { it.copy(done = sent, total = total) }
                    progressNotification(id, name, outgoing = true, percent)
                }
            }
            connection.sendNow(JSONObject().put("type", "file_end").put("id", id))
            set(id) { it.copy(done = sent, message = "Saving on the PC…") }
        }
    }

    private fun countBytes(uri: Uri): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        context.contentResolver.openInputStream(uri)?.use { s ->
            while (true) { val n = s.read(buffer); if (n < 0) break; total += n }
        } ?: throw IOException("can't open")
        return total
    }

    private fun readFully(stream: java.io.InputStream, buffer: ByteArray): Int {
        var filled = 0
        while (filled < buffer.size) {
            val n = stream.read(buffer, filled, buffer.size - filled)
            if (n < 0) break
            filled += n
        }
        return filled
    }

    // ------------------------------------------------------------ messages from the PC

    /** Handles transfer messages from the PC (on the connection's thread); true if it was one. */
    fun handle(message: JSONObject): Boolean {
        val id = message.optString("id").take(40)
        when (message.optString("type")) {
            "share_done" -> markLatestText(if (message.optString("action") == "opened") "Opened on the PC" else "On the PC's clipboard")
            "file_saved" -> {
                cancelNotification(id)
                set(id) { it.copy(state = Transfer.State.Done, done = it.total, message = "In Downloads on the PC") }
            }
            "file_failed" -> {
                cancelNotification(id)
                set(id) { it.copy(state = Transfer.State.Failed, message = message.optString("message").take(200).ifBlank { "The PC couldn't save it." }) }
            }
            "file_start" -> receiveStart(id, message)
            "file_part" -> receivePart(id, message)
            "file_end" -> receiveEnd(id)
            "file_cancel" -> abort(id, "The PC stopped sending it.")
            else -> return false
        }
        return true
    }

    private fun markLatestText(text: String) = _items.update { list ->
        val i = list.indexOfFirst { it.outgoing && it.state == Transfer.State.Running && it.message == "Sent to the PC" }
        if (i < 0) list else list.toMutableList().also { it[i] = it[i].copy(state = Transfer.State.Done, message = text) }
    }

    private fun receiveStart(id: String, m: JSONObject) {
        val size = m.optLong("size", -1)
        if (id.isEmpty() || size < 0 || size > MAX_BYTES) return
        abort(id, null)
        val name = safeName(m.optString("name"))
        try {
            val target = createDownload(name)
            incoming[id] = Incoming(id, target.name, size, target.out, target.uri, target.pendingUri)
            _items.update { (listOf(Transfer(id, target.name, outgoing = false, total = size, state = Transfer.State.Running)) + it).take(MAX_LISTED) }
        } catch (e: Exception) {
            _items.update { (listOf(Transfer(id, name, outgoing = false, state = Transfer.State.Failed, message = "Couldn't save it on this phone.")) + it).take(MAX_LISTED) }
        }
    }

    private fun receivePart(id: String, m: JSONObject) {
        val f = incoming[id] ?: return
        try {
            if (m.optInt("index", -1) != f.next) throw IOException("out of order")
            val bytes = Base64.getDecoder().decode(m.optString("data"))
            if (bytes.size > PART_BYTES || f.written + bytes.size > f.size) throw IOException("too much data")
            f.out.write(bytes)
            f.written += bytes.size
            f.next++
            val percent = if (f.size > 0) (f.written * 100 / f.size).toInt() else 100
            if (f.next % 8 == 0 || f.written == f.size) {
                set(id) { it.copy(done = f.written) }
                progressNotification(id, f.name, outgoing = false, percent)
            }
        } catch (e: Exception) {
            abort(id, "It didn't arrive in one piece.")
        }
    }

    private fun receiveEnd(id: String) {
        val f = incoming.remove(id) ?: return
        try {
            f.out.close()
            if (f.written != f.size) throw IOException("short")
            if (f.pendingUri != null && Build.VERSION.SDK_INT >= 29) {
                context.contentResolver.update(f.pendingUri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            }
            set(id) { it.copy(state = Transfer.State.Done, done = f.size, message = "In Downloads/PadLink", uri = f.uri) }
            savedNotification(id, f.name, f.uri)
        } catch (e: Exception) {
            delete(f)
            set(id) { it.copy(state = Transfer.State.Failed, message = "It didn't arrive in one piece.") }
            cancelNotification(id)
        }
    }

    private fun abort(id: String, why: String?) {
        val f = incoming.remove(id) ?: return
        runCatching { f.out.close() }
        delete(f)
        cancelNotification(id)
        if (why != null) set(id) { it.copy(state = Transfer.State.Failed, message = why) }
    }

    private fun delete(f: Incoming) {
        runCatching { if (f.pendingUri != null) context.contentResolver.delete(f.pendingUri, null, null) else File(f.uri.path ?: "").delete() }
    }

    /** Called when the connection comes or goes: unfinished files from the PC are dropped. */
    fun onConnection(connected: Boolean) {
        if (connected) return
        scope.launch(Dispatchers.IO) {
            incoming.keys.toList().forEach { abort(it, "The connection to the PC was lost.") }
        }
    }

    fun clearFinished() = _items.update { list -> list.filter { it.state == Transfer.State.Running || it.state == Transfer.State.Waiting } }

    fun dismiss(id: String) = _items.update { list -> list.filterNot { it.id == id && it.state != Transfer.State.Running } }

    /** Opens a received file in another app. */
    fun open(t: Transfer) {
        val uri = t.uri ?: return
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeOf(t.name))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    // ------------------------------------------------------------ helpers

    private fun set(id: String, change: (Transfer) -> Transfer) = _items.update { list -> list.map { if (it.id == id) change(it) else it } }

    private fun describe(uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        var size = -1L
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { i -> c.getString(i)?.let { name = it } }
                    c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { i -> size = c.getLong(i) }
                }
            }
        }
        return safeName(name) to size
    }

    private class Target(val name: String, val out: OutputStream, val uri: Uri, val pendingUri: Uri?)

    /** Downloads/PadLink (Android 10+), else PadLink's own Downloads folder, shared through its file provider. */
    private fun createDownload(name: String): Target {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mimeOf(name))
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/PadLink")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("no MediaStore")
            val out = context.contentResolver.openOutputStream(uri) ?: throw IOException("can't write")
            return Target(name, out, uri, uri)
        }
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "PadLink").apply { mkdirs() }
        var file = File(dir, name)
        var n = 2
        while (file.exists()) file = File(dir, "${name.substringBeforeLast('.')} (${n++})" + name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" })
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        return Target(file.name, file.outputStream(), uri, null)
    }

    private fun ensureChannel(): NotificationManager {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Files with the PC", NotificationManager.IMPORTANCE_LOW))
        }
        return manager
    }

    private fun progressNotification(id: String, name: String, outgoing: Boolean, percent: Int) {
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (outgoing) "Sending to the PC" else "Receiving from the PC")
            .setContentText(name)
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setSilent(true)
            .build()
        runCatching { ensureChannel().notify(id.hashCode(), n) }
    }

    private fun savedNotification(id: String, name: String, uri: Uri) {
        val open = PendingIntent.getActivity(
            context, id.hashCode(),
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeOf(name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("From the PC: $name")
            .setContentText("Saved in Downloads/PadLink. Tap to open.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { ensureChannel().notify(id.hashCode(), n) }
    }

    private fun cancelNotification(id: String) {
        runCatching { context.getSystemService(NotificationManager::class.java).cancel(id.hashCode()) }
    }

    companion object {
        /** Raw bytes per `file_part` (48 000 Base64 characters, inside a 64 KiB frame). */
        const val PART_BYTES = 36_000
        const val MAX_BYTES = 4L * 1024 * 1024 * 1024
        private const val MAX_LISTED = 20
        private const val CHANNEL = "transfers"

        fun looksLikeLink(text: String): Boolean =
            text.trim().let { !it.any(Char::isWhitespace) && (it.startsWith("http://", true) || it.startsWith("https://", true)) }

        fun safeName(name: String): String {
            val base = name.replace('\\', '/').substringAfterLast('/')
                .map { if (it.isISOControl() || it in "<>:\"|?*") '_' else it }.joinToString("").trim().trimEnd('.')
            return base.ifEmpty { "file" }.take(150)
        }

        fun mimeOf(name: String): String =
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
    }
}
