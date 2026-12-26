package com.teleteh.xplayer2.ui.pclink

import android.content.Context
import android.graphics.Color
import android.hardware.BatteryState
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.lights.Light
import android.hardware.lights.LightState
import android.hardware.lights.LightsManager
import android.hardware.lights.LightsRequest
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import com.teleteh.xplayer2.data.network.PcPadBattery
import com.teleteh.xplayer2.data.network.PcPadKind
import com.teleteh.xplayer2.data.network.PcPadMotion
import com.teleteh.xplayer2.data.network.PcPadMotionMeter
import com.teleteh.xplayer2.data.network.PcPadRest
import com.teleteh.xplayer2.data.network.PcPadTouch
import com.teleteh.xplayer2.data.network.PcPadWish
import com.teleteh.xplayer2.ui.util.GamePad
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * The light, the sensors and the battery of controllers, which Android has from version 12 on. They are
 * spoken to on a thread of their own: a controller on the radio may take its time to answer.
 */
internal class PcPadHardware(
    private val context: Context,
    private val onMotion: (device: Int, PcPadMotion) -> Unit,
    private val onBattery: (device: Int, PcPadBattery) -> Unit
) {
    private var thread: HandlerThread? = null

    @Volatile
    private var handler: Handler? = null

    // On the thread only. What came to nothing is not in there and is tried again.
    private val shown = HashMap<Int, PcPadWish>()
    private val sensors = HashMap<Int, Sensors>()

    /** What the PC wants of each controller that is heard here. The others get their own light back. */
    fun apply(wishes: Map<Int, PcPadWish>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || (handler == null && wishes.isEmpty())) return
        val handler = handler ?: HandlerThread("pc-link-pads").also { it.start(); thread = it }.let { Handler(it.looper) }
            .also { handler = it }
        handler.post {
            val isSame = shown.keys == wishes.keys
            for (device in shown.keys + wishes.keys) shown[device] = follow(device, wishes[device] ?: PcPadWish())
            shown.keys.retainAll(wishes.keys)
            wanted = wishes
            triesLeft = 1
            tryAgain()
            if (isSame) return@post
            handler.removeCallbacks(batteries)
            if (wishes.isNotEmpty()) batteries.run()
        }
    }

    /** After the last [apply]. */
    fun stop() {
        thread?.quitSafely()
        thread = null
        handler = null
    }

    private var wanted: Map<Int, PcPadWish> = emptyMap()
    private var triesLeft = 0
    private var isCalmAwaited = false
    private val retry = Runnable {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            for ((device, wish) in wanted) shown[device] = follow(device, wish)
            tryAgain()
        }
    }

    /** Later, for the sensors that are not heard yet. */
    private fun tryAgain() {
        val handler = handler ?: return
        handler.removeCallbacks(retry)
        val wasCalmAwaited = isCalmAwaited
        isCalmAwaited = false
        if (wanted.all { (device, wish) -> shown[device]?.motionHz == wish.motionHz }) return
        if (wasCalmAwaited) {
            handler.postDelayed(retry, calm.waitMs().coerceAtLeast(1))
        } else if (triesLeft > 0) {
            // Android itself may learn of new sensors a moment after this app.
            triesLeft--
            handler.postDelayed(retry, RETRY_MS)
        }
    }

    private val batteries = object : Runnable {
        override fun run() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
            for (device in shown.keys) battery(device)?.let { onBattery(device, it) }
            handler?.postDelayed(this, BATTERY_MS)
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun follow(device: Int, wish: PcPadWish): PcPadWish {
        val old = shown[device] ?: PcPadWish()
        var light = old.light
        if (wish.light != light && quietly { PcPadLights.show(device, wish.light) } == true) light = wish.light
        if (wish.motionHz != old.motionHz) {
            sensors.remove(device)?.stop()
            if (wish.motionHz > 0) {
                val isCalm = calm.waitMs() == 0L
                if (isCalm) {
                    quietly { Sensors.of(context, device, wish.motionHz, onMotion)?.let { sensors[device] = it } }
                }
                if (device !in sensors && (!isCalm || calm.waitMs() > 0)) isCalmAwaited = true
            }
        }
        return PcPadWish(light, if (device in sensors) wish.motionHz else 0)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun battery(device: Int): PcPadBattery? = quietly {
        val state = parts(device).map { it.batteryState }
            .firstOrNull { it.isPresent && it.capacity in 0f..1f } ?: return@quietly null
        val charging = state.status == BatteryState.STATUS_CHARGING || state.status == BatteryState.STATUS_FULL
        PcPadBattery((state.capacity * 100).roundToInt(), charging)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private class Sensors(
        private val manager: SensorManager,
        hz: Int,
        private val rest: PcPadRest,
        private val save: () -> Unit,
        private val report: (PcPadMotion) -> Unit
    ) : SensorEventListener {
        private val meter = PcPadMotionMeter(hz, rest)

        override fun onSensorChanged(event: SensorEvent) {
            if (event.values.size < 3) return
            val (x, y, z) = event.values.map(Float::toDouble)
            if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
                val unit = PcPadMotion.FORCE_UNIT
                meter.force(x * unit, y * unit, z * unit)
            } else {
                val unit = PcPadMotion.TURN_UNIT
                val wasStill = rest.isStill
                meter.turn(x * unit, y * unit, z * unit, SystemClock.elapsedRealtimeNanos() / 1e9)?.let(report)
                // At both ends of a rest: soon, and with all that a long one has corrected.
                if (rest.isStill != wasStill) save()
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

        fun stop() = manager.unregisterListener(this)

        companion object {
            /** Android asks for a permission to go faster. */
            private const val SAMPLE_US = 5_000

            private const val RESTS = "pad_rests"

            /** What the sensors of each controller say at rest. By what stays the same when it connects again. */
            private val rests = ConcurrentHashMap<String, PcPadRest>()

            /**
             * Only for the controllers whose axes are known: those of Sony have them as the PC wants
             * them, and Android hands them on as they are.
             */
            fun of(context: Context, device: Int, hz: Int, report: (Int, PcPadMotion) -> Unit): Sensors? {
                val parts = parts(device).filter {
                    PcPadKind.of(it.vendorId, it.productId) in setOf("dualshock4", "dualsense")
                }
                for (part in parts) {
                    val manager = part.sensorManager
                    val gyroscope = manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE) ?: continue
                    val accelerometer = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: continue
                    val saved = context.getSharedPreferences(RESTS, Context.MODE_PRIVATE)
                    val key = part.descriptor
                    val rest = rests.getOrPut(key) { PcPadRest(saved.getString(key, null)) }
                    val save = { saved.edit { putString(key, rest.toSave()) } }
                    val sensors = Sensors(manager, hz, rest, save) { report(device, it) }
                    val handler = Handler(Looper.myLooper() ?: return null)
                    val areHeard = listOf(accelerometer, gyroscope).all { sensor ->
                        // Waits for a change that Android is just taking in, see [PcPadCalm].
                        InputDevice.getDevice(device)
                        calm.waitMs() == 0L && manager.registerListener(sensors, sensor, SAMPLE_US, handler)
                    }
                    if (areHeard) return sensors
                    sensors.stop()
                    return null
                }
                return null
            }
        }
    }

    companion object {
        private const val BATTERY_MS = 30_000L
        private const val RETRY_MS = 1_000L

        /** For the whole app, as the locks of Android are. */
        val calm = PcPadCalm(SystemClock::elapsedRealtime)

        /** A controller can go at any moment, and what is asked of it then may throw. */
        private fun <T> quietly(body: () -> T?): T? = try {
            body()
        } catch (_: RuntimeException) {
            null
        }

        fun plays(device: InputDevice): Boolean = GamePad.isPad(device) && GamePad.hasNamedButtons(device)

        /**
         * The controller, and what Android may show as devices of their own: its touchpad and its
         * sensors. With several of a kind the first part belongs to the first, and so on.
         */
        fun parts(pad: Int): List<InputDevice> {
            val all = InputDevice.getDeviceIds().sorted().mapNotNull(InputDevice::getDevice)
            val own = all.firstOrNull { it.id == pad } ?: return emptyList()
            val (pads, others) = all.filter { it.vendorId == own.vendorId && it.productId == own.productId && it.isExternal }
                .partition(::plays)
            val at = pads.indexOfFirst { it.id == pad }
            return listOf(own) + others.groupBy { it.name }.values.mapNotNull { it.getOrNull(at) }
        }

        /**
         * The pointer captured so that a touchpad tells where the fingers are. From Android 17 on it
         * would move a pointer otherwise, as a mouse does.
         */
        fun captureTouchpads(view: View) {
            calm.disturb()
            if (Build.VERSION.SDK_INT >= 37) {
                view.requestPointerCapture(View.POINTER_CAPTURE_MODE_ABSOLUTE)
            } else {
                view.requestPointerCapture()
            }
        }

        /** The pointer captured as a mouse. */
        fun capture(view: View) {
            calm.disturb()
            view.requestPointerCapture()
        }

        /** The pointer is this phone's own again. */
        fun release(view: View) {
            calm.disturb()
            view.releasePointerCapture()
        }

        /** The controller that [device] is, or is a part of. */
        fun padOf(device: InputDevice): Int? = if (plays(device)) device.id else InputDevice.getDeviceIds().toList()
            .mapNotNull(InputDevice::getDevice)
            .filter { it.vendorId == device.vendorId && it.productId == device.productId && plays(it) }
            .firstOrNull { pad -> parts(pad.id).any { it.id == device.id } }?.id
    }
}

/**
 * Whether the input devices have been left alone for a moment. Only then may the sensors of one be
 * asked for: from Android 15 on that takes the lock of the sensors and then the one of the devices,
 * and the news that a device has changed takes them the other way round. If the two meet, every
 * thread that asks for a device waits forever, the main one first. A controller that connects and a
 * pointer that is captured both bring such news.
 */
internal class PcPadCalm(private val nowMs: () -> Long) {
    @Volatile
    private var disturbedAt: Long? = null

    /** A device has changed, or is about to. Any thread. */
    fun disturb() {
        disturbedAt = nowMs()
    }

    /** 0 if it is calm. */
    fun waitMs(): Long = disturbedAt?.let { (it + CALM_MS - nowMs()).coerceIn(0, CALM_MS) } ?: 0

    companion object {
        const val CALM_MS = 700L
    }
}

/** The fingers on the touchpad of one controller, out of the events of a captured pointer. */
internal class PadFingers {
    private val places = arrayOfNulls<Int>(2)

    fun read(event: MotionEvent): PcPadTouch? {
        val device = event.device ?: return null
        val across = device.getMotionRange(MotionEvent.AXIS_X, InputDevice.SOURCE_TOUCHPAD) ?: return null
        val down = device.getMotionRange(MotionEvent.AXIS_Y, InputDevice.SOURCE_TOUCHPAD) ?: return null
        val lifted = when (event.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return none()
            MotionEvent.ACTION_POINTER_UP -> event.getPointerId(event.actionIndex)
            else -> null
        }
        return read(
            (0 until event.pointerCount).filter { event.getPointerId(it) != lifted }.associate {
                event.getPointerId(it) to PcPadTouch.Finger(
                    place(event.getX(it), across.min, across.max), place(event.getY(it), down.min, down.max)
                )
            }
        )
    }

    /** By the id that a finger has while it is down. */
    fun read(fingers: Map<Int, PcPadTouch.Finger>): PcPadTouch {
        for (at in places.indices) if (places[at] !in fingers) places[at] = null
        for (id in fingers.keys) {
            if (id in places) continue
            val free = places.indexOf(null)
            if (free >= 0) places[free] = id
        }
        return PcPadTouch(places[0]?.let(fingers::get), places[1]?.let(fingers::get))
    }

    fun none(): PcPadTouch {
        places.fill(null)
        return PcPadTouch.NONE
    }

    companion object {
        fun place(value: Float, min: Float, max: Float): Int =
            if (max <= min || value.isNaN()) 0 else ((value - min) / (max - min) * 65535).roundToInt().coerceIn(0, 65535)
    }
}

/**
 * The lights that the PC has colored, for the whole app: one screen may take a controller over from
 * another. Android turns a light off when its session is closed, so the own color is asked for instead
 * and the session kept.
 */
@RequiresApi(Build.VERSION_CODES.S)
private object PcPadLights {
    private class Lit(val session: LightsManager.LightsSession, val light: Light, val own: LightState)

    private val lit = HashMap<Int, Lit>()

    /** Null: in the color that it had before. True if that is how it shines now. */
    @Synchronized
    fun show(device: Int, color: Int?): Boolean {
        val there = InputDevice.getDeviceIds().toSet()
        for (gone in lit.keys - there) lit.remove(gone)?.session?.close()
        if (device !in there) return false
        val known = lit[device] ?: if (color == null) return true else open(device) ?: return false
        lit[device] = known
        // What the kernel does not know it reports as off.
        if (color == null && known.own.color and 0xFFFFFF == 0) {
            lit.remove(device)
            known.session.close()
            return true
        }
        val state = if (color == null) known.own else LightState.Builder().setColor(color or Color.BLACK).build()
        known.session.requestLights(LightsRequest.Builder().addLight(known.light, state).build())
        return true
    }

    private fun open(device: Int): Lit? {
        for (part in PcPadHardware.parts(device)) {
            val manager = part.lightsManager
            val light = manager.lights.firstOrNull { it.hasRgbControl() } ?: continue
            return Lit(manager.openSession(), light, manager.getLightState(light))
        }
        return null
    }
}
