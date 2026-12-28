package com.teleteh.xplayer2.ui.util

import com.teleteh.xplayer2.data.glasses.GlassesController
import com.teleteh.xplayer2.ui.util.AppNotice
import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Surface
import android.content.pm.PackageManager

object DisplayUtils {
    private const val ULTRAWIDE_RATIO = 3.2f // ~32:10..32:9

    /**
     * True when the device's own screen is already the 3D panel. This is the case for companion
     * devices (Pocket TV and similar) whose only display is the glasses: they have no second
     * display and no phone, so a pair in 3D mode shows up as a 32:9 default display.
     */
    fun isPrimaryUltraWide(context: Context): Boolean {
        val m = context.resources.displayMetrics
        return m.heightPixels > 0 && m.widthPixels.toFloat() / m.heightPixels >= ULTRAWIDE_RATIO
    }

    /** Width and height of the device's own screen as it is built, however it is turned right now. */
    fun naturalSize(context: Context): Pair<Int, Int>? = try {
        val display = (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
            .getDisplay(Display.DEFAULT_DISPLAY)
        val m = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") display.getRealMetrics(m)
        val turned = display.rotation == Surface.ROTATION_90 || display.rotation == Surface.ROTATION_270
        if (turned) m.heightPixels to m.widthPixels else m.widthPixels to m.heightPixels
    } catch (_: Throwable) {
        null
    }

    /** What [pickExternal] needs to know about a display — plain values, so it is JVM-testable. */
    data class Candidate(
        val id: Int, val widthPx: Int, val heightPx: Int, val on: Boolean,
        /** Part of the device itself — a rear or cover screen — rather than something plugged in. */
        val builtIn: Boolean = false,
        /** Known to be a pair of glasses, by the name it gives itself or by what is plugged in. */
        val glasses: Boolean = false,
    )

    /**
     * Which of the non-default displays the picture goes to, or null for none.
     *
     * A pair of glasses in its 3D mode is unmistakable — a 32:9 panel — and wins outright. With
     * none, the glasses are in 2D and look like any other screen, so the choice is between
     * whatever else the device has. Two rules then, both learnt from a phone with a small second
     * screen on its back: a display that is switched off cannot take a window at all (the show
     * fails and the film falls back onto the phone, merely mirrored to the glasses), so it is not
     * a candidate; and among those that are on the largest is the one somebody plugged in to
     * watch on. "The first one listed" was the old rule, and the built-in second screen is listed
     * first.
     *
     * And a third, from the same phone with nothing plugged in at all: a screen that is part of
     * the device is never the answer. The rear screen is a presentation display and is sometimes
     * lit, so with no glasses attached it was the only candidate — the film went to the back of
     * the phone, the remote came up as if glasses were on, and there was no way to simply watch
     * on the phone.
     *
     * Before all of that, a screen known to be glasses wins over a television or a monitor that
     * is there as well, however large: the app is for watching in glasses.
     */
    fun pickExternal(candidates: List<Candidate>): Int? {
        val on = candidates.filter { it.on && !it.builtIn && it.widthPx > 0 && it.heightPx > 0 }
        val usable = on.filter { it.glasses }.ifEmpty { on }
        usable.firstOrNull { it.widthPx.toFloat() / it.heightPx >= ULTRAWIDE_RATIO }?.let { return it.id }
        return usable.maxByOrNull { it.widthPx.toLong() * it.heightPx }?.id
    }

    /**
     * Whether a display is a pair of glasses by what its EDID says: "Air 2 Pro" made by MRG is an
     * XREAL. Not every pair has a name we know, see [withGlassesFound].
     */
    fun isGlassesName(name: String?, manufacturer: String?): Boolean =
        manufacturer.equals("MRG", ignoreCase = true) || GLASSES_NAME.containsMatchIn(name.orEmpty())

    /** The RayNeo GT and GT Max call themselves "SmartGlasses". */
    private val GLASSES_NAME = Regex("\\b(nreal|xreal|rokid|rayneo|viture|smart ?glasses)", RegexOption.IGNORE_CASE)

    /**
     * With glasses on USB and none known by name, the only screen of a size that glasses have is
     * theirs. With two of that size nobody can tell, and neither is marked.
     */
    fun withGlassesFound(candidates: List<Candidate>, glassesOnUsb: Boolean): List<Candidate> {
        if (!glassesOnUsb || candidates.any { it.glasses }) return candidates
        val one = candidates.singleOrNull {
            it.on && !it.builtIn && hasGlassesSize(it.widthPx, it.heightPx)
        } ?: return candidates
        return candidates.map { if (it === one) it.copy(glasses = true) else it }
    }

    /** A panel of the size glasses have, wide side first: 1920 or 3840 by 1080 or 1200. */
    fun hasGlassesSize(widthPx: Int, heightPx: Int): Boolean =
        heightPx in GLASSES_HEIGHTS && widthPx in GLASSES_WIDTHS

    private val GLASSES_WIDTHS = setOf(1920, 3840)
    private val GLASSES_HEIGHTS = setOf(1080, 1200)

    private fun isGlassesDisplay(d: Display): Boolean {
        val maker = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) d.deviceProductInfo?.manufacturerPnpId else null
        } catch (_: Throwable) {
            null
        }
        return isGlassesName(d.name, maker)
    }

    /**
     * Whether [d] is one of the device's own panels. There is no public "display type", so two
     * public signs are read, either of which settles it:
     *
     *  - the panel's own description of how it is connected, where the system has one (an
     *    external display reports its EDID; a built-in one that reports anything says "built in");
     *  - its name, which for a built-in panel is the system's own label for one — compared
     *    against that label in the current language, and against the English one.
     *
     * A display that gives neither sign is taken to be external: glasses on an unusual host
     * should still work, and the worst case is the behaviour there was before this check.
     *
     * The first sign is not proof. Android derives "built in" from the HDMI address in the EDID,
     * and an address that starts with 0 gives "built in" for a display on a cable too. So a
     * display that looks like glasses is not built in by that sign alone, see [isBuiltInBySigns].
     */
    fun isBuiltIn(d: Display): Boolean {
        val sinkBuiltIn = try {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                d.deviceProductInfo?.connectionToSinkType ==
                android.hardware.display.DeviceProductInfo.CONNECTION_TO_SINK_BUILT_IN
        } catch (_: Throwable) {
            false
        }
        val nameBuiltIn = isBuiltInName(d.name, systemBuiltInDisplayName())
        if (!sinkBuiltIn && !nameBuiltIn) return false
        val (w, h) = panelSize(d)
        val builtIn = isBuiltInBySigns(
            sinkBuiltIn, nameBuiltIn,
            looksLikeGlasses = isGlassesDisplay(d) || hasGlassesSize(w, h),
        )
        // The one thing a report of "my glasses are not found" needs. Not Log.i: release builds
        // strip it. Once per display and verdict, as the displays are read many times a second.
        if (sinkBuiltIn && !nameBuiltIn) {
            val said = "Display ${d.displayId} '${d.name}' ${w}x$h says built in by its EDID: " +
                "taken as ${if (builtIn) "built in" else "external"}"
            if (saidAboutDisplay.put(d.displayId, said) != said) {
                android.util.Log.w("XPlayer2", said)
                com.teleteh.xplayer2.util.Diagnostics.problem(
                    if (builtIn) "edid_built_in_taken_built_in" else "edid_built_in_taken_external", said
                )
            }
        }
        return builtIn
    }

    /**
     * The rule of [isBuiltIn], on plain values. The system's name for a built-in panel settles it:
     * Android gives that name to its own panels only. The "built in" of the EDID does not, when
     * the display looks like glasses: a glasses name, or a glasses size. Not glasses on USB: a
     * phone's rear screen would then count as plugged in for as long as glasses are.
     */
    fun isBuiltInBySigns(sinkBuiltIn: Boolean, nameBuiltIn: Boolean, looksLikeGlasses: Boolean): Boolean =
        nameBuiltIn || (sinkBuiltIn && !looksLikeGlasses)

    private val saidAboutDisplay = java.util.concurrent.ConcurrentHashMap<Int, String>()

    /** The panel's own size, wide side first if it is built wide, whatever an app window says. */
    private fun panelSize(d: Display): Pair<Int, Int> = try {
        d.mode.physicalWidth to d.mode.physicalHeight
    } catch (_: Throwable) {
        0 to 0
    }

    /** The system's label for a built-in display in the current language, or null if unreadable. */
    private fun systemBuiltInDisplayName(): String? = try {
        val res = android.content.res.Resources.getSystem()
        val id = res.getIdentifier("display_manager_built_in_display_name", "string", "android")
        if (id != 0) res.getString(id) else null
    } catch (_: Throwable) {
        null
    }

    /** [name] is a built-in panel's name: the system's label for one, here or in English. */
    fun isBuiltInName(name: String?, systemLabel: String?): Boolean {
        val n = name?.trim().orEmpty()
        if (n.isEmpty()) return false
        return n.equals(systemLabel?.trim(), ignoreCase = true) || n.equals("Built-in Screen", ignoreCase = true)
    }

    /** The external displays, best described for [pickExternal]. */
    private fun externalDisplays(context: Context): Pair<List<Display>, List<Candidate>> {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        // Prefer presentation displays
        val displays = (dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .asList() + dm.displays.asList())
            .distinctBy { it.displayId }
            .filter { it.displayId != Display.DEFAULT_DISPLAY }
        val candidates = displays.map { d ->
            var w = 0
            var h = 0
            try {
                val res = context.createDisplayContext(d).resources.displayMetrics
                w = res.widthPixels
                h = res.heightPixels
            } catch (_: Throwable) {
                val metrics = android.util.DisplayMetrics()
                @Suppress("DEPRECATION") d.getMetrics(metrics)
                w = metrics.widthPixels
                h = metrics.heightPixels
            }
            val builtIn = isBuiltIn(d)
            // One line per screen, so a report of "my glasses are not picked" can be read off a log.
            android.util.Log.i("XPlayer2", "Display ${d.displayId} '${d.name}' ${w}x$h builtIn=$builtIn")
            Candidate(
                d.displayId, w, h,
                on = d.isValid && d.state != Display.STATE_OFF,
                builtIn = builtIn,
                glasses = !builtIn && isGlassesDisplay(d),
            )
        }
        // With one screen there is nothing to tell apart.
        val onUsb = candidates.count { it.on && !it.builtIn } > 1 && GlassesController.anyAttached(context)
        return displays to withGlassesFound(candidates, onUsb)
    }

    /** The display the picture goes to, see [pickExternal]. Those in [except] are not considered. */
    fun findUltraWideExternalDisplay(context: Context, except: Set<Int> = emptySet()): Display? {
        val (displays, candidates) = externalDisplays(context)
        val id = pickExternal(candidates.filter { it.id !in except }) ?: return null
        return displays.firstOrNull { it.displayId == id }
    }

    /** The other external screens that are on beside [display]. */
    fun othersBeside(context: Context, display: Display): Set<Int> = externalDisplays(context).second
        .filter { it.on && !it.builtIn && it.id != display.displayId }.map { it.id }.toSet()

    fun startOnBestDisplay(activity: Activity, intent: Intent) {
        // Always launch on primary display (phone)
        // Video will be shown on external display via Presentation
        try {
            activity.startActivity(intent)
        } catch (e: SecurityException) {
            // URI permission may have expired or be invalid
            // Try without the URI grant flag, or show error
            android.util.Log.e("DisplayUtils", "SecurityException starting activity", e)
            try {
                // Remove URI and try again - user will need to re-select the file
                val fallbackIntent = Intent(intent).apply {
                    data = null
                    clipData = null
                    removeFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                activity.startActivity(fallbackIntent)
                AppNotice.show(
                    activity,
                    activity.getString(com.teleteh.xplayer2.R.string.file_unavailable),
                    android.widget.Toast.LENGTH_LONG
                )
            } catch (e2: Exception) {
                AppNotice.show(
                    activity,
                    activity.getString(com.teleteh.xplayer2.R.string.file_open_failed, e.message),
                    android.widget.Toast.LENGTH_LONG
                )
            }
        }
    }

    fun startOnPrimaryDisplay(activity: Activity, intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val opts = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
            activity.startActivity(intent, opts.toBundle())
        } else {
            activity.startActivity(intent)
        }
    }
}
