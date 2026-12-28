package com.teleteh.xplayer2.util

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DeviceProductInfo
import android.hardware.display.DisplayManager
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.teleteh.xplayer2.BuildConfig
import com.teleteh.xplayer2.data.glasses.GlassesController
import com.teleteh.xplayer2.ui.util.DisplayUtils
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * All that goes to Firebase, and nothing more:
 *
 *  - `glasses_setup` in Analytics: which glasses and screens are plugged in. Once a day for the
 *    same glasses and screens. The phone's model and Android version Analytics adds by itself.
 *  - a problem with glasses in Crashlytics, as an error that is no crash: once per kind and
 *    version of the app. Crashes Crashlytics catches by itself.
 *
 * Only release builds send, see AndroidManifest. Everything runs on a thread of its own, and every
 * call may fail: a Firebase that is missing (a build without its config) or out of reach changes
 * nothing for the app.
 */
object Diagnostics {

    /** One external screen, as the system describes it. */
    data class Screen(
        val name: String, val width: Int, val height: Int,
        /** How the system says it is connected: built_in, direct, transitive or unknown. */
        val sink: String,
        /** What this app took it for, see [DisplayUtils.isBuiltIn]. */
        val builtIn: Boolean,
    )

    /** The glasses on USB and the external screens at one moment. */
    data class Setup(val glasses: List<String>, val screens: List<Screen>) {
        val isEmpty: Boolean get() = glasses.isEmpty() && screens.isEmpty()

        /** The same glasses and screens give the same key. No sizes: 2D and 3D are one setup. */
        val key: String get() = (glasses.sorted() + screens.map { it.name }.sorted()).joinToString("|")

        /** Event parameters. Analytics takes at most 100 characters in a value. */
        fun params(): Map<String, String> = mapOf(
            "glasses" to glasses.joinToString(),
            "screen" to screens.joinToString { it.name.ifEmpty { "?" } },
            "screen_size" to screens.joinToString { "${it.width}x${it.height}" },
            "screen_sink" to screens.joinToString { it.sink },
            "screen_taken" to screens.joinToString { if (it.builtIn) "built_in" else "external" },
        ).mapValues { it.value.ifEmpty { "none" }.take(100) }
    }

    /** Whether a setup last sent at [lastMs] is sent again at [nowMs]. */
    fun isDue(lastMs: Long, nowMs: Long): Boolean = lastMs == 0L || nowMs < lastMs || nowMs - lastMs >= DAY_MS

    private const val DAY_MS = 24 * 60 * 60 * 1000L
    /** Glasses bring their USB device and their screen one after the other. */
    private const val SETTLE_MS = 5_000L
    private const val PREFS = "diagnostics"

    private val worker = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "diagnostics").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }
    private var pending: ScheduledFuture<*>? = null

    @Volatile private var app: Application? = null

    /** At the start of the app. Does nothing in a build without Firebase. */
    fun start(application: Application) {
        try {
            if (FirebaseApp.getApps(application).isEmpty()) return
            app = application
            val main = Handler(Looper.getMainLooper())
            application.getSystemService(DisplayManager::class.java)?.registerDisplayListener(
                object : DisplayManager.DisplayListener {
                    override fun onDisplayAdded(displayId: Int) = noteSetupSoon()
                    override fun onDisplayRemoved(displayId: Int) = Unit
                    override fun onDisplayChanged(displayId: Int) = Unit
                },
                main
            )
            // Glasses whose phone gives no picture show up on USB only.
            ContextCompat.registerReceiver(
                application,
                object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) = noteSetupSoon()
                },
                IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            noteSetupSoon()
        } catch (_: Throwable) {
            app = null
        }
    }

    /**
     * Something went wrong with the glasses. [kind] names the problem: each kind is one issue in
     * Crashlytics. [detail] says what was seen.
     */
    fun problem(kind: String, detail: String) {
        val context = app ?: return
        runQuietly {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val tag = "problem:$kind:${BuildConfig.VERSION_CODE}"
            if (prefs.getBoolean(tag, false)) return@runQuietly
            prefs.edit().putBoolean(tag, true).apply()
            val crashlytics = FirebaseCrashlytics.getInstance()
            setKeys(crashlytics, readSetup(context))
            crashlytics.log(detail)
            crashlytics.recordException(GlassesProblem(kind, detail))
        }
    }

    private fun noteSetupSoon() {
        val context = app ?: return
        try {
            synchronized(this) {
                pending?.cancel(false)
                pending = worker.schedule({ noteSetup(context) }, SETTLE_MS, TimeUnit.MILLISECONDS)
            }
        } catch (_: Throwable) {
        }
    }

    private fun noteSetup(context: Application) = runQuietly(inline = true) {
        val setup = readSetup(context)
        if (setup.isEmpty) return@runQuietly
        // Kept with any crash that follows. Not sent by themselves.
        setKeys(FirebaseCrashlytics.getInstance(), setup)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val tag = "setup:${setup.key.hashCode()}"
        val now = System.currentTimeMillis()
        if (!isDue(prefs.getLong(tag, 0L), now)) return@runQuietly
        prefs.edit().putLong(tag, now).apply()
        FirebaseAnalytics.getInstance(context).logEvent(
            "glasses_setup",
            Bundle().apply { setup.params().forEach { (k, v) -> putString(k, v) } }
        )
    }

    private fun setKeys(crashlytics: FirebaseCrashlytics, setup: Setup) {
        setup.params().forEach { (k, v) -> crashlytics.setCustomKey(k, v) }
    }

    private fun readSetup(context: Context): Setup {
        val dm = context.getSystemService(DisplayManager::class.java)
        val screens = dm?.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).orEmpty()
            .filter { it.displayId != Display.DEFAULT_DISPLAY && it.isValid && (it.flags and Display.FLAG_PRIVATE) == 0 }
            .map { d ->
                Screen(
                    name = d.name.orEmpty(),
                    width = runCatching { d.mode.physicalWidth }.getOrDefault(0),
                    height = runCatching { d.mode.physicalHeight }.getOrDefault(0),
                    sink = sinkOf(d),
                    builtIn = DisplayUtils.isBuiltIn(d),
                )
            }
        return Setup(GlassesController.attachedDescriptions(context), screens)
    }

    private fun sinkOf(d: Display): String = try {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) "unknown"
        else when (d.deviceProductInfo?.connectionToSinkType) {
            DeviceProductInfo.CONNECTION_TO_SINK_BUILT_IN -> "built_in"
            DeviceProductInfo.CONNECTION_TO_SINK_DIRECT -> "direct"
            DeviceProductInfo.CONNECTION_TO_SINK_TRANSITIVE -> "transitive"
            else -> "unknown"
        }
    } catch (_: Throwable) {
        "unknown"
    }

    private fun runQuietly(inline: Boolean = false, block: () -> Unit) {
        val safe = Runnable { try { block() } catch (_: Throwable) { } }
        if (inline) safe.run() else try { worker.execute(safe) } catch (_: Throwable) { }
    }

    /** A problem with glasses, one Crashlytics issue per [kind]: the issue is told by the trace. */
    private class GlassesProblem(kind: String, detail: String) : Exception("$kind: $detail") {
        init {
            stackTrace = arrayOf(StackTraceElement("GlassesProblem", kind, "Diagnostics", 0))
        }
    }
}
