package com.teleteh.xplayer2.ui.network

import android.content.Context
import android.graphics.Rect
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.network.NetworkItem
import com.teleteh.xplayer2.data.network.SmbCredentials
import com.teleteh.xplayer2.data.network.SmbStorage
import com.teleteh.xplayer2.ui.Sbs3dDialog

/**
 * A typed address of a network folder as the app keeps it (`smb://server/share`), or null when it
 * names no server. The scheme may be left out, and the backslashes of Windows are accepted.
 */
internal fun smbAddress(typed: String): String? {
    var rest = typed.trim().replace('\\', '/')
    val scheme = rest.indexOf("://")
    if (scheme >= 0) {
        if (!rest.substring(0, scheme).equals("smb", ignoreCase = true)) return null
        rest = rest.substring(scheme + 3)
    }
    rest = rest.trimStart('/')
    val authority = rest.substringBefore('/')
    val host = authority.substringAfterLast('@').substringBefore(':')
    if (host.isEmpty() || host.any { it.isWhitespace() }) return null
    return "smb://$rest"
}

/**
 * The name for a new folder: the typed one, else the folder's own. Folders are saved by name, so a
 * name that another address already has gets a number: else the new folder would replace it.
 */
internal fun shareName(typed: String, address: String, saved: List<NetworkItem.SmbShare>): String {
    val path = address.removePrefix("smb://").trimEnd('/')
    val own = typed.trim().ifEmpty {
        path.substringAfter('/', "").substringAfterLast('/')
            .ifEmpty { path.substringBefore('/').substringAfterLast('@') }
    }
    var candidate = own
    var number = 2
    while (saved.any { it.name == candidate && it.uri != address }) candidate = "$own (${number++})"
    return candidate
}

/** The form for a new network folder, on a sheet. [added] gets the address of the saved folder. */
internal fun showAddShare(context: Context, storage: SmbStorage, added: (address: String) -> Unit) {
    val form = LayoutInflater.from(context).inflate(R.layout.dialog_add_share, null)
    val address = form.findViewById<EditText>(R.id.etShareAddress)
    val name = form.findViewById<EditText>(R.id.etShareName)
    val guest = form.findViewById<MaterialButton>(R.id.btnGuest)
    val withPassword = form.findViewById<MaterialButton>(R.id.btnWithPassword)
    val login = form.findViewById<View>(R.id.shareLogin)
    val user = form.findViewById<EditText>(R.id.etShareUser)
    val password = form.findViewById<EditText>(R.id.etSharePassword)
    val domain = form.findViewById<EditText>(R.id.etShareDomain)
    val error = form.findViewById<TextView>(R.id.tvShareError)

    var signsIn = false
    fun choose(withLogin: Boolean) {
        signsIn = withLogin
        // A press has already toggled the button: say again which one is in force.
        guest.isChecked = !withLogin
        withPassword.isChecked = withLogin
        login.visibility = if (withLogin) View.VISIBLE else View.GONE
        error.visibility = View.GONE
        // For a guest the name is the last field: its key on the keyboard finishes the form.
        name.imeOptions = (name.imeOptions and EditorInfo.IME_MASK_ACTION.inv()) or
            if (withLogin) EditorInfo.IME_ACTION_NEXT else EditorInfo.IME_ACTION_DONE
        // A keyboard that is up keeps the old key until it is told.
        if (name.hasFocus()) context.getSystemService(InputMethodManager::class.java)?.restartInput(name)
    }
    choose(false)
    guest.setOnClickListener { choose(false) }
    withPassword.setOnClickListener { choose(true) }

    val dialog = Sbs3dDialog.builder(context)
        .setTitle(R.string.network_add_folder)
        .setFormSheet(form)
        .setNegativeButton(R.string.common_cancel, null)
        .show()

    fun refuse(message: Int, field: EditText) {
        error.setText(message)
        // Under the field it speaks of: above the keyboard of the 3D screen there is room for little more.
        val parent = field.parent as ViewGroup
        (error.parent as ViewGroup).removeView(error)
        parent.addView(error, parent.indexOfChild(field) + 1)
        error.visibility = View.VISIBLE
        field.requestFocus()
        // The scroll shows the field by itself: ask for the line below it too.
        error.post { field.requestRectangleOnScreen(Rect(0, 0, field.width, field.height + error.height)) }
    }

    // The complaint is about what was typed: it goes as soon as that changes.
    for (field in listOf(address, user)) field.doAfterTextChanged { error.visibility = View.GONE }

    fun submit() {
        val uri = smbAddress(address.text.toString()) ?: return refuse(R.string.smb_address_error, address)
        val account = user.text.toString().trim()
        if (signsIn && account.isEmpty()) return refuse(R.string.smb_username_error, user)
        storage.addOrUpdate(shareName(name.text.toString(), uri, storage.getAll()), uri)
        val host = SmbStorage.hostOf(uri)
        if (signsIn && host != null) {
            storage.saveCredentials(
                host, SmbCredentials(account, password.text.toString(), domain.text.toString().trim())
            )
        }
        dialog.cancel()
        added(uri)
    }
    form.findViewById<View>(R.id.btnAddShare).setOnClickListener { submit() }
    for (field in listOf(name, domain)) {
        field.setOnEditorActionListener { _, action, _ ->
            (action == EditorInfo.IME_ACTION_DONE).also { if (it) submit() }
        }
    }
}
