package com.teleteh.xplayer2.ui.glasses

import com.teleteh.xplayer2.ui.util.AppNotice
import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.recyclerview.widget.RecyclerView
import com.teleteh.xplayer2.MainActivity
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.glasses.GlassesController
import com.teleteh.xplayer2.player.GlassesStage
import com.teleteh.xplayer2.player.HeadLean
import com.teleteh.xplayer2.player.MenuMirrorPresentation
import com.teleteh.xplayer2.player.MenuMirrorPresentation.Hint
import com.teleteh.xplayer2.player.MenuMirrorPresentation.Row
import com.teleteh.xplayer2.ui.Sbs3dDialog
import com.teleteh.xplayer2.ui.util.DisplayUtils
import java.lang.ref.WeakReference
import kotlin.math.abs

/**
 * What a screen of the library shows in the glasses, and the head that controls it.
 *
 * In 3D mode their panel is one 32:9 screen with a half for each eye. Without a picture of ours
 * Android copies the phone's screen to it, which is then cut in half between the eyes. So every screen the user
 * browses on has one of these: [attach] in onCreate is all it takes. While the screen is on the
 * phone, its list is shown in the glasses by a [MenuMirrorPresentation]. The phone stays the single
 * source of truth.
 */
class HeadMenu private constructor(
    private val activity: AppCompatActivity,
    private val glasses: GlassesController,
    private val page: Page,
) : DefaultLifecycleObserver {

    /** What the menu is about: the screen on the phone. */
    interface Page {
        val title: CharSequence

        /** Said instead of the menu while the glasses send no head readings. */
        val waitText: Int get() = R.string.head_menu_wait

        /** Whether turning the head leads anywhere, see [turn]. */
        val turns: Boolean get() = false

        /** The part of the screen that has the choices, without its toolbar; null while there is none. */
        fun content(): View?

        /** Leaves out what makes sense only on the phone: a text field, a link to a browser. */
        fun offers(control: View): Boolean = true

        fun row(control: View): Row = Row(labelOf(control))

        /** All rows and the selected one, where the menu shows more than the phone has on its screen. */
        fun rows(): Pair<List<Row>, Int>? = null

        /** Said over the rows: why there are none, or what is going on. */
        fun note(): CharSequence? = null

        /** The control to start on. The first row of a list by default, else the first control. */
        fun start(controls: List<View>): View? =
            controls.firstOrNull { it.parent is RecyclerView } ?: controls.firstOrNull()

        /** [control] is about to take the phone's focus as the head's choice. */
        fun beforeFocus(control: View) = Unit

        fun turn(delta: Int) = Unit
    }

    // Per instance: while the activity is recreated, the old one stops after the new one has started.
    private val imuOwner = "menu@${System.identityHashCode(this)}"
    private val displayManager = activity.getSystemService(DisplayManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val root: View get() = activity.findViewById(android.R.id.content)

    private var menu: MenuMirrorPresentation? = null
    private var retries = 0
    private val recheck = Runnable { reconcile() }
    private val panelReleased: () -> Unit = { scheduleRecheck() }

    // The dialog over the screen: it takes the head, as it takes the touches.
    private var dialog: Sbs3dDialog.Shown? = null
    private var dialogChoice = 0

    // Head-as-D-pad from RAW gyro rates (deg/s): drift-free, and the high thresholds ignore small
    // moves. A real nod is "tilt + return" (you can't hold the head tilted), so the RETURN spike
    // (opposite direction, right after a step) is suppressed for RETURN_NS, and only the intended
    // direction steps. Same-direction repeats are allowed after MIN_GAP_NS. Pitch (gx): down is +,
    // yaw (gz): left is +.
    private var pitchDir = 0
    private var pitchFireNs = 0L
    private var yawDir = 0
    private var yawFireNs = 0L
    private var contentIn = CONTENT_TICKS
    /** The row the head has selected where the phone gives rows no focus (after a touch it does not). */
    private var headRow: WeakReference<View>? = null
    private var imuAskIn = IMU_ASK_TICKS
    private var imuAskEvery = IMU_ASK_TICKS

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = reconcile()
        override fun onDisplayRemoved(displayId: Int) = reconcile()
        override fun onDisplayChanged(displayId: Int) {
            reconcile()
            // Our listener may run before the presentation's own, which cancels it when the panel
            // changed shape. Look again once that has happened.
            scheduleRecheck()
        }
    }
    private val focusListener = ViewTreeObserver.OnGlobalFocusChangeListener { _, _ -> push() }

    override fun onStart(owner: LifecycleOwner) {
        glasses.register()
        displayManager?.registerDisplayListener(displayListener, null)
        root.viewTreeObserver.addOnGlobalFocusChangeListener(focusListener)
        takePanel()
    }

    // Not only in onStart: a screen that closed at once has taken the panel without stopping us.
    override fun onResume(owner: LifecycleOwner) = takePanel()

    override fun onStop(owner: LifecycleOwner) {
        // A newer screen may have started already, and then all of this is its own.
        if (GlassesStage.onPanelReleased === panelReleased) GlassesStage.onPanelReleased = null
        handler.removeCallbacks(recheck)
        displayManager?.unregisterDisplayListener(displayListener)
        root.viewTreeObserver.removeOnGlobalFocusChangeListener(focusListener)
        // Give the external display back: the player will put the film on it, or it returns to
        // mirroring once nothing owns it.
        dismiss()
        if (inFront === this) inFront = null
        glasses.unregister()
    }

    private fun takePanel() {
        val before = inFront
        inFront = this
        retries = 0
        GlassesStage.onPanelReleased = panelReleased
        reconcile()
        // Only now: a panel left empty for a moment shows the cut copy of the phone.
        if (before !== this) before?.dismiss()
    }

    /** Late enough for a player that only swaps its presentation to have the new one up. */
    private fun scheduleRecheck() {
        handler.removeCallbacks(recheck)
        handler.postDelayed(recheck, RECHECK_MS)
    }

    /**
     * Put the menu up on the external display if there is one, the 3D panel first, or take it
     * down if the display went away. Idempotent: safe to call on every display event.
     */
    private fun reconcile() {
        if (inFront !== this) { dismiss(); return }
        val ext = DisplayUtils.findUltraWideExternalDisplay(activity)
        // A film that is just ending or a desktop still has the panel; onPanelReleased follows.
        if (ext == null || GlassesStage.panelInUse) { dismiss(); return }
        // `isShowing`: the system cancels a presentation whose display went away or changed shape, and
        // the display can come back under the same id.
        val now = menu
        if (now?.isShowing == true && now.display?.displayId == ext.displayId) {
            refresh()
            return
        }
        dismiss()
        var fresh: MenuMirrorPresentation? = null
        try {
            fresh = MenuMirrorPresentation(activity, ext, page.turns) { glasses.latestImuDebug() }
            fresh.show()
            menu = fresh
            retries = 0
            refresh()
            startHead()
        } catch (t: Throwable) {
            Log.w(TAG, "Menu presentation failed: ${t.message}")
            fresh?.release()
            dismiss()
            // Android 17 allows one presentation per display, and the one before may still be going.
            if (retries++ < MAX_RETRIES) scheduleRecheck()
        }
    }

    private fun dismiss() {
        stopHead()
        try { menu?.dismiss() } catch (_: Throwable) {}
        menu = null
    }

    /** The page on the phone is another one now, or may be. */
    fun refresh() {
        push()
        focusStart()
    }

    /** Reflect the phone's list and focused row onto the glasses (no-op if the menu is not shown). */
    fun push() {
        val menu = menu ?: return
        val dialog = dialog
        menu.setWaitText(if (needsPhone() || !resumed) R.string.head_menu_phone else page.waitText)
        if (dialog != null) {
            menu.render(dialog.title?.toString() ?: page.title.toString(),
                dialog.choices.map { Row(it.label.toString()) }, dialogChoice, dialog.message?.toString())
            return
        }
        val (rows, selected) = page.rows() ?: controls().let { items ->
            items.map(page::row) to items.indexOf(selectedControl(items))
        }
        if (System.nanoTime() - toldNs > TOLD_NS) told = null
        menu.render(page.title.toString(), rows, selected, told ?: page.note()?.toString())
    }

    private val resumed get() = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    /**
     * What goes on is done with the hands: text is typed, or a dialog has a form or a code to compare.
     * The head looks down at the phone then, and must not press, cancel or move anything.
     */
    private fun needsPhone(): Boolean = dialog?.choices?.isEmpty()
        ?: (ViewCompat.getRootWindowInsets(root)?.isVisible(WindowInsetsCompat.Type.ime()) == true)

    /** Lights up the hint of [hint], as for a gesture that was understood. */
    fun flash(hint: Hint, label: String) {
        menu?.showGesture(hint, label)
    }

    // --- The choices on the phone's screen ---

    private fun controls(): List<View> = page.content()?.let(::collectControls)?.filter(page::offers).orEmpty()

    /** What the menu shows as selected: the focused control, else the head's own choice. */
    private fun selectedControl(items: List<View>): View? =
        items.firstOrNull { it.isFocused } ?: headRow?.get()?.takeIf { it in items } ?: page.start(items)

    /** The selected one of the rows in [list], for a page that makes the rows itself. */
    fun selectedIn(list: ViewGroup): View? = selectedControl(collectControls(list))

    /**
     * Whether the user is already on a control of the page. Display events come at any moment (a
     * phone changes its refresh rate when the keyboard opens), and moving the focus then took it out
     * of the link field: the typed text went nowhere.
     */
    private fun pageHasFocusedControl(): Boolean {
        // The list itself can hold the focus; that is not a row to start from.
        val focused = page.content()?.findFocus() ?: return false
        return focused !is RecyclerView && focused.isShown
    }

    /** Focus the first row on the phone when entering a section, so that the head has a place to start. */
    private fun focusStart() {
        if (menu == null || pageHasFocusedControl()) return
        root.post {
            if (menu == null || pageHasFocusedControl()) return@post
            // Not a text field: the keyboard would open.
            page.start(controls())?.takeIf { it !is EditText }?.let { page.beforeFocus(it); it.requestFocus() }
        }
    }

    /**
     * One row up or down in the order the menu shows them. Not a focus search: after a touch it
     * passes over everything that takes no focus then, and the menu shows those rows too.
     */
    private fun step(direction: Int) {
        val step = if (direction == View.FOCUS_DOWN) 1 else -1
        var items = controls()
        val from = selectedControl(items) ?: return
        var next = items.getOrNull(items.indexOf(from) + step)
        val list = from.parent as? RecyclerView
        if (list != null && next?.parent !== list && list.canScrollVertically(step)) {
            // The rows beyond the edge of a list do not exist until it is scrolled.
            list.scrollBy(0, step * from.height)
            items = controls()
            val at = items.indexOf(from)
            next = if (at < 0) null else items.getOrNull(at + step)
        }
        if (next == null) return
        headRow = WeakReference(next)
        next.requestRectangleOnScreen(Rect(0, 0, next.width, next.height), true)
        page.beforeFocus(next)
        // A row that takes no focus must not leave it on the one we came from.
        if (!next.requestFocus(direction) && pageHasFocusedControl()) activity.currentFocus?.clearFocus()
        push()
    }

    // --- The head ---

    private val tick = object : Runnable {
        override fun run() {
            val menu = menu ?: return
            handler.postDelayed(this, TICK_MS)
            // "Still wanted", every 2 s: the stream can die on its own (a mode switch re-enumerates
            // the glasses), and only a new request starts it again. Free while it runs. Glasses that
            // never send anything are asked less and less often: each try is a sweep of USB commands.
            if (--imuAskIn <= 0) {
                imuAskEvery = if (glasses.latestImuDebug() != null) IMU_ASK_TICKS
                    else (imuAskEvery * 2).coerceAtMost(IMU_ASK_MAX_TICKS)
                imuAskIn = imuAskEvery
                glasses.setImuStreaming(true, imuOwner)
            }
            lookForDialog()
            // A page fills in after it is shown (a scan, a folder, the first layout), and no focus
            // moves when it does. Costs a walk over the page; the menu is drawn only on a change.
            if (--contentIn <= 0) {
                contentIn = CONTENT_TICKS
                push()
            }
            // Behind a window of the system (a permission) the head would press what nobody sees.
            val phone = needsPhone()
            val imu = if (resumed && !phone) glasses.latestImuDebug() else null
            val now = System.nanoTime()
            if (imu != null) {
                if (now - lastImuNs > HEAD_LOST_NS) headLean.reset()
                lastImuNs = now
                menu.setHeadControl(true)
                readHead(menu, imu, now)
            } else {
                // The lean is not reset here: it may have just opened the screen that comes next.
                menu.showHold(null, 0f)
                if (phone || now - lastImuNs > HEAD_LOST_NS) menu.setHeadControl(false)
            }
        }
    }

    private fun lookForDialog() {
        val shown = Sbs3dDialog.shownOver(activity)
        if (shown === dialog) return
        dialog = shown
        dialogChoice = shown?.start ?: 0
        push()
    }

    /** One look at the head, 20 times a second: rates in deg/s, see the thresholds above. */
    private fun readHead(menu: MenuMirrorPresentation, imu: FloatArray, now: Long) {
        val lean = glasses.leanDegrees()
        val held = if (lean != null) headLean.update(lean[0], lean[1], now / 1_000_000L) else { headLean.reset(); null }
        menu.showHold(headLean.side, headLean.progress)
        when (held) {
            HeadLean.Side.RIGHT -> {
                menu.showGesture(Hint.START, "✔")
                press()
                return
            }
            HeadLean.Side.LEFT -> {
                menu.showGesture(Hint.BACK, "↩")
                goBack()
                return
            }
            null -> Unit
        }
        // On the way to a shoulder the head also nods and turns a little.
        if (headLean.busy) return
        val gx = imu[0] // pitch rate
        val gy = imu[1] // roll rate
        val gz = imu[2] // yaw rate
        val pdir = if (gx > NOD_RATE_DPS) 1 else if (gx < -NOD_RATE_DPS) -1 else 0
        if (pdir != 0 && now - pitchFireNs > MIN_GAP_NS && !(pdir == -pitchDir && now - pitchFireNs < RETURN_NS)) {
            nod(pdir)
            menu.showGesture(Hint.SCROLL, if (pdir > 0) "▼" else "▲")
            pitchDir = pdir; pitchFireNs = now
        }
        // Yaw (turn) -> paging, only when yaw dominates roll (a head tilt often adds yaw).
        val ydir = if (abs(gz) <= abs(gy)) 0 else if (gz > TURN_RATE_DPS) 1 else if (gz < -TURN_RATE_DPS) -1 else 0
        if (ydir != 0 && now - yawFireNs > MIN_GAP_NS && !(ydir == -yawDir && now - yawFireNs < RETURN_NS)) {
            if (page.turns && dialog == null) {
                page.turn(if (ydir > 0) -1 else 1) // turn left -> previous tab, right -> next
                menu.showGesture(Hint.TABS, if (ydir > 0) "◀" else "▶")
            }
            yawDir = ydir; yawFireNs = now
        }
    }

    private fun nod(delta: Int) {
        val dialog = dialog ?: return step(if (delta > 0) View.FOCUS_DOWN else View.FOCUS_UP)
        dialogChoice = (dialogChoice + delta).coerceIn(0, (dialog.choices.size - 1).coerceAtLeast(0))
        push()
    }

    private fun press() {
        val dialog = dialog
        if (dialog != null) dialog.choices.getOrNull(dialogChoice)?.press?.invoke()
        // A click made by code does not ask whether the control is switched off just now.
        else selectedControl(controls())?.takeIf { it.isEnabled }?.performClick()
    }

    /** "Back / cancel": of the dialog, else through the standard back dispatcher. */
    private fun goBack() {
        dialog?.dialog?.cancel() ?: activity.onBackPressedDispatcher.onBackPressed()
    }

    private fun startHead() {
        handler.removeCallbacks(tick)
        pitchDir = 0; yawDir = 0; pitchFireNs = 0L; yawFireNs = 0L
        imuAskEvery = IMU_ASK_TICKS
        imuAskIn = IMU_ASK_TICKS
        glasses.setImuStreaming(true, imuOwner)   // the IMU runs only while the menu is shown
        handler.post(tick)
    }

    private fun stopHead() {
        handler.removeCallbacks(tick)
        glasses.setImuStreaming(false, imuOwner)
    }

    companion object {
        private const val TAG = "HeadMenu"
        private const val NOD_RATE_DPS = 50f
        private const val TURN_RATE_DPS = 80f
        /** Debounce: ignore the rest of one spike. */
        private const val MIN_GAP_NS = 250_000_000L
        /** Ignore the opposite "return to neutral" motion. */
        private const val RETURN_NS = 850_000_000L
        private const val TICK_MS = 50L
        /** How often the menu asks for the IMU again, in ticks: 2 s, up to 30 s. */
        private const val IMU_ASK_TICKS = 40
        private const val IMU_ASK_MAX_TICKS = 600
        private const val CONTENT_TICKS = 10
        /** Without readings for this long, the menu stops offering the head as a control. */
        private const val HEAD_LOST_NS = 2_000_000_000L
        /** How long the glasses show a message that the phone shows as a toast. */
        private const val TOLD_NS = 4_000_000_000L
        private const val RECHECK_MS = 500L
        private const val MAX_RETRIES = 6

        /**
         * The lean to a shoulder starts the row or goes back, once it is held. One for all screens:
         * the lean that opened a screen or closed it is still going on when the next one takes over,
         * and a new start would read the way back from it as a lean to the other side.
         */
        private val headLean = HeadLean()
        private var lastImuNs = 0L

        /** The screen that has the panel. While one opens over another, both are started. */
        private var inFront: HeadMenu? = null

        // For all screens too: one may close with the message why.
        private var told: String? = null
        private var toldNs = 0L

        /** A toast, which only the phone shows, and the same in the glasses while a menu is there. */
        fun tell(context: Context, text: CharSequence, length: Int = Toast.LENGTH_SHORT) {
            AppNotice.show(context, text, length)
            told = text.toString()
            toldNs = System.nanoTime()
            inFront?.push()
        }

        fun tell(context: Context, text: Int, length: Int = Toast.LENGTH_SHORT) =
            tell(context, context.getString(text), length)

        fun attach(activity: AppCompatActivity, page: Page): HeadMenu =
            HeadMenu(activity, MainActivity.sharedGlasses(activity), page).also { activity.lifecycle.addObserver(it) }

        /** Leaf focusable controls (buttons, list rows, text fields) under [root], in view-tree order. */
        fun collectControls(root: View): List<View> {
            val out = ArrayList<View>()
            fun walk(v: View) {
                if (!v.isShown) return
                if (v.isFocusable && (v.isClickable || v is EditText)) { out.add(v); return }
                if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(root)
            return out
        }

        /** A human label for a control: its own text, else a child's text, else its description. */
        fun labelOf(v: View): String {
            if (v is TextView) v.text?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
            if (v is TextView) v.hint?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
            if (v is ViewGroup) firstTextIn(v)?.let { return it }
            return v.contentDescription?.toString() ?: ""
        }

        private fun firstTextIn(group: ViewGroup): String? {
            for (i in 0 until group.childCount) {
                val c = group.getChildAt(i)
                if (c is TextView) c.text?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
                if (c is ViewGroup) firstTextIn(c)?.let { return it }
            }
            return null
        }
    }
}
