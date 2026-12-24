package com.teleteh.xplayer2.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.teleteh.xplayer2.data.network.PcHeadPose
import com.teleteh.xplayer2.data.network.PcInputEvent
import com.teleteh.xplayer2.data.network.PcVideoFrame
import java.time.Instant

/**
 * Trial build only, never for main. Made-up head poses in place of the sensor's, started by
 * `adb shell am broadcast -a com.teleteh.xplayer2.TRIAL_HEAD --es turns "yaw,pitch,ms;..."`: each part
 * turns to those degrees (right and up are positive) in that time; the same degrees again are a rest.
 * Also logs when the first pose, the first press and each turn were sent, and the pictures after them.
 */
internal object TrialProbe {
    private const val TAG = "XPTRIAL"
    private const val WATCH_MS = 1_500L

    private class Turn(val yaw: Float, val pitch: Float, val ms: Long)

    private class Script(val origin: Int, val turns: List<Turn>, val startMs: Long) {
        var at = -1
    }

    @Volatile private var script: Script? = null
    private var scripts = 0
    private var registered = false
    private var realSeen = false

    fun register(context: Context) {
        if (registered) return
        registered = true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val turns = intent.getStringExtra("turns").orEmpty().split(';').mapNotNull { part ->
                    val (yaw, pitch, ms) = part.split(',').takeIf { it.size == 3 } ?: return@mapNotNull null
                    Turn(yaw.trim().toFloat(), pitch.trim().toFloat(), ms.trim().toLong().coerceAtLeast(1))
                }
                script = Script(0x7000 + scripts++, turns, SystemClock.uptimeMillis())
                log("MADE-UP head script, ${turns.size} parts")
            }
        }
        // Only the shell holds DUMP.
        ContextCompat.registerReceiver(
            context.applicationContext, receiver, IntentFilter("com.teleteh.xplayer2.TRIAL_HEAD"),
            android.Manifest.permission.DUMP, null, ContextCompat.RECEIVER_EXPORTED
        )
    }

    /** The made-up pose while a script runs, else the sensor's. The link's writer thread. */
    fun pose(real: () -> PcHeadPose?): PcHeadPose? {
        val now = script ?: return real()?.also {
            if (!realSeen) {
                realSeen = true
                watch("REAL sensor, first head pose $it")
            }
        }
        val passed = SystemClock.uptimeMillis() - now.startMs
        var begin = 0L
        var yaw = 0f
        var pitch = 0f
        for ((i, turn) in now.turns.withIndex()) {
            if (passed < begin + turn.ms) {
                if (now.at != i) {
                    now.at = i
                    watch("MADE-UP head ${way(turn.yaw - yaw, turn.pitch - pitch)}, $yaw,$pitch to ${turn.yaw},${turn.pitch} in ${turn.ms} ms")
                }
                val part = (passed - begin).toFloat() / turn.ms
                return made(now, yaw + (turn.yaw - yaw) * part, pitch + (turn.pitch - pitch) * part)
            }
            begin += turn.ms
            yaw = turn.yaw
            pitch = turn.pitch
        }
        script = null
        log("MADE-UP head script ended")
        return made(now, yaw, pitch)
    }

    // The tracker's signs: left and down are positive.
    private fun made(script: Script, yaw: Float, pitch: Float) =
        PcHeadPose.of(script.origin, System.nanoTime(), -yaw, -pitch, 0f)

    private fun way(yaw: Float, pitch: Float): String = listOfNotNull(
        "RIGHT".takeIf { yaw > 0 }, "LEFT".takeIf { yaw < 0 }, "UP".takeIf { pitch > 0 }, "DOWN".takeIf { pitch < 0 }
    ).joinToString("+").ifEmpty { "REST" }

    private var held = false

    /** Controller events as they go out. The link's writer thread. */
    fun pads(batch: List<PcInputEvent>) {
        for (event in batch) if (event is PcInputEvent.Pad) {
            val pressed = !event.state.atRest
            if (pressed != held) watch("PAD ${if (pressed) "pressed" else "released"} $event")
            held = pressed
        }
    }

    private val lock = Any()
    private var watchFrom = 0L
    private val pictures = StringBuilder()

    /** Logs [what] with the time, and the size of each picture that arrives in the next moment. */
    private fun watch(what: String) {
        flush()
        log(what)
        synchronized(lock) { watchFrom = SystemClock.uptimeMillis() }
    }

    /** A still picture is a small one, so the first big one after a turn is its first effect. */
    fun picture(frame: PcVideoFrame) {
        val done = synchronized(lock) {
            if (watchFrom == 0L) return
            val passed = SystemClock.uptimeMillis() - watchFrom
            if (passed <= WATCH_MS) pictures.append(" +").append(passed).append(':').append(frame.payload.size)
            passed > WATCH_MS
        }
        if (done) flush()
    }

    private fun flush() {
        val line = synchronized(lock) {
            watchFrom = 0L
            pictures.toString().also { pictures.clear() }
        }
        if (line.isNotEmpty()) line.chunked(3_000).forEach { log("pictures ms:bytes$it") }
    }

    // A warning, because the release build drops the lower ones.
    private fun log(what: String) {
        Log.w(TAG, "${Instant.now()} $what")
    }
}
