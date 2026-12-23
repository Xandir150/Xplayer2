package com.teleteh.xplayer2.player

import android.content.Context
import android.media.AudioManager
import android.media.Spatializer
import android.os.Build
import android.os.Handler

/**
 * Calls [onChange] on [handler] when spatial sound is switched in the system, or when what it can
 * work on changes. Returns how to stop. Where that cannot be watched, nothing happens.
 */
internal fun watchSpatialSound(context: Context, handler: Handler, onChange: () -> Unit): () -> Unit {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S_V2) return {}
    return try {
        val spatializer = context.getSystemService(AudioManager::class.java)!!.spatializer
        val listener = object : Spatializer.OnSpatializerStateChangedListener {
            override fun onSpatializerEnabledChanged(spat: Spatializer, enabled: Boolean) = onChange()
            override fun onSpatializerAvailableChanged(spat: Spatializer, available: Boolean) = onChange()
        }
        spatializer.addOnSpatializerStateChangedListener({ handler.post(it) }, listener)
        val stop: () -> Unit = {
            runCatching { spatializer.removeOnSpatializerStateChangedListener(listener) }
        }
        stop
    } catch (_: Throwable) {
        {}
    }
}
