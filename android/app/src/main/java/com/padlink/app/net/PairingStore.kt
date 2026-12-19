package com.padlink.app.net

import android.content.Context
import android.os.Build
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * This phone's identity and the PCs it has paired with, in app-private storage
 * (other apps can't read it).
 */
class PairingStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("padlink", Context.MODE_PRIVATE)

    val phoneId: String = prefs.getString("phone_id", null)
        ?: UUID.randomUUID().toString().replace("-", "").also { prefs.edit().putString("phone_id", it).apply() }

    val phoneName: String = listOf(Build.MANUFACTURER, Build.MODEL)
        .filter { it.isNotBlank() }
        .joinToString(" ")
        .replaceFirstChar { it.uppercase() }
        .ifBlank { "Android phone" }
        .take(60)

    private val _pairedIds = MutableStateFlow(readPairedIds())
    val pairedIds: StateFlow<Set<String>> = _pairedIds.asStateFlow()

    var lastPcId: String?
        get() = prefs.getString("last_pc", null)
        set(value) = prefs.edit().putString("last_pc", value).apply()

    fun isPaired(pcId: String) = pcId in _pairedIds.value

    fun keyFor(pcId: String): ByteArray? =
        prefs.getString("key_$pcId", null)?.let { Base64.decode(it, Base64.DEFAULT) }

    fun save(pcId: String, key: ByteArray) {
        val ids = _pairedIds.value + pcId
        prefs.edit()
            .putString("key_$pcId", key.b64())
            .putStringSet("paired", ids)
            .apply()
        _pairedIds.value = ids
    }

    fun remove(pcId: String) {
        val ids = _pairedIds.value - pcId
        prefs.edit()
            .remove("key_$pcId")
            .putStringSet("paired", ids)
            .apply()
        if (lastPcId == pcId) lastPcId = null
        _pairedIds.value = ids
    }

    private fun readPairedIds(): Set<String> = prefs.getStringSet("paired", emptySet())!!.toSet()
}
