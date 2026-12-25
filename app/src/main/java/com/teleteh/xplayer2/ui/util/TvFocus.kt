package com.teleteh.xplayer2.ui.util

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import androidx.core.content.ContextCompat
import androidx.core.view.doOnNextLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.button.MaterialButton
import com.teleteh.xplayer2.R

/**
 * Helpers to make D-pad / TV navigation usable and visible. The platform's default focus
 * highlight is too subtle (and custom menu items built from plain TextViews aren't even
 * focusable), so on a TV/box without a touchscreen the selection looks frozen.
 */
object TvFocus {

    /** A TV or a box driven by remote/D-pad rather than touch. */
    fun isTelevision(context: android.content.Context): Boolean {
        val ui = context.getSystemService(android.content.Context.UI_MODE_SERVICE) as? android.app.UiModeManager
        return ui?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION ||
            !hasTouchscreen(context)
    }

    /** A screen of the device's own to touch. */
    fun hasTouchscreen(context: android.content.Context): Boolean = hasTouchscreen(
        context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN),
        InputDevice.getDeviceIds().map { InputDevice.getDevice(it)?.sources ?: 0 }
    )

    /**
     * The XREAL Beam declares a touch screen and has none: no input device of it is one. The
     * configuration is not asked, since for a window on a plugged-in monitor it can say "no touch"
     * on any phone.
     */
    internal fun hasTouchscreen(declared: Boolean, sources: List<Int>): Boolean =
        declared && sources.any { it and InputDevice.SOURCE_TOUCHSCREEN == InputDevice.SOURCE_TOUCHSCREEN }

    /** Return null for normal spatial navigation, including between rows of the same list. */
    internal fun upTarget(page: View, focused: View, activeTab: View): View? {
        if (focused.id in intArrayOf(R.id.etUrl, R.id.btnOpenUrl, R.id.btnOpenRemote) &&
            page.findViewById<View>(focused.id) === focused
        ) return activeTab

        // Files has its button under the rows.
        val files = page.findViewById<RecyclerView>(R.id.rvFiles)
        if (page.findViewById<View>(R.id.btnOpenFile) === focused) return lastRow(files) ?: activeTab

        val pcs = page.findViewById<RecyclerView>(R.id.rvPairedPcs)
        // "Add computer" is a button of its own only while there is no list.
        if (pcs != null && page.findViewById<View>(R.id.btnFindPc) === focused) return activeTab

        // Network has the URL field above its rows. Let Android reach it before the strip.
        val list = pcs ?: files ?: page.findViewById<RecyclerView>(R.id.rvRecent) ?: return null
        val row = list.findContainingItemView(focused) ?: return null
        val position = list.getChildAdapterPosition(row)
        // In a grid the whole first row leads up to the tabs, not only its first card.
        val grid = list.layoutManager as? GridLayoutManager
        val firstRow = if (grid != null && position >= 0) {
            grid.spanSizeLookup.getSpanGroupIndex(position, grid.spanCount) == 0
        } else {
            position == 0
        }
        return activeTab.takeIf { firstRow }
    }

    /** The last row on the screen of a list that has rows. */
    private fun lastRow(list: RecyclerView?): View? {
        if (list == null || !list.isShown || (list.adapter?.itemCount ?: 0) == 0) return null
        val layout = list.layoutManager as? LinearLayoutManager ?: return null
        return layout.findViewByPosition(layout.findLastVisibleItemPosition())
    }

    /** Draw a bright focus ring (foreground) over a control so D-pad selection is obvious. */
    fun ring(v: View) {
        val shape = if (isRound(v)) R.drawable.pill_focus_ring else R.drawable.tv_focus_ring
        v.foreground = ContextCompat.getDrawable(v.context, shape)
    }

    /**
     * The ring follows the button: an icon button is a circle, and a button with rounded ends is a
     * pill. A layout can say so itself with the "pill" tag.
     */
    private fun isRound(v: View): Boolean {
        if (v is ImageButton || v.tag == TAG_PILL) return true
        return v is MaterialButton && v.cornerRadius >= PILL_RADIUS_DP * v.resources.displayMetrics.density
    }

    /** From this corner radius on, a button of the usual height has round ends. */
    private const val PILL_RADIUS_DP = 20

    /**
     * The same mark for the buttons of a stock alert dialog: there a foreground is set but never
     * drawn. The button's own stroke is, and it follows the button's shape.
     */
    fun outline(button: MaterialButton) {
        val color = ContextCompat.getColor(button.context, R.color.focus_ring)
        button.strokeWidth = (3 * button.resources.displayMetrics.density).toInt()
        button.strokeColor = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
            intArrayOf(color, Color.TRANSPARENT),
        )
    }

    /**
     * [ring] for a list row. A row takes the focus on a tap too, so on a phone the ring would stay
     * on the last row tapped: there it is up only while keys or a game controller are used.
     */
    fun ringForKeys(v: View) {
        if (isTelevision(v.context)) return ring(v)
        val own = v.foreground
        fun show(touch: Boolean) {
            if (touch) v.foreground = own else ring(v)
        }
        val mode = ViewTreeObserver.OnTouchModeChangeListener { show(it) }
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                show(view.isInTouchMode)
                view.viewTreeObserver.addOnTouchModeChangeListener(mode)
            }

            override fun onViewDetachedFromWindow(view: View) {
                view.viewTreeObserver.removeOnTouchModeChangeListener(mode)
            }
        })
    }

    /**
     * Android does not look again at what a view shows when keys take over from a finger, or a
     * finger from keys. For a view whose drawables ask whether there is one. Once is enough.
     */
    fun followTouchMode(v: View) {
        if (v.getTag(R.id.tag_follows_touch) != null) return
        v.setTag(R.id.tag_follows_touch, true)
        val mode = ViewTreeObserver.OnTouchModeChangeListener {
            // The state itself is the same as before, and a drawable does not look at the same one twice.
            v.background?.state = intArrayOf()
            v.foreground?.state = intArrayOf()
            v.refreshDrawableState()
        }
        val attached = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = view.viewTreeObserver.addOnTouchModeChangeListener(mode)
            override fun onViewDetachedFromWindow(view: View) =
                view.viewTreeObserver.removeOnTouchModeChangeListener(mode)
        }
        v.addOnAttachStateChangeListener(attached)
        if (v.isAttachedToWindow) attached.onViewAttachedToWindow(v)
    }

    /** Right leads from a row to its delete button, when it has one, and Left back to the row. */
    fun linkDeleteButton(row: View, button: View) {
        ringForKeys(button)
        row.setOnKeyListener { _, keyCode, event ->
            event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT &&
                button.visibility == View.VISIBLE && button.requestFocus()
        }
        button.setOnKeyListener { _, keyCode, event ->
            event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT && row.requestFocus()
        }
    }

    /** Rings on the buttons of a whole screen, for keys and game controllers, and usable text fields. */
    fun prepareScreen(root: View) {
        applyToButtons(root)
        prepareFields(root)
    }

    /** [prepareField] for every text field under [root]. */
    fun prepareFields(root: View) {
        if (root is EditText) prepareField(root)
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) prepareFields(root.getChildAt(i))
        }
    }

    /**
     * A one-line field on a wide screen. The keyboard must not replace the page with a white sheet
     * that does not say which field it is. And the arrows must lead out of the field: a TextView
     * keeps them for itself when they come from a keyboard, and many box remotes are one.
     */
    fun prepareField(field: EditText) {
        field.imeOptions = field.imeOptions or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        field.setOnKeyListener { v, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN || !event.hasNoModifiers()) return@setOnKeyListener false
            val direction = leaveDirection(
                keyCode, field.selectionStart, field.selectionEnd, field.text?.length ?: 0
            ) ?: return@setOnKeyListener false
            val next = v.focusSearch(direction)
            next != null && next !== v && next.requestFocus(direction)
        }
    }

    /** Where an arrow key leads from a one-line field, or null while it still moves the cursor. */
    internal fun leaveDirection(keyCode: Int, start: Int, end: Int, length: Int): Int? = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
        KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT.takeIf { start == end && end <= 0 }
        KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT.takeIf { start == end && end >= length }
        else -> null
    }

    /** On a TV an empty list is not a stop: the focus would sit on it and be seen nowhere. */
    fun skipWhenEmpty(list: RecyclerView, empty: Boolean) {
        if (isTelevision(list.context) && !list.isFocused) list.isFocusable = !empty
    }

    /** A layout's tag for a button whose focus ring is a pill, as the button is. */
    private const val TAG_PILL = "pill"

    /** Recursively apply [ring] to every Button / ImageButton under [root]. */
    fun applyToButtons(root: View) {
        // A FloatingActionButton is an ImageButton; a tagged view may be neither.
        if (root is Button || root is ImageButton || root.tag == TAG_PILL) {
            // One that keeps the focus after a tap must not keep the ring.
            if (root.isFocusableInTouchMode) ringForKeys(root) else ring(root)
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) applyToButtons(root.getChildAt(i))
        }
    }

    /**
     * The pager keeps its neighbour pages attached beside the visible one, and an arrow key found
     * the buttons there: the focus left the screen. Only the page [current] may take it.
     */
    fun keepOnPage(pager: ViewPager2, current: Int = pager.currentItem) {
        val pages = pager.getChildAt(0) as? RecyclerView ?: return
        if (pages.hasPendingAdapterUpdates()) {
            // A page has come or gone: until the layout no page knows its number.
            pages.doOnNextLayout { keepOnPage(pager) }
            return
        }
        for (i in 0 until pages.childCount) {
            val page = pages.getChildAt(i) as? ViewGroup ?: continue
            page.descendantFocusability = if (pages.getChildAdapterPosition(page) == current) {
                ViewGroup.FOCUS_BEFORE_DESCENDANTS
            } else {
                ViewGroup.FOCUS_BLOCK_DESCENDANTS
            }
        }
    }

    /** Make a custom menu item (e.g. a TextView) reachable by D-pad and show focus on it. */
    fun makeFocusableItem(v: View) {
        v.isFocusable = true
        v.isFocusableInTouchMode = false
        ring(v)
    }
}
