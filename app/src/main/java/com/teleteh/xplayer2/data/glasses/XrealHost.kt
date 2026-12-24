package com.teleteh.xplayer2.data.glasses

import android.os.Build

/**
 * XREAL Beam and Beam Pro: the glasses are the device's own display, and the device drives them.
 * A phone is never branded XREAL, so the phone with glasses over USB is not one.
 */
internal fun isXrealHost(
    manufacturer: String? = Build.MANUFACTURER,
    brand: String? = Build.BRAND
): Boolean =
    manufacturer.equals("XREAL", ignoreCase = true) || brand.equals("XREAL", ignoreCase = true)
