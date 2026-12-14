package com.teleteh.xplayer2.ui.files

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.viewpager2.widget.ViewPager2
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.player.PlayerActivity
import com.teleteh.xplayer2.ui.MainPages
import com.teleteh.xplayer2.ui.Sbs3dDialog
import com.teleteh.xplayer2.ui.util.DisplayUtils

class FilesFragment : Fragment(R.layout.fragment_files) {
    private val openVideo = registerVideoPicker()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        view.findViewById<View>(R.id.btnOpenFile).setOnClickListener { openVideo(it) }
    }
}

/** Register before the fragment is started. Keep the button ID, never a previous view hierarchy. */
internal fun Fragment.registerVideoPicker(): (View) -> Unit {
    var buttonId = View.NO_ID
    fun restoreFocus() {
        view?.findViewById<View>(buttonId)?.takeIf { it.isShown }?.requestFocus()
    }

    val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            restoreFocus()
            return@registerForActivityResult
        }
        val ctx = requireContext()
        try {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) { /* transient read permission still works */ }
        val intent = Intent(ctx, PlayerActivity::class.java).apply {
            data = uri
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        DisplayUtils.startOnBestDisplay(requireActivity(), intent)
    }

    return { button ->
        buttonId = button.id
        if (!hasDocumentPicker(requireContext()) || !tryOpenVideo { picker.launch(it) }) {
            var switched = false
            Sbs3dDialog.builder(requireContext())
                .setMessage(R.string.file_picker_unavailable)
                .setPositiveButton(R.string.tab_network) { _, _ ->
                    activity?.findViewById<ViewPager2>(R.id.viewPager)?.let {
                        switched = true
                        it.setCurrentItem(MainPages.NETWORK, false)
                    }
                }
                .setNegativeButton(R.string.common_cancel, null)
                .setOnDismissListener { if (!switched) restoreFocus() }
                .show()
        }
    }
}

/**
 * Android TV images without DocumentsUI do not fail the launch: the system routes OPEN_DOCUMENT to a
 * stub (`com.android.tv.frameworkpackagestubs`) that shows a brief toast and returns "cancelled".
 * No exception is thrown, so the only way to offer the Network fallback there is to see the stub
 * before launching. An unresolved intent is left to [tryOpenVideo], which reports the real failure.
 */
internal fun hasDocumentPicker(context: android.content.Context): Boolean {
    val probe = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*")
    val target = try {
        context.packageManager.resolveActivity(probe, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
    } catch (_: Exception) {
        null
    }
    return !isPickerStub(target?.activityInfo?.packageName)
}

internal fun isPickerStub(packageName: String?): Boolean = packageName == TV_PICKER_STUB_PACKAGE

private const val TV_PICKER_STUB_PACKAGE = "com.android.tv.frameworkpackagestubs"

// Some TV builds omit DocumentsUI or restrict access to it. Catch only launch failures.
internal fun tryOpenVideo(launch: (Array<String>) -> Unit): Boolean = try {
    launch(arrayOf("video/*"))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}
