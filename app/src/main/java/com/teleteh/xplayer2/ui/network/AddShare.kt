package com.teleteh.xplayer2.ui.network

import android.content.Context
import android.graphics.Rect
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.network.FtpAddress
import com.teleteh.xplayer2.data.network.NetworkItem
import com.teleteh.xplayer2.data.network.SmbCredentials
import com.teleteh.xplayer2.data.network.SmbStorage
import com.teleteh.xplayer2.ui.Sbs3dDialog
import com.teleteh.xplayer2.ui.util.Typing

/**
 * A typed address of a network folder as the app keeps it (`smb://server/share`, or
 * `ftp://server/folder`), or null when it names no server. The scheme of SMB may be left out, and
 * the backslashes of Windows are accepted. A login typed into an FTP address is not kept in it.
 */
internal fun smbAddress(typed: String): String? {
    var rest = typed.trim().replace('\\', '/')
    if (rest.startsWith("ftp://", ignoreCase = true)) return FtpAddress.parse(rest)?.copy(user = null, password = "")?.uri()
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
    val ftp = FtpAddress.parse(address)
    val path = address.removePrefix("smb://").trimEnd('/')
    val own = typed.trim().ifEmpty {
        if (ftp != null) {
            ftp.path.lastOrNull()?.let { FtpAddress.display(it, java.util.Locale.getDefault().toLanguageTag()) }
                ?: ftp.host
        } else {
            path.substringAfter('/', "").substringAfterLast('/')
                .ifEmpty { path.substringBefore('/').substringAfterLast('@') }
        }
    }
    var candidate = own
    var number = 2
    while (saved.any { it.name == candidate && it.uri != address }) candidate = "$own (${number++})"
    return candidate
}

/**
 * Above the keyboard drawn into the 3D dialog there is room for two rows of the form, so its parts
 * stand side by side: the address with the name, who signs in with the button that adds the folder,
 * and the fields of the login in one row.
 */
private fun layWide(form: LinearLayout) {
    val context = form.context
    val gap = (12 * context.resources.displayMetrics.density).toInt()

    fun share(row: LinearLayout) {
        row.orientation = LinearLayout.HORIZONTAL
        for (i in 0 until row.childCount) {
            val params = row.getChildAt(i).layoutParams as LinearLayout.LayoutParams
            params.width = 0
            params.weight = 1f
            params.marginStart = if (i == 0) 0 else gap
        }
    }

    fun beside(first: View, second: View) {
        val at = form.indexOfChild(first)
        val top = (first.layoutParams as LinearLayout.LayoutParams).topMargin
        val row = LinearLayout(context)
        for (view in listOf(first, second)) {
            form.removeView(view)
            (view.layoutParams as LinearLayout.LayoutParams).topMargin = 0
            row.addView(view)
        }
        share(row)
        form.addView(row, at, LinearLayout.LayoutParams(-1, -2).apply { topMargin = top })
    }

    beside(form.findViewById(R.id.etShareAddress), form.findViewById(R.id.etShareName))
    val add = form.findViewById<MaterialButton>(R.id.btnAddShare)
    beside(form.findViewById(R.id.boxShareSignIn), add)
    // As tall as the choice it stands beside.
    add.minHeight = (52 * context.resources.displayMetrics.density).toInt()
    add.minimumHeight = add.minHeight
    share(form.findViewById(R.id.shareLogin))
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

    if (Typing.needsOwnKeyboard(context)) layWide(form as LinearLayout)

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
        // Fields that stand side by side have it under their row.
        val row = field.parent as LinearLayout
        val line = if (row.orientation == LinearLayout.HORIZONTAL) row else field
        val parent = line.parent as ViewGroup
        (error.parent as ViewGroup).removeView(error)
        parent.addView(error, parent.indexOfChild(line) + 1)
        error.visibility = View.VISIBLE
        field.requestFocus()
        // The scroll shows the field by itself: ask for the line below it too.
        error.post { field.requestRectangleOnScreen(Rect(0, 0, field.width, field.height + error.height)) }
    }

    // The complaint is about what was typed: it goes as soon as that changes.
    for (field in listOf(address, user)) field.doAfterTextChanged { error.visibility = View.GONE }
    // FTP knows no domain.
    address.doAfterTextChanged {
        domain.visibility =
            if (it?.trim()?.startsWith("ftp:", ignoreCase = true) == true) View.GONE else View.VISIBLE
    }

    fun submit() {
        val uri = smbAddress(address.text.toString()) ?: return refuse(R.string.smb_address_error, address)
        val inAddress = FtpAddress.parse(address.text.toString().trim())?.takeIf { it.user != null }
        val account = user.text.toString().trim()
        if (signsIn && account.isEmpty()) return refuse(R.string.smb_username_error, user)
        storage.addOrUpdate(shareName(name.text.toString(), uri, storage.getAll()), uri)
        val host = SmbStorage.hostOf(uri)
        if (signsIn && host != null) {
            storage.saveCredentials(
                host, SmbCredentials(account, password.text.toString(), domain.text.toString().trim())
            )
        } else if (inAddress != null && host != null) {
            storage.saveCredentials(host, SmbCredentials(inAddress.user.orEmpty(), inAddress.password))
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
