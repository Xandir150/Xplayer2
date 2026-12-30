package com.teleteh.xplayer2.ui.mediaserver

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.widget.doAfterTextChanged
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.mediaserver.EmbyApi
import com.teleteh.xplayer2.data.mediaserver.FoundServer
import com.teleteh.xplayer2.data.mediaserver.MediaServerAccount
import com.teleteh.xplayer2.data.mediaserver.MediaServerException
import com.teleteh.xplayer2.data.mediaserver.MediaServerStore
import com.teleteh.xplayer2.data.mediaserver.PlexAccount
import com.teleteh.xplayer2.data.mediaserver.ServerKind
import com.teleteh.xplayer2.ui.Sbs3dDialog
import com.teleteh.xplayer2.ui.glasses.HeadMenu
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A sign-in that was started; [active] until it has ended or was given up. */
internal fun interface SignInHandle {
    fun active(): Boolean
}

/**
 * Asks who signs in to [server] and keeps what the server gives for it; [signedIn] runs then.
 * Closing the dialog gives it up.
 */
internal fun showServerSignIn(
    context: Context,
    scope: CoroutineScope,
    server: FoundServer,
    userName: String = "",
    signedIn: (MediaServerAccount) -> Unit,
): SignInHandle = if (server.kind == ServerKind.PLEX) {
    val waiting = PlexSignIn(context, scope, server, signedIn).start()
    SignInHandle { waiting.isActive }
} else {
    val dialog = showPasswordSignIn(context, scope, server, userName, signedIn)
    SignInHandle { dialog.isShowing }
}

private fun showPasswordSignIn(
    context: Context,
    scope: CoroutineScope,
    server: FoundServer,
    userName: String,
    signedIn: (MediaServerAccount) -> Unit,
): Dialog {
    val store = MediaServerStore(context)
    val form = LayoutInflater.from(context).inflate(R.layout.dialog_media_sign_in, null)
    val user = form.findViewById<EditText>(R.id.etServerUser)
    val password = form.findViewById<EditText>(R.id.etServerPassword)
    val error = form.findViewById<TextView>(R.id.tvServerError)
    val button = form.findViewById<View>(R.id.btnSignIn)
    user.setText(userName)
    var asking: Job? = null

    val dialog = Sbs3dDialog.builder(context)
        .setTitle(server.name)
        .setFormSheet(form)
        .setNegativeButton(R.string.common_cancel, null)
        .setOnDismissListener { asking?.cancel() }
        .show()

    fun refuse(@StringRes message: Int) {
        error.setText(message)
        error.visibility = View.VISIBLE
        button.isEnabled = true
    }

    fun submit() {
        if (asking?.isActive == true) return
        val name = user.text.toString().trim()
        if (name.isEmpty()) {
            refuse(R.string.smb_username_error)
            user.requestFocus()
            return
        }
        button.isEnabled = false
        error.visibility = View.GONE
        asking = scope.launch {
            val account = try {
                EmbyApi.signIn(server, name, password.text.toString(), store.client())
            } catch (e: CancellationException) {
                throw e
            } catch (e: MediaServerException) {
                refuse(if (e.unauthorized) R.string.media_server_wrong_password else R.string.media_server_sign_in_failed)
                return@launch
            } catch (_: Exception) {
                refuse(R.string.playback_server_unavailable)
                return@launch
            }
            store.save(account)
            dialog.dismiss()
            signedIn(account)
        }
    }

    button.setOnClickListener { submit() }
    password.setOnEditorActionListener { _, action, _ ->
        (action == EditorInfo.IME_ACTION_DONE).also { if (it) submit() }
    }
    for (field in listOf(user, password)) field.doAfterTextChanged { error.visibility = View.GONE }
    return dialog
}

/** The user allows the app on Plex's own page; the app waits for that. */
private class PlexSignIn(
    private val context: Context,
    private val scope: CoroutineScope,
    private val server: FoundServer,
    private val signedIn: (MediaServerAccount) -> Unit,
) {
    fun start(): Job {
        val store = MediaServerStore(context)
        val client = store.client()
        var waiting: Job? = null
        var dialog: Dialog? = null
        fun fail(@StringRes message: Int) {
            dialog?.dismiss()
            HeadMenu.tell(context, message, Toast.LENGTH_LONG)
        }
        val job = scope.launch {
            try {
                val pin = PlexAccount.requestPin(client)
                val opened = try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(pin.page)))
                    true
                } catch (_: ActivityNotFoundException) {
                    false
                }
                // A box without a browser gets a short code to type on another device.
                val asked = if (opened) pin else PlexAccount.requestPin(client, short = true)
                dialog = Sbs3dDialog.builder(context)
                    .setTitle(server.name)
                    .setMessage(
                        if (opened) context.getString(R.string.media_server_plex_allow)
                        else context.getString(R.string.media_server_plex_code, asked.code)
                    )
                    .setNegativeButton(R.string.common_cancel) { _, _ -> waiting?.cancel() }
                    .setOnCancelListener { waiting?.cancel() }
                    .show()
                val token = PlexAccount.awaitToken(asked, client) ?: return@launch fail(R.string.media_server_sign_in_failed)
                val account = PlexAccount.signIn(server, token, client)
                    ?: return@launch fail(R.string.media_server_plex_no_access)
                store.save(account)
                dialog?.dismiss()
                signedIn(account)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail(R.string.media_server_sign_in_failed)
            }
        }
        waiting = job
        return job
    }
}
