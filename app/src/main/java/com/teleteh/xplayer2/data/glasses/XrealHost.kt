package com.teleteh.xplayer2.data.glasses

import android.content.Context
import android.os.Build
import com.teleteh.xplayer2.ui.util.TvFocus

/**
 * XREAL Beam and Beam Pro, which drive the glasses themselves. A phone is never branded XREAL, so
 * the phone with glasses over USB is not one.
 */
internal fun isXrealHost(
    manufacturer: String? = Build.MANUFACTURER,
    brand: String? = Build.BRAND
): Boolean =
    manufacturer.equals("XREAL", ignoreCase = true) || brand.equals("XREAL", ignoreCase = true)

/**
 * The first Beam, with the glasses as its only display. The Beam Pro has a touch screen of its own
 * and shows them as a second display; what was measured on the Beam says nothing about it.
 */
internal fun isXrealBeam(context: Context): Boolean = isXrealHost() && !TvFocus.hasTouchscreen(context)
