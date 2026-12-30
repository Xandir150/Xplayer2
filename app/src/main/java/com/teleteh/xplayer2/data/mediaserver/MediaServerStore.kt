package com.teleteh.xplayer2.data.mediaserver

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import com.teleteh.xplayer2.BuildConfig
import com.teleteh.xplayer2.data.network.PcLinkPairingStore
import org.json.JSONObject
import java.util.UUID

/**
 * The servers the user has signed in to. Kept out of backups (see backup_rules.xml): the tokens are
 * as good as passwords.
 */
class MediaServerStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val own = context.applicationContext.getSharedPreferences(CLIENT_PREFS, Context.MODE_PRIVATE)

    fun all(): List<MediaServerAccount> = prefs.all.entries
        .mapNotNull { (id, value) -> (value as? String)?.let { read(id, it) } }
        .sortedWith(compareBy({ it.name.lowercase() }, { it.id }))

    fun find(id: String): MediaServerAccount? = prefs.getString(id, null)?.let { read(id, it) }

    fun save(account: MediaServerAccount) {
        val json = JSONObject()
            .put("kind", account.kind.name)
            .put("name", account.name)
            .put("address", account.address)
            .put("userId", account.userId)
            .put("userName", account.userName)
            .put("token", cipher.seal(account.token.toByteArray()))
        prefs.edit { putString(account.id, json.toString()) }
    }

    /** Signs out of a server; what was removed can be put back with [save]. */
    fun remove(id: String): MediaServerAccount? = find(id)?.also { prefs.edit { remove(id) } }

    fun client(): ClientIdentity {
        val id = own.getString(DEVICE_ID, null) ?: UUID.randomUUID().toString().replace("-", "").also {
            own.edit { putString(DEVICE_ID, it) }
        }
        return ClientIdentity(id, Build.MODEL.orEmpty(), BuildConfig.VERSION_NAME)
    }

    private fun read(id: String, json: String): MediaServerAccount? = try {
        val j = JSONObject(json)
        MediaServerAccount(
            kind = ServerKind.valueOf(j.getString("kind")),
            id = id,
            name = j.getString("name"),
            address = j.getString("address"),
            userId = j.optString("userId"),
            userName = j.optString("userName"),
            token = String(cipher.open(j.getString("token"))!!),
        )
    } catch (_: Exception) {
        null
    }

    private companion object {
        /** Tokens are sealed by the phone's Keystore, as the PC Link keys are. */
        val cipher by lazy { PcLinkPairingStore.KeystoreSecretCipher.createOrPlain() }

        const val PREFS = "media_servers"
        const val CLIENT_PREFS = "media_client"
        const val DEVICE_ID = "device_id"
    }
}
