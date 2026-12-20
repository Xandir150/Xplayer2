package com.teleteh.xplayer2.ui

import android.app.Activity
import android.content.Context
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.glasses.GlassesController

/**
 * How to turn on 3D on XREAL xbx a01 / a01+ glasses (issue #15).
 *
 * The app does not switch these glasses (see `GlassesController.SupportedDevice.selfManaged`): the
 * user does it with the glasses' X button. The guide says how. It comes up by itself once each
 * time the glasses are plugged in (until the user picks "Don't show again"), from the glasses
 * button in the toolbar, and from the player when a 3D picture is sent to glasses still in 2D.
 */
object XbxGuide {
    private const val PREFS = "app_prefs"
    private const val KEY_HIDDEN = "xbx_guide_hidden"

    // The USB device whose guide the user has closed in this process. A replug gets a new device
    // path, so the guide comes up once per plug-in, not on every return to the main screen. Set
    // when the dialog is closed (not when it opens), so a guide lost with a rebuilt activity
    // comes back.
    private var shownFor: String? = null

    // The guide on screen now, if any: one copy at a time, whichever path asks (main thread only).
    private var current: java.lang.ref.WeakReference<android.app.Dialog>? = null

    /** The pure rule for the guide that comes up by itself. */
    internal fun shouldShowOnConnect(
        selfManaged: Boolean,
        connected: Boolean,
        hidden: Boolean,
        device: String?,
        shownFor: String?,
    ): Boolean = selfManaged && connected && !hidden && device != null && device != shownFor

    /** Shows the guide if the attached glasses are an xbx that has not had it since it was plugged in. */
    fun maybeShowOnConnect(activity: Activity, glasses: GlassesController) {
        if (activity.isFinishing || activity.isDestroyed) return
        val device = glasses.attachedDeviceName()
        val show = shouldShowOnConnect(
            selfManaged = glasses.isSelfManaged(),
            connected = glasses.currentState() == GlassesController.ConnectionState.Connected,
            hidden = isHidden(activity),
            device = device,
            shownFor = shownFor,
        )
        if (!show) return
        show(activity, glasses.modelLabel(), offerHide = true, onClosed = { shownFor = device })
    }

    /**
     * Shows the guide for glasses named [modelLabel] ("XREAL xbx a01+"). [offerHide] adds
     * "Don't show again", which stops only the guide that comes up by itself.
     */
    fun show(activity: Activity, modelLabel: String, offerHide: Boolean, onClosed: (() -> Unit)? = null) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (current?.get()?.isShowing == true) return
        val builder = Sbs3dDialog.builder(activity)
            .setTitle(activity.getString(R.string.glasses_xbx_title, modelLabel))
            .setMessage(activity.getString(R.string.glasses_xbx_manual, modelLabel))
            .setPositiveButton(android.R.string.ok, null)
        if (offerHide) {
            builder.setNegativeButton(R.string.glasses_xbx_dont_show) { _, _ -> setHidden(activity) }
        }
        try {
            builder.setOnDismissListener { d ->
                if (current?.get() === d) current = null
                onClosed?.invoke()
            }
            current = java.lang.ref.WeakReference(builder.show())
        } catch (t: Throwable) {
            // A window that is going away must not take the screen down with it.
            android.util.Log.w("XbxGuide", "guide failed to show: ${t.message}")
        }
    }

    private fun isHidden(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_HIDDEN, false)

    private fun setHidden(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_HIDDEN, true).apply()
    }
}
