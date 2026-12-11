package com.bluerics.app.source

import android.content.Context
import android.util.Base64
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class StoredSmbSource(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val share: String,
    val directory: String,
    val username: String,
    val anonymous: Boolean,
)

/**
 * Keeps the list of SMB sources and encrypts each password separately with a key held in
 * the Android Keystore. Passwords are never written in plain text.
 */
class SmbCredentialStore(context: Context) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val prefs by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "smb_credentials",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    private val _sources = MutableStateFlow<List<SmbSourceConfig>>(emptyList())
    val sources: StateFlow<List<SmbSourceConfig>> = _sources.asStateFlow()

    /** Loads sources from storage. Call once at app start. */
    fun load() {
        val stored = runCatching {
            prefs.getString(KEY_SOURCES, null)?.let { json.decodeFromString<List<StoredSmbSource>>(it) }
        }.getOrNull().orEmpty()
        _sources.value = stored.map { it.toConfig() }
    }

    fun sourceById(id: String): SmbSourceConfig? = _sources.value.firstOrNull { it.id == id }

    /**
     * Adds or updates a source. An empty [config.password] keeps the already stored password
     * so the user does not have to retype it when editing other fields.
     */
    fun save(config: SmbSourceConfig) {
        val editor = prefs.edit()
        if (config.password.isNotEmpty() || !config.anonymous) {
            if (config.password.isNotEmpty()) {
                editor.putString(passwordKey(config.id), config.password)
            }
        }
        val stored = StoredSmbSource(
            id = config.id,
            name = config.name,
            host = config.host,
            port = config.port,
            share = config.share,
            directory = config.directory,
            username = config.username,
            anonymous = config.anonymous,
        )
        val list = _sources.value.filterNot { it.id == config.id } + config.copy(password = "")
        editor.putString(KEY_SOURCES, json.encodeToString(list.map { it.toStored() }))
        editor.apply()
        _sources.value = list
    }

    fun delete(id: String) {
        val editor = prefs.edit()
        editor.remove(passwordKey(id))
        val list = _sources.value.filterNot { it.id == id }
        editor.putString(KEY_SOURCES, json.encodeToString(list.map { it.toStored() }))
        editor.apply()
        _sources.value = list
    }

    /** Returns the stored password for [id], or null when none is stored. */
    fun passwordFor(id: String): String? = runCatching { prefs.getString(passwordKey(id), null) }.getOrNull()

    private fun StoredSmbSource.toConfig() = SmbSourceConfig(
        id = id,
        name = name,
        host = host,
        port = port,
        share = share,
        directory = directory,
        username = username,
        password = "",
        anonymous = anonymous,
    )

    private fun SmbSourceConfig.toStored() = StoredSmbSource(
        id = id,
        name = name,
        host = host,
        port = port,
        share = share,
        directory = directory,
        username = username,
        anonymous = anonymous,
    )

    private fun passwordKey(id: String) = "pw_${Base64.encodeToString(id.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)}"

    companion object {
        private const val TAG = "SmbCredentialStore"
        private const val KEY_SOURCES = "smb_sources"
    }
}
