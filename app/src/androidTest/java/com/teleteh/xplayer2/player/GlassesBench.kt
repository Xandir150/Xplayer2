package com.teleteh.xplayer2.player

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.children
import androidx.lifecycle.Lifecycle
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import org.junit.Assert.assertTrue
import org.junit.rules.ExternalResource

/**
 * A simulated second screen in place of the glasses, and what the tests on it have in common. The
 * screen is there before each test and as it was before after it. With null for [first] there is
 * none: a run that was stopped may have left one, and a film would go to it.
 */
@UnstableApi
class GlassesBench(private val first: String? = FLAT) : ExternalResource() {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context: Context = ApplicationProvider.getApplicationContext()
    private var panelBefore: String? = null

    override fun before() {
        panelBefore = shell("settings get global overlay_display_devices").trim()
            .takeIf { it.isNotEmpty() && it != "null" }
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        // [after] is not called for a setup that fails, and the screen must not stay on the device.
        try {
            panel(first)
        } catch (e: Throwable) {
            runCatching { panel(panelBefore) }
            throw e
        }
    }

    override fun after() {
        try {
            onMain { player()?.finish() }
        } finally {
            panel(panelBefore)
            SystemClock.sleep(500)
        }
    }

    /** The simulated screen, or none. */
    fun panel(spec: String?) {
        if (spec == null) shell("settings delete global overlay_display_devices")
        else shell("settings put global overlay_display_devices $spec")
        val size = spec?.substringBefore('/')
        val displays = context.getSystemService(DisplayManager::class.java)
        await("the simulated screen $spec") {
            val sizes = displays.displays.filter { it.displayId != Display.DEFAULT_DISPLAY && it.name != OTHER }
                .map { "${it.mode.physicalWidth}x${it.mode.physicalHeight}" }
            if (size == null) sizes.isEmpty() else sizes == listOf(size)
        }
    }

    /** One more screen, as a television beside the glasses, during [block]. */
    fun withOtherScreen(block: () -> Unit) {
        val picture = ImageReader.newInstance(1280, 720, PixelFormat.RGBA_8888, 2)
        val screen = context.getSystemService(DisplayManager::class.java).createVirtualDisplay(
            OTHER, 1280, 720, 240, picture.surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
        )
        try {
            block()
        } finally {
            screen.release()
            picture.close()
        }
    }

    fun player(): PlayerActivity? = PlayerLink.player as PlayerActivity?

    fun resumed(activity: AppCompatActivity?): Boolean =
        onMain { activity?.lifecycle?.currentState == Lifecycle.State.RESUMED }

    /** The film's view on the glasses, and the size of the screen it is on. */
    fun filmOnPanel(): Pair<OuToSbsGlView, String>? = onMain {
        WindowInspector.getGlobalWindowViews().filter { it.display?.displayId != Display.DEFAULT_DISPLAY }
            .firstNotNullOfOrNull { film(it) }
            ?.let { view -> view to view.display.mode.run { "${physicalWidth}x$physicalHeight" } }
    }

    private fun film(view: View): OuToSbsGlView? = when (view) {
        is OuToSbsGlView -> view.takeIf { it.isAttachedToWindow }
        is ViewGroup -> view.children.firstNotNullOfOrNull { film(it) }
        else -> null
    }

    /** A short film from the tests' own files, opened as another screen of the app does. */
    fun openFilm(title: String, asset: String = "player-regression.mp4") {
        val file = File(context.cacheDir, asset)
        instrumentation.context.assets.open(asset).use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        context.startActivity(InternalLaunch.mark(Intent(context, PlayerActivity::class.java)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            action = Intent.ACTION_VIEW
            setDataAndType(Uri.fromFile(file), "video/mp4")
            putExtra(PlayerActivity.EXTRA_TITLE, title)
            putExtra(PlayerActivity.EXTRA_START_POSITION_MS, 0L)
        })
    }

    /** What the player says of itself for `dumpsys activity`, as the smoothness script reads it. */
    fun dump(): String = onMain {
        val out = StringWriter()
        player()?.dump("", null, PrintWriter(out), null)
        out.toString()
    }

    fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    fun await(what: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 20_000
        while (!condition()) {
            assertTrue("waited in vain for $what", SystemClock.elapsedRealtime() < deadline)
            SystemClock.sleep(50)
        }
    }

    fun locked(): Boolean = ApplicationProvider.getApplicationContext<Context>()
        .getSystemService(KeyguardManager::class.java).isKeyguardLocked

    fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .use { it.readBytes().decodeToString() }

    companion object {
        const val FLAT = "1920x1080/240"
        const val STEREO = "3840x1080/240"
        private const val OTHER = "Other screen"
    }
}
