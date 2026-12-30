package com.teleteh.xplayer2.data.network

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONObject

/** Login for one SMB server. An empty [user] means a guest connection. */
data class SmbCredentials(val user: String = "", val password: String = "", val domain: String = "") {
    val isGuest: Boolean get() = user.isBlank()
}

/** The saved folders of file servers, SMB and FTP, and their logins. */
class SmbStorage(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("smb_shares", Context.MODE_PRIVATE)

    // Kept apart from the share list so that file stays a plain name -> URI map. The URI never
    // carries the password, so it can go to the Recent list and to the player's intent safely.
    private val credPrefs: SharedPreferences =
        context.getSharedPreferences("smb_credentials", Context.MODE_PRIVATE)

    fun getAll(): List<NetworkItem.SmbShare> {
        return prefs.all.entries
            .filter { it.value is String }
            .map { (name, uri) -> NetworkItem.SmbShare(name, uri as String) }
            .sortedBy { it.name.lowercase() }
    }

    fun addOrUpdate(name: String, uri: String) {
        prefs.edit().putString(name, uri).apply()
    }

    /** What [remove] took away, for [restore]. Not a data class: its text must not show the login. */
    class Removed(val name: String, val uri: String, val host: String?, val login: String?)

    fun remove(name: String): Removed? {
        val uri = prefs.getString(name, null) ?: return null
        prefs.edit().remove(name).apply()
        // Forget the login when no other share uses the same server.
        val host = hostOf(uri)
        val login = host?.takeIf { h -> getAll().none { hostOf(it.uri) == h } }?.let(::forgetCredentials)
        return Removed(name, uri, host, login)
    }

    /** Anything saved under the same name or for the same server since then stays. */
    fun restore(removed: Removed) {
        if (!prefs.contains(removed.name)) addOrUpdate(removed.name, removed.uri)
        if (removed.host != null && removed.login != null) restoreCredentials(removed.host, removed.login)
    }

    fun saveCredentials(host: String, c: SmbCredentials) {
        val json = JSONObject().put("u", c.user).put("p", c.password).put("d", c.domain)
        credPrefs.edit().putString(host.lowercase(), json.toString()).apply()
    }

    /** Returns the login as it was stored, for [restoreCredentials]. */
    fun forgetCredentials(host: String): String? {
        val login = credPrefs.getString(host.lowercase(), null)
        credPrefs.edit { remove(host.lowercase()) }
        return login
    }

    fun restoreCredentials(host: String, login: String) {
        if (!credPrefs.contains(host.lowercase())) credPrefs.edit { putString(host.lowercase(), login) }
    }

    fun credentialsFor(host: String): SmbCredentials {
        val raw = credPrefs.getString(host.lowercase(), null) ?: return SmbCredentials()
        return try {
            val j = JSONObject(raw)
            SmbCredentials(j.optString("u"), j.optString("p"), j.optString("d"))
        } catch (_: Exception) {
            SmbCredentials()
        }
    }

    companion object {
        /**
         * What the login of the server of [uri] is saved under: its name for SMB, and for FTP, which
         * may have another login on the same machine, [FtpAddress.key].
         */
        fun hostOf(uri: String): String? =
            FtpAddress.parse(uri)?.key ?: android.net.Uri.parse(uri).host?.lowercase()
    }
}
