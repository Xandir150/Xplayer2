package com.teleteh.xplayer2.data.glasses

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.teleteh.xplayer2.R
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.concurrent.withLock

/**
 * Talks to XR glasses over USB HID.
 *
 * Detection covers every major brand currently shipping XR glasses with a USB-C
 * tether (the VID/PID list is mirrored from wheaney/XRLinuxDriver). The actual
 * `set display mode` command is only implemented for XREAL right now — see
 * [supportsRemoteSwitch]. For other brands the controller still reports the
 * connection so the UI can show an informative message instead of silently
 * staying empty.
 *
 * **Why not all brands?** Each vendor uses a different protocol:
 *   - XREAL: open MCU protocol over a 64-byte HID report, CRC-32, head 0xFD.
 *     Implemented here (see [GlassesProtocol]).
 *   - VITURE: HID, two generations with a protocol each (see [VitureProtocol]). No vendor SDK.
 *   - Rokid: plain EP0 USB vendor control transfers — Rokid's own documented command set,
 *     open (see [GlassesProtocol]'s Rokid section), no vendor SDK/interface claim needed.
 *   - TCL/RayNeo: closed-source SDK; Air 3s Pro / Air 4 Pro and GT have a reverse-engineered HID toggle.
 */
class GlassesController(private val appContext: Context) {

    enum class ConnectionState { Disconnected, NeedsPermission, Connected }
    enum class Brand { XREAL, VITURE, ROKID, RAYNEO }

    fun interface Listener {
        fun onChanged(state: ConnectionState, currentMode: Int)
    }

    private val usbManager: UsbManager =
        appContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    // One thread, so two quick picks reach the glasses in the order they were made.
    // Replaced with the connection, so a call that never returns blocks only its own glasses.
    @Volatile private var modeWorker = newModeWorker()
    private fun newModeWorker() = Executors.newSingleThreadExecutor { r -> Thread(r, "GlassesSetMode") }

    private var device: UsbDevice? = null
    private var connection: UsbDeviceConnection? = null
    // The device [connection] was opened on. [device] alone cannot tell: an attach sets it before
    // the connection is opened.
    private var connectedDevice: UsbDevice? = null
    // Runs the slow IMU start/stop and the final close of [connection], one at a time and in order,
    // so the connection is never closed under a reader. One per connection: if a USB call stalls
    // for good on some host, only that connection's thread is lost.
    private var usbWorker: ExecutorService? = null
    private var listener: Listener? = null
    private var playbackListener: Listener? = null
    // IMU head-orientation telemetry (XREAL only), started on demand via [setImuStreaming] while the
    // head-gesture menu is shown and stopped otherwise, so it doesn't drain power streaming the gyro
    // continuously. Exposed via [headOrientationDegrees]/[latestImuDebug]; null when not streaming.
    @Volatile private var imuReader: XrealImuReader? = null
    private val headOrientation = HeadOrientationTracker()
    // Latest raw IMU sample for the glasses debug HUD, as volatile scalars — avoids allocating a
    // FloatArray on every IMU packet (~1 kHz) which was churning the GC.
    @Volatile private var imuGx = 0f
    @Volatile private var imuGy = 0f
    @Volatile private var imuGz = 0f
    @Volatile private var imuAx = 0f
    @Volatile private var imuAy = 0f
    @Volatile private var imuAz = 0f
    @Volatile private var imuTemp = 0f
    @Volatile private var imuHasSample = false
    @Volatile private var imuSampleAtNs = 0L
    // Best-known CURRENT glasses mode (in-memory only — we no longer persist or force a remembered
    // mode): what the glasses last answered, or the last mode we sent THIS session, defaulting to 2D (the panel's power-on state).
    private var lastReportedMode: Int = GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_60
    // A mode the user EXPLICITLY picked while the device was still opening (RayNeo lazy-open): applied
    // once on connect, then cleared. NOT a remembered/persisted preference.
    private var pendingMode: Int? = null
    /** Told right before [pendingMode] is sent, which may be long after it was asked for. */
    private var onPendingMode: (() -> Unit)? = null
    // The deferred connect-time mode-push posted by openDevice(). Tracked so releaseConnection()/
    // a re-open can cancel exactly THIS post — a blanket removeCallbacksAndMessages(null) also
    // killed unrelated pending posts (setDisplayMode result callbacks),
    // silently swallowing their callbacks.
    private var pendingModePush: Runnable? = null
    // Bumped (main thread) after every successful mode WRITE; an async refreshDisplayMode() read
    // only applies its result if no write landed while it was reading (see refreshDisplayMode).
    private var modeWriteSeq = 0
    // Single-flight latch for refreshDisplayMode's reader thread.
    private val refreshInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    // Interfaces we successfully claimed — we only ever release what we actually took.
    private val claimedInterfaces: MutableList<UsbInterface> = mutableListOf()

    @Volatile
    private var registered: Boolean = false

    // How many UI surfaces currently want the glasses link (MainActivity + PlayerActivity each
    // acquire one). The USB connection opens on the first acquire and is only released when the
    // last one lets go — so it survives the MainActivity→PlayerActivity hand-off. Without this,
    // MainActivity.onStop() used to tear the connection down the moment the player took over the
    // glasses, leaving features that read from USB (e.g. the Lazy-3D head-tracking IMU) with no
    // link for the entire playback session.
    private var acquireCount: Int = 0

    private val permissionAction = "com.teleteh.xplayer2.USB_PERMISSION"

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    val dev = intent.usbDevice() ?: return
                    if (!dev.isSupportedGlasses()) return
                    Log.i(TAG, "Glasses attached: ${dev.deviceName}")
                    attachOrRequestPermission(dev)
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val dev = intent.usbDevice() ?: return
                    if (dev != device) return
                    Log.i(TAG, "Glasses detached: ${dev.deviceName}")
                    releaseConnection()
                    notifyState()
                }
                permissionAction -> {
                    val dev = intent.usbDevice() ?: return
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted) {
                        // Some are never opened, also when a grant arrives from elsewhere.
                        if (dev.matchedDevice()?.neverOpened == true) notifyState() else openDevice(dev)
                    } else {
                        Log.w(TAG, "USB permission denied for ${dev.deviceName}")
                        pendingMode = null   // not to be applied by some later connect
                        notifyState()
                    }
                }
            }
        }
    }

    fun setListener(l: Listener?) {
        listener = l
        notifyState()
    }

    /** Takes [l] off, unless another screen has put its own listener there meanwhile. */
    fun clearListener(l: Listener) {
        if (listener === l) listener = null
    }

    /**
     * A second listener slot, for playback.
     *
     * Deliberately not a list and not a replacement for [setListener]: that one belongs to
     * MainActivity's toolbar chip and is cleared in its onStop, which — because onStop runs *after*
     * the next activity's onStart — would silently wipe a listener PlayerActivity had just set.
     * Two named slots make ownership unambiguous instead of ordering-dependent.
     */
    /**
     * Who hears that the screen of XREAL glasses went off or came on, as they report it when they
     * are taken off and put on. Called on the main thread. The reports are read only while somebody
     * listens.
     */
    private var screenListener: ((Boolean) -> Unit)? = null

    fun setScreenListener(l: (Boolean) -> Unit) {
        screenListener = l
        startReports()
    }

    /** Takes [l] off, unless another player has put its own there meanwhile. */
    fun clearScreenListener(l: (Boolean) -> Unit) {
        if (screenListener !== l) return
        screenListener = null
        stopReports()
    }

    fun setPlaybackListener(l: Listener?) {
        playbackListener = l
        l?.onChanged(currentState(), lastMode())
    }

    // XREAL host devices (Beam / Beam Pro) ARE the glasses' host: the glasses are the device's own
    // display, and the host's own services + the temple button drive their display mode. We must NOT
    // claim the glasses' HID interfaces or send MCU mode commands there — doing so hijacks control
    // from the host and breaks the picture (mode conflict, one-eye, black). On such hosts the
    // controller stays passive and the app runs as a plain player; the host handles the glasses + 3D.
    // (A phone is never branded XREAL, so the normal phone + USB-glasses path is unaffected.)
    private val hostDrivesGlasses: Boolean = isXrealHost()

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    fun register() {
        if (hostDrivesGlasses) {
            Log.i(TAG, "XREAL host (${Build.MANUFACTURER}/${Build.MODEL}) drives the glasses itself — controller stays passive (no HID claim / mode push)")
            notifyState()
            return
        }
        // Ref-counted: a second acquirer just bumps the count; the receiver and USB connection
        // are already up from the first.
        acquireCount++
        if (registered) return
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(permissionAction)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        registered = true
        // Hot-plug recovery: glasses might already be plugged in.
        findAttachedGlasses()?.let { attachOrRequestPermission(it) }
        notifyState()
    }

    fun unregister() {
        // Ref-counted: only the last release actually tears down the receiver + connection.
        if (acquireCount > 0) acquireCount--
        if (acquireCount > 0) return
        if (!registered) return
        try { appContext.unregisterReceiver(receiver) } catch (_: Exception) { }
        registered = false
        releaseConnection()
    }

    /** Returns true if at least one supported pair of glasses is plugged in (independent of permission). */
    fun isGlassesAttached(): Boolean = findAttachedGlasses() != null

    /**
     * Quiet re-probe (call on resume): finish bringing up an attached device we ALREADY have
     * permission for — e.g. the grant landed while the activity was paused. Never prompts, so it's safe to call every onResume.
     */
    fun reprobeIfPermitted() {
        if (hostDrivesGlasses) return
        val dev = device ?: findAttachedGlasses() ?: return
        val matched = dev.matchedDevice() ?: return
        if (matched.neverOpened) return
        if (!usbManager.hasPermission(dev)) return
        when (matched.brand) {
            Brand.RAYNEO -> Unit   // lazy by design — only opens from an explicit mode switch
            else -> if (connection == null) openDevice(dev)
        }
    }

    /**
     * Re-fire the system USB permission prompt for the attached glasses — the user's recovery
     * path when the chip is stuck on "needs permission" (e.g. they dismissed the first prompt).
     * No-op when there's nothing attached or permission already exists (then [reprobeIfPermitted]
     * is the right call — the picker does both).
     */
    fun requestPermissionAgain() {
        val dev = device ?: findAttachedGlasses() ?: return
        if (dev.matchedDevice()?.neverOpened == true) return
        if (!usbManager.hasPermission(dev)) requestUsbPermission(dev) else reprobeIfPermitted()
    }

    fun currentState(): ConnectionState = when {
        // RayNeo is detected but self-managed: we open it lazily (only when the user switches mode
        // from the picker), so "present" counts as Connected — we never sit in NeedsPermission and
        // nag, and we never auto-prompt on attach.
        currentBrand() == Brand.RAYNEO -> ConnectionState.Connected
        // Never opened: present counts as Connected (see SupportedDevice).
        currentMatched()?.neverOpened == true -> ConnectionState.Connected
        // Driven over their own network link, which needs no USB permission.
        currentMatched()?.oneSeries == true -> ConnectionState.Connected
        connection != null -> ConnectionState.Connected
        device != null -> ConnectionState.NeedsPermission
        else -> ConnectionState.Disconnected
    }

    /** The matched table entry (brand/model/capabilities) for the attached glasses, or null. */
    private fun currentMatched(): SupportedDevice? = (device ?: findAttachedGlasses())?.matchedDevice()

    /** Returns the brand of the currently attached glasses, or null if none. */
    fun currentBrand(): Brand? = currentMatched()?.brand

    /** True for detected glasses that switch 2D/3D only in their own menu (see SupportedDevice). */
    fun isSelfManaged(): Boolean = currentMatched()?.selfManaged == true

    /** USB path of the attached known glasses ("/dev/bus/usb/001/005"); a replug gets a new one. */
    fun attachedDeviceName(): String? = (device ?: findAttachedGlasses())?.deviceName

    /** "XREAL xbx a01+": brand and model of the attached glasses, or a generic name. */
    fun modelLabel(): String = currentMatched()?.let { "${it.brand.name} ${it.model}" } ?: "XR"

    /** Human-readable model string for the currently attached glasses, or null. */
    fun currentModel(): String? = currentMatched()?.model

    /** True only for a RayNeo model we have a verified USB 2D/3D toggle for (gated by VID/PID). */
    private fun rayneoToggleCapable(): Boolean =
        currentMatched()?.let { it.brand == Brand.RAYNEO && it.rayneoToggle } == true

    /**
     * True only for brands/models whose 2D/3D switching we can actually drive: XREAL (HID MCU),
     * VITURE (HID), Rokid (open vendor control transfer), and a RayNeo model with a verified HID
     * toggle. Every other RayNeo is detected but self-managed via its own buttons, so it returns
     * false there.
     */
    fun supportsRemoteSwitch(): Boolean =
        (currentBrand() == Brand.XREAL && currentMatched()?.selfManaged != true) ||
            currentMatched()?.viture != null ||
            currentBrand() == Brand.ROKID || rayneoToggleCapable()

    /**
     * Send a "write display mode" command to the connected glasses.
     *
     * Does blocking USB I/O (XREAL/RayNeo: `bulkTransfer`/`controlTransfer` with up to ~1000ms
     * timeouts) or waits for the network link (XREAL One series) — so the actual work runs on a background thread; [callback] (if given) fires on
     * the main thread once it's done. This used to run synchronously on the CALLER's thread,
     * which for a menu click meant blocking the UI thread for up to ~1s right inside input
     * dispatch — a plausible contributor to "Input dispatching timed out" ANRs, worse on slow
     * devices (this app also targets Android TV boxes) or a repeated tap before the UI caught up.
     *
     * No-op (callback invoked with false, nothing sent) if either no glasses are connected, or
     * the connected glasses' brand isn't supported for remote switching yet. The caller is
     * expected to gate UI on [currentState] and [supportsRemoteSwitch] first.
     */
    fun setDisplayMode(mode: Int, callback: ((Boolean) -> Unit)? = null) {
        val matched = currentMatched()
        val brand = matched?.brand
        val worker = modeWorker
        worker.execute {
            // The glasses this was meant for may be gone by the time it is its turn.
            val ok = if (worker !== modeWorker) false else try { when (brand) {
                // XREAL: over the network link of the One series, else HID MCU "write display mode".
                Brand.XREAL -> if (matched.oneSeries) {
                    XrealOneController.get(appContext).setStereoBlocking(GlassesProtocol.is3DMode(mode))
                } else sendMcuCommand(GlassesProtocol.MCU_MSG_W_DISP_MODE, byteArrayOf(mode.toByte()))
                // VITURE: any SBS mode means "3D on".
                Brand.VITURE -> matched.viture?.let { sendVitureDisplayMode(it, GlassesProtocol.is3DMode(mode)) } ?: false
                // RayNeo (verified models only): reverse-engineered HID 2D/3D toggle — any SBS mode = 3D.
                // Only send once we've actually opened the device (via requestRayneoControl from the
                // picker); automatic re-applies while still passive are a no-op so they never trigger
                // a USB prompt.
                Brand.RAYNEO -> if (connection != null) sendRayneoDisplayMode(GlassesProtocol.is3DMode(mode)) else false
                // Rokid: open vendor control transfer — any SBS mode means "3D on".
                Brand.ROKID -> sendRokidDisplayMode(GlassesProtocol.is3DMode(mode))
                else -> false
            } } catch (e: Throwable) {
                // A USB failure on this bare thread would otherwise kill the process.
                Log.w(TAG, "setDisplayMode failed", e)
                false
            }
            mainHandler.post {
                if (ok) {
                    // Bump the write sequence so an in-flight refreshDisplayMode() read that
                    // STARTED before this write can't post its stale pre-write mode over us.
                    modeWriteSeq++
                    lastReportedMode = mode   // in-memory only — reflects what we just sent; not persisted
                    notifyState()
                }
                callback?.invoke(ok)
            }
        }
    }

    /**
     * The modes the user can pick, and the only ones ever sent, for the glasses that are plugged in.
     * VITURE, RayNeo and Rokid have a plain 2D/3D switch here (Rokid has refresh rates and panels
     * too, but only two of its modes are confirmed safe, see [sendRokidDisplayMode]).
     */
    fun offeredModes(): List<Int> = when {
        !supportsRemoteSwitch() -> emptyList()
        // 3D is 60 Hz there. The rate of 2D is the user's, set on the glasses or in the Glasses tab.
        currentMatched()?.oneSeries == true -> listOf(
            GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_60,
            GlassesProtocol.MCU_DISPLAY_MODE_3840x1080_60_SBS,
        )
        currentBrand() == Brand.XREAL -> listOf(
            GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_60,
            GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_72,
            GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_90,
            GlassesProtocol.MCU_DISPLAY_MODE_3840x1080_60_SBS,
            GlassesProtocol.MCU_DISPLAY_MODE_3840x1080_72_SBS,
            GlassesProtocol.MCU_DISPLAY_MODE_3840x1080_90_SBS,
        )
        else -> listOf(
            GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_60,
            GlassesProtocol.MCU_DISPLAY_MODE_3840x1080_90_SBS,
        )
    }

    /** The name of one of [offeredModes] in the picker. */
    fun modeLabel(context: Context, mode: Int): String {
        val wide = GlassesProtocol.is3DMode(mode)
        if (currentBrand() != Brand.XREAL || currentMatched()?.oneSeries == true) {
            return context.getString(if (wide) R.string.glasses_mode_3d_plain else R.string.glasses_mode_2d_plain)
        }
        return context.getString(
            if (wide) R.string.glasses_mode_3d_sbs else R.string.glasses_mode_2d, GlassesProtocol.refreshRate(mode)
        )
    }

    /**
     * Asks the glasses for the mode they are in. [callback] gets null, on the main thread, when they
     * do not answer or cannot be asked.
     */
    fun readDisplayMode(callback: (Int?) -> Unit) {
        val brand = currentBrand()
        val conn = connection
        val dev = device
        val oneSeries = currentMatched()?.oneSeries == true
        if (!oneSeries && (brand == null || conn == null || dev == null)) {
            mainHandler.post { callback(null) }
            return
        }
        // On the mode thread, so it neither overtakes a command nor reads the answer to one.
        try {
            modeWorker.execute {
                val mode = try { queryActualModeBlocking(oneSeries, brand, dev, conn) } catch (_: Throwable) { null }
                mainHandler.post { callback(mode) }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            mainHandler.post { callback(null) }
        }
    }

    fun lastMode(): Int = lastReportedMode

    /**
     * Ask the glasses what display mode they're ACTUALLY in right now (XREAL: MCU "read display
     * mode"; Rokid: the GET vendor request), instead of trusting [lastReportedMode] — which only
     * reflects the last write WE sent and can drift from reality (a write can silently fail to
     * take on the panel, or the mode changed via the glasses' own button/menu). Does blocking USB
     * I/O, so it runs off the main thread; [lastReportedMode] and the [Listener] update on the
     * main thread once the reply lands (or not, if the panel doesn't answer).
     */
    fun refreshDisplayMode() {
        val brand = currentBrand() ?: return
        val oneSeries = currentMatched()?.oneSeries == true
        val conn = connection
        val dev = device
        if (!oneSeries && (conn == null || dev == null)) return
        // Single-flight: onStart + onResume + display-change events fire back-to-back and each
        // used to spawn its own reader thread; concurrent readers on the same IN endpoint eat
        // each other's replies (wasted retries). One in-flight query serves them all.
        if (!refreshInFlight.compareAndSet(false, true)) return
        val seqAtStart = modeWriteSeq
        Thread({
            try {
                // One retry: right after a mode switch the panel/MCU can be mid-negotiation and
                // miss the first read (times out / doesn't answer yet) — a short pause + second
                // try catches it without the caller needing its own retry logic.
                var mode = queryActualModeBlocking(oneSeries, brand, dev, conn)
                if (mode == null) {
                    try { Thread.sleep(250) } catch (_: InterruptedException) {}
                    mode = queryActualModeBlocking(oneSeries, brand, dev, conn)
                }
                if (mode != null) {
                    mainHandler.post {
                        // A write that landed while we were reading is newer than what we read —
                        // don't clobber it with the pre-write panel state. Re-query instead: the
                        // caller's own post-write refresh may have been swallowed by the
                        // single-flight latch while THIS read was still in flight, so without the
                        // re-query nobody would ever read back the post-write panel state.
                        if (modeWriteSeq != seqAtStart) {
                            mainHandler.postDelayed({ refreshDisplayMode() }, 150)
                            return@post
                        }
                        if (mode != lastReportedMode) {
                            Log.i(TAG, "Glasses display mode refresh: 0x${lastReportedMode.toString(16)} -> 0x${mode.toString(16)}")
                        }
                        lastReportedMode = mode
                        notifyState()
                    }
                }
            } finally {
                refreshInFlight.set(false)
            }
        }, "GlassesModeQuery").start()
    }

    /**
     * Dispatches the brand-specific "read actual mode" query and maps its result into the
     * canonical [GlassesProtocol.MCU_DISPLAY_MODE_*] space that [lastReportedMode] uses for every
     * brand (XREAL's own consts double as that shared currency — see [lastMode]/[setDisplayMode]).
     */
    /** Two readers at once would take each other's answers. */
    private val modeQueryLock = Any()

    private fun queryActualModeBlocking(
        oneSeries: Boolean, brand: Brand?, dev: UsbDevice?, conn: UsbDeviceConnection?
    ): Int? {
        if (oneSeries) return XrealOneController.get(appContext).isStereoBlocking()?.let { wide ->
            if (wide) GlassesProtocol.MCU_DISPLAY_MODE_3840x1080_60_SBS else GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_60
        }
        if (dev == null || conn == null) return null
        return when (brand) {
            Brand.VITURE -> dev.matchedDevice()?.viture?.let { queryVitureModeBlocking(it, dev, conn) }?.let { mode ->
                if (VitureProtocol.is3d(mode)) GlassesProtocol.MCU_DISPLAY_MODE_3840x1080_90_SBS
                else GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_60
            }
            Brand.XREAL -> queryDisplayModeBlocking(dev, conn)
            Brand.ROKID -> queryRokidDisplayModeBlocking(conn)?.let { raw ->
                if (raw in ROKID_SBS_MODES) GlassesProtocol.MCU_DISPLAY_MODE_3840x1080_90_SBS
                else GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_60
            }
            Brand.RAYNEO -> queryRayneoIs3dBlocking(dev, conn)?.let { wide ->
                if (wide) GlassesProtocol.MCU_DISPLAY_MODE_3840x1080_90_SBS
                else GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_60
            }
            else -> null
        }
    }

    /**
     * The interface that takes VITURE's commands: HID with a way in and a way out. The first
     * generation has a second one like it for motion, so its number decides there.
     */
    private fun vitureInterface(generation: VitureProtocol.Generation, dev: UsbDevice): UsbInterface? {
        val both = (0 until dev.interfaceCount).map { dev.getInterface(it) }.filter { intf ->
            intf.interfaceClass == UsbConstants.USB_CLASS_HID &&
                intf.endpointTo(UsbConstants.USB_DIR_IN) != null && intf.endpointTo(UsbConstants.USB_DIR_OUT) != null
        }
        return both.firstOrNull {
            generation == VitureProtocol.Generation.FIRST && it.id == VitureProtocol.FIRST_COMMAND_INTERFACE
        } ?: both.firstOrNull()
    }

    private fun UsbInterface.endpointTo(direction: Int): UsbEndpoint? =
        (0 until endpointCount).map { getEndpoint(it) }.firstOrNull { it.direction == direction }

    private fun writeViture(intf: UsbInterface, conn: UsbDeviceConnection, frame: ByteArray): Boolean {
        val out = intf.endpointTo(UsbConstants.USB_DIR_OUT) ?: return false
        val sent = conn.bulkTransfer(out, frame, frame.size, VITURE_WRITE_TIMEOUT_MS)
        if (sent != frame.size) Log.w(TAG, "VITURE command: $sent of ${frame.size} bytes sent")
        return sent == frame.size
    }

    private fun sendVitureDisplayMode(generation: VitureProtocol.Generation, on: Boolean): Boolean {
        val conn = connection ?: return false
        val intf = vitureInterface(generation, device ?: return false) ?: return false
        return writeViture(intf, conn, generation.setMode(if (on) VitureProtocol.MODE_3D else VitureProtocol.MODE_2D))
    }

    /** Asks VITURE glasses for their display mode. Null when they do not answer in time. */
    private fun queryVitureModeBlocking(
        generation: VitureProtocol.Generation, dev: UsbDevice, conn: UsbDeviceConnection
    ): Int? = synchronized(modeQueryLock) {
        val intf = vitureInterface(generation, dev) ?: return null
        val input = intf.endpointTo(UsbConstants.USB_DIR_IN) ?: return null
        if (!writeViture(intf, conn, generation.getMode())) return null
        val buf = ByteArray(VitureProtocol.PACKET_SIZE)
        // Answers to earlier commands, events and motion reports wait in the same queue.
        repeat(VITURE_MAX_REPLIES) {
            val read = conn.bulkTransfer(input, buf, buf.size, MCU_READ_TIMEOUT_MS)
            if (read <= 0) return null
            generation.modeFromReply(buf, read)?.let { return it }
        }
        null
    }

    /** Asks RayNeo glasses for their state. Null when they do not answer in time. */
    private fun queryRayneoIs3dBlocking(dev: UsbDevice, conn: UsbDeviceConnection): Boolean? =
        synchronized(modeQueryLock) {
            if (!sendRayneoCommand(GlassesProtocol.RAYNEO_CMD_DEVICE_INFO)) return null
            val hid = rayneoInterface(dev) ?: return null
            val input = (0 until hid.endpointCount).map { hid.getEndpoint(it) }
                .firstOrNull { it.direction == UsbConstants.USB_DIR_IN } ?: return null
            val buf = ByteArray(GlassesProtocol.RAYNEO_FRAME_SIZE)
            // Another app may have left the motion reports on: some hundred a second in this queue.
            repeat(RAYNEO_MAX_REPLIES) {
                val read = conn.bulkTransfer(input, buf, buf.size, MCU_READ_TIMEOUT_MS)
                if (read <= 0) return null
                GlassesProtocol.rayneoIs3dFromReply(buf, read)?.let { return it }
            }
            null
        }

    /** The thread that reads what the glasses say on their own, and the flag that ends it. */
    private var reports: Pair<Thread, java.util.concurrent.atomic.AtomicBoolean>? = null
    /** Told to stop, and maybe still in their last read: the connection closes after them. */
    private val endingReports = mutableListOf<Thread>()

    /** The queue has been empty since the reports started: what comes now is news. */
    @Volatile
    private var reportsCurrent = false

    /**
     * The MCU queue has two readers, the reports and the answer to a command. A command keeps the
     * queue from its sending to its answer, else the reports would take the answer. It passes on
     * the reports that it reads meanwhile.
     */
    private val mcuReadLock = java.util.concurrent.locks.ReentrantLock(true)

    /**
     * Where the reports arrive. [mcuInterfaces] counts places in the list, which holds the sound
     * interfaces too, so only HID is taken, and never the motion sensor's endpoint.
     */
    private fun mcuInEndpoints(dev: UsbDevice): List<UsbEndpoint> =
        mcuInterfaces(dev).filter { it < dev.interfaceCount }.map { dev.getInterface(it) }
            .filter { it.interfaceClass == UsbConstants.USB_CLASS_HID }
            .flatMap { intf -> (0 until intf.endpointCount).map { intf.getEndpoint(it) } }
            .filter {
                it.direction == UsbConstants.USB_DIR_IN && it.type == UsbConstants.USB_ENDPOINT_XFER_INT &&
                    it.address != XrealImuReader.IMU_IN_ENDPOINT
            }

    private fun startReports() {
        if (screenListener == null || reports != null) return
        val conn = connection ?: return
        val dev = device ?: return
        val matched = dev.matchedDevice() ?: return
        if (matched.brand != Brand.XREAL || matched.oneSeries) return
        val endpoints = mcuInEndpoints(dev)
        if (endpoints.isEmpty()) return
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        // What waited in the queue from before is old news: act only once it has been empty.
        reportsCurrent = false
        val thread = Thread({
            val buf = ByteArray(GlassesProtocol.MCU_PACKET_SIZE)
            while (!stop.get()) {
                var quiet = true
                for (ep in endpoints) {
                    if (stop.get()) break
                    val asked = android.os.SystemClock.elapsedRealtime()
                    val read = mcuReadLock.withLock {
                        // Asked again here: the wait for the turn may have outlived the connection.
                        if (stop.get()) -1 else try {
                            conn.bulkTransfer(ep, buf, buf.size, REPORTS_READ_MS)
                        } catch (_: Throwable) { -1 }
                    }
                    if (read > 0) {
                        quiet = false
                        if (reportsCurrent) passReport(buf, read, stop)
                    } else if (android.os.SystemClock.elapsedRealtime() - asked < REPORTS_READ_MS / 2) {
                        // Refused at once, as by glasses that are being unplugged: do not spin.
                        android.os.SystemClock.sleep(REPORTS_READ_MS.toLong())
                    }
                }
                if (quiet && !stop.get()) reportsCurrent = true
            }
        }, "GlassesReports")
        reports = thread to stop
        thread.start()
    }

    private fun stopReports() {
        val (thread, stop) = reports ?: return
        stop.set(true)
        reports = null
        reportsCurrent = false
        endingReports.removeAll { !it.isAlive }
        endingReports.add(thread)
    }

    private fun passReport(packet: ByteArray, length: Int, stop: java.util.concurrent.atomic.AtomicBoolean? = null) {
        val on = GlassesProtocol.screenOnFromReport(packet, length) ?: return
        Log.i(TAG, "The glasses say their screen is ${if (on) "on" else "off"}")
        mainHandler.post { if (stop?.get() != true) screenListener?.invoke(on) }
    }

    /**
     * Send the MCU "read display mode" request and read back one reply packet on the MCU
     * interface's IN endpoint. Returns the parsed mode byte, or null if the panel didn't answer
     * in time / the reply didn't parse (unknown firmware reply shape — logged for diagnosis).
     */
    private fun queryDisplayModeBlocking(dev: UsbDevice, conn: UsbDeviceConnection): Int? =
        mcuReadLock.withLock {
            if (!sendMcuCommand(GlassesProtocol.MCU_MSG_R_DISP_MODE, ByteArray(0))) return null
            for (i in 0 until dev.interfaceCount) {
                if (i !in mcuInterfaces(dev)) continue
                val intf = dev.getInterface(i)
                for (j in 0 until intf.endpointCount) {
                    val ep = intf.getEndpoint(j)
                    if (ep.direction != UsbConstants.USB_DIR_IN || ep.type != UsbConstants.USB_ENDPOINT_XFER_INT) continue
                    // Answers to earlier commands and button events wait in the same queue.
                    for (attempt in 0 until MCU_MAX_REPLIES) {
                        val buf = ByteArray(GlassesProtocol.MCU_PACKET_SIZE)
                        val read = try { conn.bulkTransfer(ep, buf, buf.size, MCU_READ_TIMEOUT_MS) } catch (_: Throwable) { -1 }
                        if (read <= 0) break
                        if (reportsCurrent) passReport(buf, read)
                        Log.i(TAG, "MCU reply (iface $i, $read bytes): " +
                            buf.copyOfRange(0, read).joinToString(" ") { "%02x".format(it) })
                        GlassesProtocol.displayModeFromReply(buf, read)?.let { return it }
                    }
                }
            }
            null
        }


    /**
     * Hand the live USB connection + device to a feature that needs to read from a
     * different endpoint (e.g. [XrealImuReader]). Returns null until the user grants
     * USB permission and we successfully claim the HID interfaces.
     */
    fun connectionForFeature(): Pair<UsbDevice, UsbDeviceConnection>? {
        val d = device ?: return null
        val c = connection ?: return null
        return d to c
    }

    // --- internals ---

    private fun findAttachedGlasses(): UsbDevice? =
        usbManager.deviceList.values.firstOrNull { it.isSupportedGlasses() }

    private fun attachOrRequestPermission(dev: UsbDevice) {
        device = dev
        val matched = dev.matchedDevice()
        if (matched?.neverOpened == true) {
            Log.i(TAG, "${matched.brand} ${matched.model} attached — never opened (no permission, no HID claim)")
            notifyState()
            return
        }
        // RayNeo: never PROMPT for USB on attach (the glasses self-manage 2D/3D via the temple-button
        // combo, and they're dropped from the manifest USB filter so plugging in stays silent). BUT the
        // panel reverts to 2D on every disconnect, so if the user already granted USB access earlier for
        // a toggle-capable model (Air 3s Pro), silently re-open and re-assert their saved 2D/3D mode on
        // reconnect — no new prompt. Without an existing grant we stay fully passive and open lazily only
        // when the user actually picks a mode (see [requestRayneoControl]).
        if (matched?.brand == Brand.RAYNEO) {
            if (matched.rayneoToggle && usbManager.hasPermission(dev)) {
                Log.i(TAG, "RayNeo ${matched.model} reattached with USB permission — re-asserting saved mode")
                openDevice(dev)
            } else {
                Log.i(TAG, "RayNeo ${matched.model} attached — passive (no auto permission; opens lazily on mode switch)")
                notifyState()
            }
            return
        }
        if (usbManager.hasPermission(dev)) {
            openDevice(dev)
        } else {
            requestUsbPermission(dev)
        }
    }

    /** Fire the system USB-permission prompt for [dev]; the grant comes back to [receiver]. */
    private fun requestUsbPermission(dev: UsbDevice) {
        // Must be mutable on 31+: the system fills in EXTRA_DEVICE / EXTRA_PERMISSION_GRANTED
        // when the user answers the dialog. The intent is explicit (setPackage), so this is safe.
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        else PendingIntent.FLAG_UPDATE_CURRENT
        val pi = PendingIntent.getBroadcast(
            appContext, 0,
            Intent(permissionAction).setPackage(appContext.packageName),
            flags
        )
        usbManager.requestPermission(dev, pi)
        notifyState()
    }

    /**
     * Lazily bring up control of a toggle-capable RayNeo (Air 3s Pro) the first time the user picks a
     * 2D/3D mode in the glasses menu. Persists the chosen [mode] and opens the device (requesting USB
     * permission if needed); the open path re-applies the saved mode, so the HID command is sent once
     * access is granted. No-op (false) for any RayNeo we don't have a verified toggle for. This is the
     * ONLY place RayNeo asks for USB permission — never on attach — so plugging the glasses in is silent.
     */
    fun requestRayneoControl(mode: Int, onSend: (() -> Unit)? = null): Boolean {
        if (!rayneoToggleCapable()) return false
        val dev = device ?: findAttachedGlasses() ?: return false
        // Applied once the device opens (no persistence), and reported only when it took.
        pendingMode = mode
        onPendingMode = onSend
        if (usbManager.hasPermission(dev)) openDevice(dev) else requestUsbPermission(dev)
        return true
    }

    private fun openDevice(dev: UsbDevice) {
        if (connection != null) {
            if (connectedDevice == dev && pendingMode == null) {
                // register() found the glasses, and then their ATTACHED broadcast arrived too. The
                // link is up and may be in use, so keep it.
                Log.i(TAG, "Glasses already open: ${dev.deviceName}")
                device = dev
                notifyState()
                if (synchronized(imuOwners) { imuOwners.isNotEmpty() }) startImuTelemetry()
                return
            }
            // Other glasses, or a RayNeo mode pick that did not go through on the open link (see
            // [requestRayneoControl]): start over on a fresh connection.
            closeConnection(releaseInterfaces = false)
        }
        val conn = usbManager.openDevice(dev)
        if (conn == null) {
            Log.e(TAG, "openDevice failed for ${dev.deviceName}")
            pendingMode = null
            device = null
            notifyState()
            return
        }
        // CRITICAL: only claim HID interfaces. XREAL Air is a composite USB device that also
        // exposes a USB Audio Class interface (stereo over USB) and a display interface — if we
        // touch those at all (even with force=false) we risk yanking them away from Android's
        // audio / display drivers, killing system-wide audio. The HID interfaces, on the other
        // hand, the kernel always grabs first with the generic HID driver, so we DO need
        // force=true there to take over — otherwise bulkTransfer on the MCU endpoint silently
        // fails and the 2D/3D mode toggle stops working.
        claimedInterfaces.clear()
        for (i in 0 until dev.interfaceCount) {
            val intf = dev.getInterface(i)
            if (intf.interfaceClass != UsbConstants.USB_CLASS_HID) {
                continue
            }
            // force=true is safe here: the only thing competing for an XREAL HID interface is
            // Android's generic kernel HID handler, not the audio / display HALs. Those live on
            // different interfaces (class != HID) which we skipped above.
            val ok = conn.claimInterface(intf, true)
            if (ok) {
                claimedInterfaces.add(intf)
            } else {
                Log.w(TAG, "Failed to claim HID interface $i — MCU commands may not reach the glasses")
            }
        }
        device = dev
        connection = conn
        connectedDevice = dev
        usbWorker = Executors.newSingleThreadExecutor { r -> Thread(r, "GlassesUsb") }
        // We no longer force a remembered mode on connect — it sometimes restored the WRONG mode.
        // The panel powers on in 2D, so reflect that; apply ONLY a mode the user explicitly picked
        // while the device was still opening (RayNeo lazy-open), then forget it.
        lastReportedMode = GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_60
        Log.i(TAG, "Glasses connected: ${dev.deviceName}, ${claimedInterfaces.size} HID interface(s) claimed")
        notifyState()
        pendingModePush?.let { mainHandler.removeCallbacks(it) }
        val pending = pendingMode
        val onSend = onPendingMode
        pendingMode = null
        onPendingMode = null
        val push = Runnable {
            pendingModePush = null
            // Confirm the panel's ACTUAL mode once the MCU has had time to come up — a write can
            // silently fail to take, or the panel could already be in a different mode than our
            // 2D power-on assumption above (e.g. it never actually powered off). setDisplayMode is
            // async now, so chain the refresh through its callback rather than firing both at once
            // (which could read back before the write actually lands).
            if (pending != null) {
                onSend?.invoke()
                setDisplayMode(pending) { refreshDisplayMode() }
            } else refreshDisplayMode()
        }
        pendingModePush = push
        mainHandler.postDelayed(push, MODE_PUSH_DELAY_MS)
        startReports()
        // IMU is started on demand (setImuStreaming) so it doesn't burn power streaming
        // continuously while connected — but a wish expressed before the glasses were open
        // (player raised first, USB permission granted after) is honoured now.
        if (synchronized(imuOwners) { imuOwners.isNotEmpty() }) startImuTelemetry()
    }

    private fun releaseConnection() {
        // Cancel only OUR deferred connect-time mode push. A blanket
        // removeCallbacksAndMessages(null) here used to also delete pending setDisplayMode
        // result posts (their callbacks silently never fired).
        pendingModePush?.let { mainHandler.removeCallbacks(it) }
        pendingModePush = null
        pendingMode = null
        modeWorker.shutdown()   // what is queued still runs, and reports false
        modeWorker = newModeWorker()
        closeConnection(releaseInterfaces = true)
        device = null
    }

    /**
     * Stop the IMU, release the interfaces and close the connection, in that order, off the main
     * thread. Pass [releaseInterfaces] = false when the same device is about to be opened again:
     * releaseInterface() hands the interface back to the kernel's HID driver, which could then race
     * the new claim. Closing drops the old claims anyway.
     */
    private fun closeConnection(releaseInterfaces: Boolean) {
        stopImuTelemetry()
        stopReports()
        val readers = endingReports.toList()
        endingReports.clear()
        val c = connection
        val worker = usbWorker
        if (c != null && worker != null) {
            // UsbDeviceConnection.releaseInterface() is a blocking ioctl; on some hosts it stalls
            // and froze the main thread in onStop (Play Console ANR). Release off-main.
            val interfaces = if (releaseInterfaces) claimedInterfaces.toList() else emptyList()
            worker.execute {
                // A connection must not be closed under a read.
                for (reader in readers) {
                    try { reader.join(REPORTS_STOP_MS) } catch (_: InterruptedException) { }
                }
                for (intf in interfaces) {
                    try { c.releaseInterface(intf) } catch (_: Exception) { }
                }
                try { c.close() } catch (_: Exception) { }
            }
            // Lets the queued work finish, then ends the thread.
            worker.shutdown()
        }
        claimedInterfaces.clear()
        connection = null
        connectedDevice = null
        usbWorker = null
    }

    /**
     * Start streaming IMU samples into [headOrientation] (XREAL only). The start command does
     * blocking USB I/O, so it runs off the main thread. No-op if already starting or running, or
     * not XREAL. A reader whose stream died is replaced; the new one switches the stream off and on
     * again itself, so the dead one needs no stop.
     */
    private fun startImuTelemetry() {
        if (imuReader?.hasEnded() == false) return
        if (currentBrand() != Brand.XREAL) return
        val dev = device ?: return
        val conn = connection ?: return
        val worker = usbWorker ?: return
        headOrientation.reset()
        imuSession++
        imuHasSample = false
        val reader = XrealImuReader(dev, conn)
        imuReader = reader
        val offsetId = "$KEY_GYRO_OFFSET${dev.productId}_${runCatching { dev.serialNumber }.getOrNull().hashCode()}"
        worker.execute {
            var first = true
            val ok = reader.start { gx, gy, gz, ax, ay, az, temp, t ->
                // A last report from a reader being stopped must not leak into the next session.
                if (imuReader !== reader) return@start
                if (first) {
                    first = false
                    // The factory calibration is in the readings already, so what is left of the
                    // offset is another number with it than without it.
                    startGyroOffset(offsetId, reader.calibration.isFactory)
                }
                // Gyro *and* accelerometer: the tracker fuses them so pitch/roll stay anchored to
                // gravity instead of drifting off with the gyro.
                headOrientation.accumulate(gx, gy, gz, ax, ay, az, t)
                imuGx = gx; imuGy = gy; imuGz = gz
                imuAx = ax; imuAy = ay; imuAz = az; imuTemp = temp
                imuSampleAtNs = System.nanoTime()
                imuHasSample = true
            }
            if (ok) {
                Log.i(TAG, "IMU telemetry streaming")
            } else {
                Log.w(TAG, "IMU telemetry failed to start")
                mainHandler.post { if (imuReader === reader) imuReader = null }
            }
        }
    }

    /** Which glasses the offset in [headOrientation] was measured on. Reader thread, then main. */
    @Volatile private var gyroOffsetKey: String? = null

    /** The offset hardly changes between two films, so the last one is a far better start than none. */
    private fun startGyroOffset(id: String, factory: Boolean) {
        val key = id + if (factory) "_factory" else "_raw"
        if (gyroOffsetKey == key && headOrientation.gyroBias.known) return
        gyroOffsetKey = null // nothing to save until the offset below is in
        val saved = prefs.getString(key, null)?.split(',')?.mapNotNull { it.toFloatOrNull() }
        if (saved?.size == 3) headOrientation.gyroBias.start(saved[0], saved[1], saved[2])
        // The factory calibration leaves a few hundredths of a degree a second.
        else if (factory) headOrientation.gyroBias.start(0f, 0f, 0f)
        else headOrientation.gyroBias.reset()
        gyroOffsetKey = key
    }

    private fun saveGyroOffset() {
        val key = gyroOffsetKey ?: return
        val bias = headOrientation.gyroBias
        if (bias.known) prefs.edit { putString(key, "${bias.x},${bias.y},${bias.z}") }
    }

    private fun stopImuTelemetry() {
        val r = imuReader ?: return
        imuReader = null
        saveGyroOffset()
        // Right away, so a start still queued or calibrating gives up instead of holding the worker.
        r.requestStop()
        usbWorker?.execute { try { r.stop() } catch (_: Throwable) {} }
    }

    /**
     * Current head orientation as [yawDeg, pitchDeg, rollDeg], or null when no IMU telemetry is
     * flowing (not XREAL / not started / no samples yet). World-anchored visuals (the screensaver
     * platform) draw only when this is non-null.
     */
    /**
     * Counts IMU stream starts. Each start resets the head orientation to zero, so a reader that
     * stored an angle as its reference must take a new one when this changes.
     */
    @Volatile var imuSession: Int = 0
        private set

    fun headOrientationDegrees(): FloatArray? {
        if (imuReader == null || !headOrientation.hasSamples()) return null
        return floatArrayOf(headOrientation.yawDeg, headOrientation.pitchDeg, headOrientation.rollDeg)
    }

    /** How rough the ride is, 0 (still) to 1 (thrown about) — see HeadOrientationTracker.shakeLevel. */
    fun rideRoughness(): Float = headOrientation.shakeLevel

    /** Latest raw IMU sample [gx,gy,gz, ax,ay,az, tempRaw] for the debug HUD, or null. Allocates
     *  only when polled (~20 Hz), not per IMU packet. */
    fun latestImuDebug(): FloatArray? =
        // A stream that stopped mid-turn would otherwise repeat that turn's gesture for ever.
        if (imuReader != null && imuHasSample && System.nanoTime() - imuSampleAtNs < IMU_STALE_NS)
            floatArrayOf(imuGx, imuGy, imuGz, imuAx, imuAy, imuAz, imuTemp)
        else null

    /** The lean by the gyro and by gravity, see [HeadOrientationTracker]; null while no fresh readings arrive. */
    fun leanDegrees(): FloatArray? =
        if (latestImuDebug() != null && headOrientation.hasSamples())
            floatArrayOf(headOrientation.leanByGyroDeg, headOrientation.leanByGravityDeg)
        else null

    // Who currently wants the IMU. The head-gesture menu and the player's world-fixed screen both
    // use it and switch it independently; without this the menu going away (which happens exactly
    // when a film starts) would switch the stream off under the player.
    private val imuOwners = HashSet<String>()

    /**
     * Stream the IMU only while somebody actually needs it, to save power. [owner] names the
     * caller; the stream runs while at least one owner wants it. The wish is remembered, so
     * glasses that finish connecting later start streaming on their own (see [openDevice]).
     */
    fun setImuStreaming(enable: Boolean, owner: String = "menu") {
        val (changed, wanted) = synchronized(imuOwners) {
            val c = if (enable) imuOwners.add(owner) else imuOwners.remove(owner)
            c to imuOwners.isNotEmpty()
        }
        // Only a change is worth a line: callers that depend on the stream re-assert it.
        if (changed) Log.i(TAG, "IMU ${if (enable) "wanted" else "released"} by $owner; streaming=$wanted")
        if (wanted) startImuTelemetry() else stopImuTelemetry()
    }

    /** The interfaces that may take XREAL's commands. The Air 2 Ultra has them on 0, the others on 4 or 6. */
    private fun mcuInterfaces(dev: UsbDevice): List<Int> =
        if (dev.matchedDevice()?.model == AIR_2_ULTRA) listOf(0) else listOf(4, GlassesProtocol.MCU_INTERFACE_ID)

    private fun sendMcuCommand(msgId: Int, data: ByteArray): Boolean {
        val conn = connection ?: return false
        val dev = device ?: return false

        // Packet layout: head(1) + checksum(4) + length(2) + timestamp(8) + msgid(2) + reserved(5) + data(<=42)
        val packet = ByteArray(GlassesProtocol.MCU_PACKET_SIZE)
        packet[0] = GlassesProtocol.MCU_PACKET_HEAD
        val dataLen = minOf(data.size, 42)
        val packetLen = 17 + dataLen
        packet[5] = (packetLen and 0xFF).toByte()
        packet[6] = ((packetLen shr 8) and 0xFF).toByte()
        // timestamp 7..14 left zero
        packet[15] = (msgId and 0xFF).toByte()
        packet[16] = ((msgId shr 8) and 0xFF).toByte()
        data.copyInto(packet, 22, 0, dataLen)

        val checksum = GlassesProtocol.calculateCrc32(packet.copyOfRange(5, 5 + packetLen))
        packet[1] = (checksum and 0xFF).toByte()
        packet[2] = ((checksum shr 8) and 0xFF).toByte()
        packet[3] = ((checksum shr 16) and 0xFF).toByte()
        packet[4] = ((checksum shr 24) and 0xFF).toByte()

        // Pick the first interrupt OUT endpoint on the candidate MCU interfaces.
        for (i in 0 until dev.interfaceCount) {
            if (i !in mcuInterfaces(dev)) continue
            val intf = dev.getInterface(i)
            for (j in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(j)
                if (ep.direction == UsbConstants.USB_DIR_OUT &&
                    ep.type == UsbConstants.USB_ENDPOINT_XFER_INT) {
                    // try/catch: this now runs on background threads that can race a USB detach —
                    // some OEM stacks throw (rather than return -1) on a connection closed mid-call,
                    // and an uncaught throw on a bare Thread takes down the whole process.
                    val sent = try {
                        conn.bulkTransfer(ep, packet, GlassesProtocol.MCU_PACKET_SIZE, 1000)
                    } catch (t: Throwable) {
                        Log.w(TAG, "MCU command send threw: ${t.message}"); -1
                    }
                    if (sent == GlassesProtocol.MCU_PACKET_SIZE) {
                        Log.i(TAG, "MCU command 0x${msgId.toString(16)} sent via interface $i")
                        return true
                    } else {
                        Log.w(TAG, "MCU command short send: $sent bytes")
                    }
                }
            }
        }
        Log.w(TAG, "No suitable MCU OUT endpoint found")
        return false
    }

    /**
     * RayNeo Air HID display-mode toggle — verified models only (double-gated by [rayneoToggleCapable]
     * so the frame can only ever reach a known RayNeo VID/PID, never another device).
     *
     * Sends one 64-byte HID output report — magic 0x66, command (0x06 = 3D SBS on / 0x07 = 2D),
     * value 0, zero-padded, NO checksum — first as a HID SET_REPORT class request (bmRequestType
     * 0x21, bRequest 0x09, wValue 0x0200 = Output report id 0), then, if that's refused, as an
     * interrupt/bulk OUT write on the HID interface's OUT endpoint. Everything is wrapped so a
     * misbehaving or unexpected device can only ever make this return false, never throw/crash.
     * Protocol: verncat/RayNeo-Air-3S-Pro-OpenVR (MIT), cross-checked against RayNeo's FXR headers.
     */
    private fun sendRayneoDisplayMode(on: Boolean): Boolean =
        sendRayneoCommand(if (on) GlassesProtocol.RAYNEO_CMD_DISPLAY_3D else GlassesProtocol.RAYNEO_CMD_DISPLAY_2D)

    /**
     * The interface that takes the commands. The GT line has it as number 5 beside others, or alone
     * as number 0, so the number is only the first choice.
     */
    private fun rayneoInterface(dev: UsbDevice): UsbInterface? {
        val hid = (0 until dev.interfaceCount).map { dev.getInterface(it) }
            .filter { it.interfaceClass == UsbConstants.USB_CLASS_HID }
        val wanted = currentMatched()?.hidInterface
        return hid.firstOrNull { it.id == wanted } ?: hid.firstOrNull()
    }

    private fun sendRayneoCommand(command: Byte): Boolean {
        if (!rayneoToggleCapable()) return false
        val conn = connection ?: return false
        val dev = device ?: return false
        return try {
            val frame = ByteArray(GlassesProtocol.RAYNEO_FRAME_SIZE)
            frame[0] = GlassesProtocol.RAYNEO_SEND_MAGIC
            frame[1] = command
            // frame[2] (value) and the remaining 61 bytes stay 0.
            val hid = rayneoInterface(dev)
            if (hid == null) {
                Log.w(TAG, "RayNeo: no HID interface to send a command to")
                return false
            }
            // 1) HID SET_REPORT (Output report, id 0) on the HID interface.
            val rc = conn.controlTransfer(0x21, 0x09, 0x0200, hid.id, frame, frame.size, 500)
            if (rc == frame.size) {
                Log.i(TAG, "RayNeo command $command via SET_REPORT (iface ${hid.id})")
                return true
            }
            // 2) Fallback: interrupt/bulk OUT on the HID interface's OUT endpoint.
            for (j in 0 until hid.endpointCount) {
                val ep = hid.getEndpoint(j)
                if (ep.direction == UsbConstants.USB_DIR_OUT) {
                    val sent = conn.bulkTransfer(ep, frame, frame.size, 500)
                    if (sent == frame.size) {
                        Log.i(TAG, "RayNeo command $command via OUT endpoint")
                        return true
                    }
                }
            }
            Log.w(TAG, "RayNeo command $command: SET_REPORT rc=$rc and no OUT endpoint accepted it")
            false
        } catch (t: Throwable) {
            Log.w(TAG, "RayNeo command $command threw — ignored", t)
            false
        }
    }

    /**
     * Rokid 2D/3D switch — a plain EP0 vendor control transfer (Recipient=Device), Rokid's own
     * documented command (see [GlassesProtocol]'s Rokid section for the three independent
     * sources), not a per-model guess like RayNeo's — so unlike [sendRayneoDisplayMode] this is
     * safe to send to every matched Rokid PID, no interface claim needed at all.
     */
    private fun sendRokidDisplayMode(on: Boolean): Boolean {
        val conn = connection ?: return false
        val mode = if (on) GlassesProtocol.ROKID_MODE_3D_SBS_1080P60 else GlassesProtocol.ROKID_MODE_2D_1080P60
        return try {
            val sent = conn.controlTransfer(
                GlassesProtocol.ROKID_REQTYPE_SET, GlassesProtocol.ROKID_REQUEST_SET_MODE,
                mode, GlassesProtocol.ROKID_WINDEX, byteArrayOf(0), 1, 250
            )
            if (sent == 1) {
                Log.i(TAG, "Rokid display mode set to $mode (${if (on) "3D" else "2D"})")
                true
            } else {
                Log.w(TAG, "Rokid display mode set failed: rc=$sent")
                false
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Rokid display toggle threw — ignored", t)
            false
        }
    }

    /** Rokid GET-mode vendor request. Returns the raw Rokid mode integer (0/1/3/4/5, see
     *  [GlassesProtocol]'s ROKID_MODE_* consts), or null if the device didn't answer. */
    private fun queryRokidDisplayModeBlocking(conn: UsbDeviceConnection): Int? {
        val buf = ByteArray(GlassesProtocol.ROKID_REPLY_SIZE)
        val read = try {
            conn.controlTransfer(
                GlassesProtocol.ROKID_REQTYPE_GET, GlassesProtocol.ROKID_REQUEST_GET_MODE,
                0, GlassesProtocol.ROKID_WINDEX, buf, buf.size, 250
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Rokid mode query threw: ${t.message}"); -1
        }
        if (read <= 1) return null
        val mode = buf[1].toInt() and 0xFF
        Log.i(TAG, "Rokid disp-mode reply: mode=$mode")
        return mode
    }

    private fun notifyState() {
        listener?.onChanged(currentState(), lastReportedMode)
        playbackListener?.onChanged(currentState(), lastReportedMode)
    }

    private fun UsbDevice.isSupportedGlasses(): Boolean = matchedDevice() != null

    private fun UsbDevice.matchedDevice(): SupportedDevice? =
        SUPPORTED_DEVICES.firstOrNull { it.vid == vendorId && it.pid == productId }

    private fun Intent.usbDevice(): UsbDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        else
            @Suppress("DEPRECATION") getParcelableExtra(UsbManager.EXTRA_DEVICE)

    // [rayneoToggle] = we have a verified per-model USB HID command to flip this RayNeo's 2D/3D
    // (see [sendRayneoDisplayMode]). Only models we've actually confirmed get it; every other RayNeo
    // stays passive (detect + hint, user uses the temple-button combo) so we never poke an unverified
    // device with a command that might mean something else on its firmware.
    private data class SupportedDevice(
        val vid: Int,
        val pid: Int,
        val brand: Brand,
        val model: String,
        val rayneoToggle: Boolean = false,
        // USB interface that takes the toggle command, when the model needs one in particular
        // (the RayNeo GT does: interface 5). Null = the first HID interface.
        val hidInterface: Int? = null,
        // XREAL glasses that take commands over their USB network link, see [XrealOneController].
        val oneSeries: Boolean = false,
        // The protocol of these VITURE glasses; null for a model that is known to speak neither.
        val viture: VitureProtocol.Generation? = null,
        // Detected, but never opened: no USB permission prompt, no HID claim, no MCU command. The
        // user switches 2D/3D with the glasses' own button. Used for xbx a01 / a01+ (issue #15):
        // their MCU is HID interface 0 (we send on 6 or 4), the set-mode command 0x08 takes a 4-byte
        // value with other mode numbers (0x12 2D, 0x13 half-width SBS; full-width SBS unknown), and
        // after detection was added the sound left the glasses on an a01+. Sources: the protocol
        // notes of jayrinaldime/xbx-driver-macos and ermay12/xrdesk (NOTES-xreal.md).
        val selfManaged: Boolean = false,
    ) {
        /** Detected only: no permission is asked for and nothing is sent. */
        val neverOpened: Boolean get() = selfManaged || (brand == Brand.VITURE && viture == null)
    }

    companion object {
        private const val TAG = "GlassesController"
        private const val PREFS = "glasses_prefs"
        private const val IMU_STALE_NS = 500_000_000L
        private const val KEY_DISPLAY_MODE = "display_mode"
        private const val KEY_GYRO_OFFSET = "gyro_offset_"
        // Small delay after enumeration before pushing the saved mode — gives the MCU time to
        // come up so the command isn't dropped on the floor right after attach.
        private const val MODE_PUSH_DELAY_MS = 700L
        private const val REPORTS_READ_MS = 200
        private const val REPORTS_STOP_MS = 1_000L
        // Short: this blocks a background thread and the caller (menu/UI open) is waiting on it.
        private const val MCU_READ_TIMEOUT_MS = 300
        private const val MCU_MAX_REPLIES = 8
        private const val RAYNEO_MAX_REPLIES = 64
        private const val VITURE_MAX_REPLIES = 64
        private const val VITURE_WRITE_TIMEOUT_MS = 500
        private const val AIR_2_ULTRA = "Air 2 Ultra"
        // Rokid raw mode integers that mean "some SBS/3D variant" — used by queryActualModeBlocking
        // to collapse Rokid's richer mode space into the shared binary MCU_DISPLAY_MODE_* currency.
        private val ROKID_SBS_MODES = setOf(
            GlassesProtocol.ROKID_MODE_3D_SBS_1080P60,
            GlassesProtocol.ROKID_MODE_3D_SBS_1200P90,
            GlassesProtocol.ROKID_MODE_3D_SBS_1200P60,
        )

        /**
         * Static "are any supported XR glasses plugged in?" USB scan — needs NO controller instance,
         * so PlayerActivity can use it even when reached directly via a shared link (before the main
         * screen created its controller). Used to decide whether to offer Lazy 3D.
         */
        fun anyAttached(context: Context): Boolean = attachedGlasses(context) != null

        /** Known glasses are plugged in and the user has let the app talk to them already. */
        fun anyPermitted(context: Context): Boolean = try {
            attachedGlasses(context)?.let {
                (context.getSystemService(Context.USB_SERVICE) as UsbManager).hasPermission(it)
            } == true
        } catch (_: Throwable) { false }

        private fun attachedGlasses(context: Context): UsbDevice? = try {
            val usb = context.getSystemService(Context.USB_SERVICE) as UsbManager
            usb.deviceList.values.firstOrNull { d ->
                SUPPORTED_DEVICES.any { it.vid == d.vendorId && it.pid == d.productId }
            }
        } catch (_: Throwable) { null }

        /**
         * True for a model that is detected but never opened or sent anything (see
         * [SupportedDevice.selfManaged]). Other controllers that talk to glasses check it too.
         */
        fun isSelfManagedModel(brand: Brand, model: String): Boolean =
            SUPPORTED_DEVICES.any { it.brand == brand && it.model == model && it.selfManaged }

        /**
         * "XREAL xbx a01+" when self-managed glasses are plugged in right now, else null. Needs no
         * controller instance, like [anyAttached].
         */
        fun attachedSelfManagedLabel(context: Context): String? = try {
            val usb = context.getSystemService(Context.USB_SERVICE) as UsbManager
            usb.deviceList.values.firstNotNullOfOrNull { d ->
                SUPPORTED_DEVICES.firstOrNull { it.vid == d.vendorId && it.pid == d.productId && it.selfManaged }
            }?.let { "${it.brand.name} ${it.model}" }
        } catch (_: Throwable) { null }

        /**
         * Models of the known glasses plugged in right now, keyed by brand. Empty when the USB
         * identity is not readable or no known pair is attached; an unknown pair (a plain DisplayPort
         * dongle, newer hardware) does not show up here.
         */
        fun attachedModels(context: Context): Map<Brand, String> = try {
            val usb = context.getSystemService(Context.USB_SERVICE) as UsbManager
            usb.deviceList.values.mapNotNull { d ->
                SUPPORTED_DEVICES.firstOrNull { it.vid == d.vendorId && it.pid == d.productId }
            }.associate { it.brand to it.model }
        } catch (_: Throwable) { emptyMap() }

        /** "XREAL Air 2 Pro 3318:0432" for each known pair plugged in now, for diagnostics. */
        fun attachedDescriptions(context: Context): List<String> = try {
            val usb = context.getSystemService(Context.USB_SERVICE) as UsbManager
            usb.deviceList.values.mapNotNull { d ->
                SUPPORTED_DEVICES.firstOrNull { it.vid == d.vendorId && it.pid == d.productId }?.let {
                    "${it.brand.name} ${it.model} %04x:%04x".format(d.vendorId, d.productId)
                }
            }.distinct()
        } catch (_: Throwable) { emptyList() }

        /** The makes this build can work with, for the user to read. */
        fun supportedBrands(): String = SUPPORTED_DEVICES.map { it.brand }.distinct()
            .joinToString {
                when (it) {
                    Brand.XREAL -> "XREAL"
                    Brand.VITURE -> "VITURE"
                    Brand.ROKID -> "Rokid"
                    Brand.RAYNEO -> "RayNeo"
                }
            }

        // VID/PID list mirrored from wheaney/XRLinuxDriver (covers every model that ships at the time
        // of writing). Brand identification is exposed via [currentBrand]; remote 2D/3D switching is
        // implemented for XREAL (HID MCU, or the network link of the One series) and VITURE (HID).
        private val SUPPORTED_DEVICES = listOf(
            // XREAL Air series (open MCU protocol, fully supported here)
            SupportedDevice(0x3318, 0x0424, Brand.XREAL, "Air"),
            SupportedDevice(0x3318, 0x0428, Brand.XREAL, "Air 2"),
            SupportedDevice(0x3318, 0x0432, Brand.XREAL, "Air 2 Pro"),
            SupportedDevice(0x3318, 0x0426, Brand.XREAL, AIR_2_ULTRA),
            SupportedDevice(0x3318, 0x0435, Brand.XREAL, "One Pro", oneSeries = true),
            SupportedDevice(0x3318, 0x0436, Brand.XREAL, "One Pro", oneSeries = true),
            SupportedDevice(0x3318, 0x0437, Brand.XREAL, "One", oneSeries = true),
            SupportedDevice(0x3318, 0x0438, Brand.XREAL, "One", oneSeries = true),
            SupportedDevice(0x3318, 0x043e, Brand.XREAL, "One S", oneSeries = true),
            SupportedDevice(0x3318, 0x043d, Brand.XREAL, "One S", oneSeries = true),
            SupportedDevice(0x3318, 0x0443, Brand.XREAL, "1 Pro+", oneSeries = true),
            SupportedDevice(0x3318, 0x0444, Brand.XREAL, "1 Pro+", oneSeries = true),
            SupportedDevice(0x3318, 0x0439, Brand.XREAL, "Aura", oneSeries = true),
            SupportedDevice(0x3318, 0x043a, Brand.XREAL, "Aura", oneSeries = true),
            // xbx a01 / a01+: detected only, never opened (see SupportedDevice.selfManaged).
            SupportedDevice(0x3318, 0x0440, Brand.XREAL, "xbx a01", selfManaged = true),
            SupportedDevice(0x3318, 0x0442, Brand.XREAL, "xbx a01+", selfManaged = true),

            // VITURE — 2D/3D switching over HID, see VitureProtocol. The Luma Ultra speaks neither
            // protocol (its owners report no answer), so it is detected only.
            SupportedDevice(0x35ca, 0x1011, Brand.VITURE, "One", viture = VitureProtocol.Generation.FIRST),
            SupportedDevice(0x35ca, 0x1013, Brand.VITURE, "One", viture = VitureProtocol.Generation.FIRST),
            SupportedDevice(0x35ca, 0x1017, Brand.VITURE, "One", viture = VitureProtocol.Generation.FIRST),
            SupportedDevice(0x35ca, 0x1015, Brand.VITURE, "One Lite", viture = VitureProtocol.Generation.FIRST),
            SupportedDevice(0x35ca, 0x101b, Brand.VITURE, "One Lite", viture = VitureProtocol.Generation.FIRST),
            SupportedDevice(0x35ca, 0x1019, Brand.VITURE, "Pro", viture = VitureProtocol.Generation.FIRST),
            SupportedDevice(0x35ca, 0x101d, Brand.VITURE, "Pro", viture = VitureProtocol.Generation.FIRST),
            SupportedDevice(0x35ca, 0x1131, Brand.VITURE, "Luma", viture = VitureProtocol.Generation.FIRST),
            SupportedDevice(0x35ca, 0x1121, Brand.VITURE, "Luma Pro", viture = VitureProtocol.Generation.FIRST),
            SupportedDevice(0x35ca, 0x1141, Brand.VITURE, "Luma Pro", viture = VitureProtocol.Generation.FIRST),
            SupportedDevice(0x35ca, 0x1101, Brand.VITURE, "Luma Ultra"),
            SupportedDevice(0x35ca, 0x1104, Brand.VITURE, "Luma Ultra"),
            SupportedDevice(0x35ca, 0x1151, Brand.VITURE, "Luma Cyber", viture = VitureProtocol.Generation.FIRST),
            SupportedDevice(0x35ca, 0x1201, Brand.VITURE, "Beast", viture = VitureProtocol.Generation.SECOND),
            SupportedDevice(0x35ca, 0x1211, Brand.VITURE, "Beast", viture = VitureProtocol.Generation.SECOND),
            SupportedDevice(0x35ca, 0x1301, Brand.VITURE, "Pro 2", viture = VitureProtocol.Generation.SECOND),

            // TCL / RayNeo Air series — USB-C DisplayPort glasses that self-manage 2D/3D via a
            // physical temple-button combo (Volume + Brightness together). No vendor Android SDK
            // exists for them, so there's no .so and no Play 16 KB concern. The Air 3s Pro additionally
            // accepts a reverse-engineered HID display-mode toggle (verncat/RayNeo-Air-3S-Pro-OpenVR,
            // MIT) which we drive from [sendRayneoDisplayMode] — flagged per-PID so it's the ONLY
            // RayNeo we ever send that command to. Other RayNeo PIDs stay passive (detect + hint).
            // The Air 4 Pro shares this VID/PID with the Air 3s Pro (verncat's device table), so the
            // two cannot be told apart here; the name says both.
            SupportedDevice(0x1bbb, 0xaf50, Brand.RAYNEO, "Air 3s Pro / Air 4 Pro", rayneoToggle = true),
            // RayNeo GT and GT Max share this id: same command as the Air line, sent on interface 5
            // where there is one (verncat PR #3, tested by its author on GT hardware: 2D/3D ACKs;
            // YifePlayte/RayNeo-Control drives a GT Max with it).
            SupportedDevice(0x3941, 0xaf50, Brand.RAYNEO, "GT / GT Max", rayneoToggle = true, hidInterface = 5),

            // Rokid — 2D/3D switching via a plain USB vendor control-transfer command (Rokid's own
            // documented request scheme, mirrored via badicsalex/ar-drivers-rs +
            // wheaney/XRLinuxDriver's bundled Rokid SDK header — NOT a guess like RayNeo's, so
            // every matched PID gets it here, see sendRokidDisplayMode). Air and Max share PID
            // 0x162F (indistinguishable by VID/PID alone — ar-drivers-rs issue #3 — model string
            // names both); 0x162B-E are other PIDs Rokid's own SDK header lists for the same
            // family. Max 2 / Max Pro PIDs are from that same header but unconfirmed against real
            // hardware — flagged in the model string.
            SupportedDevice(0x04d2, 0x162b, Brand.ROKID, "Air/Max"),
            SupportedDevice(0x04d2, 0x162c, Brand.ROKID, "Air/Max"),
            SupportedDevice(0x04d2, 0x162d, Brand.ROKID, "Air/Max"),
            SupportedDevice(0x04d2, 0x162e, Brand.ROKID, "Air/Max"),
            SupportedDevice(0x04d2, 0x162f, Brand.ROKID, "Air/Max"),
            SupportedDevice(0x04d2, 0x2002, Brand.ROKID, "Max 2 (unverified)"),
            SupportedDevice(0x04d2, 0x2180, Brand.ROKID, "Max Pro (unverified)"),
        )
    }
}
