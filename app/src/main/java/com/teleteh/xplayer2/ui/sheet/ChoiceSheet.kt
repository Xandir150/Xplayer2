package com.teleteh.xplayer2.ui.sheet

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.doOnPreDraw
import androidx.core.widget.TextViewCompat
import com.google.android.material.button.MaterialButton
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.player.RemoteStyling
import com.teleteh.xplayer2.ui.fold.RemoteActionRow
import com.teleteh.xplayer2.ui.util.TvFocus

/**
 * Choices and settings on a bottom sheet, for the phone screen and the D-pad. A screen that shows
 * the two eyes side by side keeps [com.teleteh.xplayer2.ui.Sbs3dDialog]: a sheet is a window of
 * its own and would stretch across both eyes.
 *
 * Add the rows, then [show]. [cancel] and a picked row slide the sheet away; [dismiss] from
 * outside removes it at once, as for any dialog.
 */
class ChoiceSheet(private val host: Context, private val title: CharSequence?) :
    Dialog(host, R.style.ThemeOverlay_XPlayer_Sheet) {

    private val density = host.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).toInt()

    private var rows = column()
    /** What stands last in the rows: the space above the next one depends on it. */
    private var above = Above.NOTHING

    private enum class Above { NOTHING, BREAK, CAPTION, ROW, CONTROL }
    /** What the rows say, to tell a change from a repeat. */
    private val signature = StringBuilder()
    private var idleMs = 0L
    private var idleLeaves: () -> Boolean = { false }
    private val idle = Runnable { onIdle() }

    private fun column() = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    private val frame = SheetFrame(host)
    private var scroll: ScrollView? = null
    /** The tag of the control last used: a rebuild keeps it where it is on the screen. */
    private var used: Any? = null
    private var initialFocus: View? = null
    private var checkedRow: View? = null
    private var leaving = false
    /** Whether the sheet has text fields, and so must stay above the keyboard. */
    private var typing = false
    private var picking = false

    private var build: (ChoiceSheet.() -> Unit)? = null

    /** Content that follows what it changes: [refresh] builds it again with the focus kept. */
    fun content(build: ChoiceSheet.() -> Unit) = apply {
        this.build = build
        build()
    }

    fun refresh() {
        val build = build ?: return
        if (leaving) return
        val shown = rows
        val before = signature.toString()
        val focused = shown.findFocus()?.tag
        val spoken = accessibilityFocused(shown)?.tag
        val oldInitial = initialFocus
        val oldChecked = checkedRow
        val scroll = scroll
        // Before a layout there is no place to keep; the rebuild that waits for it has it.
        val top = if (shown.isLayoutRequested) null else topOfUsed()
        val height = scroll?.height ?: 0
        val content = shown.height
        val scrolled = scroll?.scrollY ?: 0
        signature.clear()
        initialFocus = null
        checkedRow = null
        rows = column()
        above = Above.NOTHING
        build()
        val rebuilt = rows
        rows = shown
        // A player reports often. Rows that say the same stay, with their presses and focus.
        if (signature.toString() == before) {
            initialFocus = oldInitial
            checkedRow = oldChecked
            return
        }
        shown.removeAllViews()
        while (rebuilt.childCount > 0) {
            val child = rebuilt.getChildAt(0)
            rebuilt.removeViewAt(0)
            shown.addView(child)
        }
        if (scroll != null && top != null) {
            val cut = content > height
            shown.setPadding(0, 0, 0, 0)
            shown.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    shown.viewTreeObserver.removeOnPreDrawListener(this)
                    val now = topOfUsed() ?: return true
                    val target = keptScroll(scrolled, now - top, scroll.height - height, cut)
                    scroll.scrollTo(0, target.coerceAtLeast(0))
                    if (target >= 0) return true
                    // Rows went from above the control and there is nothing to scroll back over.
                    shown.setPadding(0, -target, 0, 0)
                    // Not drawn without the room: the control would be seen to jump and come back.
                    return false
                }
            })
        }
        if (focused != null) shown.findViewWithTag<View>(focused)?.requestFocus()
        if (spoken != null) shown.findViewWithTag<View>(spoken)?.performAccessibilityAction(
            android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null
        )
    }

    private fun topOfUsed(): Int? {
        val view = used?.let { rows.findViewWithTag<View>(it) } ?: return null
        val bounds = android.graphics.Rect()
        rows.offsetDescendantRectToMyCoords(view, bounds)
        return bounds.top
    }

    private fun accessibilityFocused(view: View): View? {
        if (view.isAccessibilityFocused) return view
        if (view !is ViewGroup) return null
        for (i in 0 until view.childCount) accessibilityFocused(view.getChildAt(i))?.let { return it }
        return null
    }

    /**
     * Leave after [ms] without a touch or a key, when [leaves] agrees. The screen under a sheet
     * gets neither, so it cannot go dark by itself.
     */
    fun leaveWhenIdle(ms: Long, leaves: () -> Boolean) = apply {
        idleMs = ms
        idleLeaves = leaves
    }

    private fun restartIdle() {
        val decor = window?.decorView ?: return
        decor.removeCallbacks(idle)
        if (idleMs > 0) decor.postDelayed(idle, idleMs)
    }

    private fun onIdle() {
        // A screen reader explores without touches that reach here.
        val reading = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            ?.isTouchExplorationEnabled == true
        if (!reading && idleLeaves()) cancel() else restartIdle()
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        restartIdle()
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        restartIdle()
        return super.dispatchKeyEvent(event)
    }

    override fun onStop() {
        window?.decorView?.removeCallbacks(idle)
        super.onStop()
    }

    /**
     * The one place that spaces a sheet. Controls stand [CONTROL_GAP] apart, rows of one list
     * [ROW_GAP], and groups are parted by [addGroup].
     */
    private fun put(view: View, kind: Above, params: LinearLayout.LayoutParams = wide()) {
        params.topMargin = when {
            above == Above.NOTHING || above == Above.BREAK || above == Above.CAPTION -> 0
            above == Above.ROW && kind == Above.ROW -> dp(ROW_GAP)
            else -> dp(CONTROL_GAP)
        }
        rows.addView(view, params)
        above = kind
    }

    private fun wide() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    /** Parts what follows from what is above it: space and a hairline. */
    fun addGroup() = apply {
        if (above == Above.NOTHING || above == Above.BREAK) return@apply
        signature.append("group\n")
        val line = View(context).apply {
            setBackgroundColor(ContextCompat.getColor(context, R.color.rc_outline))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        rows.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            setMargins(dp(TEXT_INSET), dp(GROUP_GAP), dp(TEXT_INSET), dp(GROUP_GAP))
        })
        above = Above.BREAK
    }

    /** A group with a small caption over it. */
    fun addSection(text: CharSequence) = apply {
        addGroup()
        signature.append("section|$text\n")
        put(caption(text).apply {
            setPadding(dp(TEXT_INSET), 0, dp(TEXT_INSET), dp(CONTROL_GAP))
            ViewCompat.setAccessibilityHeading(this, true)
        }, Above.CAPTION)
    }

    /** A line that only says something. */
    fun addNote(text: CharSequence) = apply {
        signature.append("note|$text\n")
        put(caption(text).apply {
            textSize = 15f
            setPadding(dp(TEXT_INSET), dp(CONTROL_GAP), dp(TEXT_INSET), dp(GROUP_GAP))
        }, Above.CAPTION)
    }

    private fun caption(text: CharSequence) = TextView(context).apply {
        this.text = text
        textSize = 13f
        setTextColor(ContextCompat.getColor(context, R.color.rc_secondary))
    }

    /** A few short values side by side, one of them in force. The sheet stays. */
    fun addOptions(labels: List<CharSequence>, checked: Int, onPick: (Int) -> Unit) = apply {
        signature.append("options|${labels.joinToString("|")}|$checked\n")
        val line = RemoteActionRow(context, null).apply { gap = dp(CONTROL_GAP) }
        labels.forEachIndexed { i, label ->
            val button = LayoutInflater.from(context)
                .inflate(R.layout.view_sheet_option, line, false) as MaterialButton
            button.text = label
            button.tag = "option:$label"
            button.isCheckable = true
            button.isChecked = i == checked
            RemoteStyling.applyToggleStyle(button, i == checked)
            button.foreground = ContextCompat.getDrawable(context, R.drawable.tv_focus_ring)
            button.setOnClickListener {
                if (leaving) return@setOnClickListener
                // The click has toggled it; what is in force decides, not the finger.
                button.isChecked = i == checked
                used = button.tag
                onPick(i)
                refresh()
            }
            if (i == checked) checkedRow = checkedRow ?: button
            if (initialFocus == null) initialFocus = button
            line.addView(button)
        }
        put(line, Above.CONTROL)
    }

    /** A value between a less and a more button. The sheet stays. */
    fun addStepper(
        value: CharSequence, less: CharSequence, more: CharSequence,
        canLess: Boolean, canMore: Boolean, onStep: (Int) -> Unit
    ) = apply {
        signature.append("stepper|$value|$canLess|$canMore\n")
        val line = LayoutInflater.from(context).inflate(R.layout.view_sheet_stepper, rows, false)
        line.findViewById<TextView>(R.id.tvStepValue).text = value
        for ((id, step) in listOf(R.id.btnStepLess to -1, R.id.btnStepMore to 1)) {
            val button = line.findViewById<MaterialButton>(id)
            val enabled = if (step < 0) canLess else canMore
            button.contentDescription = if (step < 0) less else more
            button.tag = "step:${button.contentDescription}"
            // Stays focusable at the end of the range, so the D-pad is not thrown elsewhere.
            button.alpha = if (enabled) 1f else 0.4f
            button.foreground = ContextCompat.getDrawable(context, R.drawable.tv_focus_ring)
            button.setOnClickListener {
                if (leaving || !enabled) return@setOnClickListener
                used = button.tag
                onStep(step)
                refresh()
            }
            if (initialFocus == null) initialFocus = button
        }
        put(line, Above.CONTROL)
    }

    /** An on/off row. The sheet stays. [key] keeps the focus on a row whose label changes. */
    fun addToggle(
        label: CharSequence, checked: Boolean, key: String = "$label", icon: Int = 0, onToggle: () -> Unit
    ) = apply {
        signature.append("toggle|$label|$checked\n")
        val row = row(label, icon)
        row.tag = "toggle:$key"
        if (checked) mark(row)
        describe(row, android.widget.Switch::class.java.name, checked)
        row.setOnClickListener {
            if (leaving) return@setOnClickListener
            used = row.tag
            onToggle()
            refresh()
        }
    }

    private fun describe(row: View, className: String, checked: Boolean) {
        ViewCompat.setAccessibilityDelegate(row, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = className
                info.isCheckable = true
                info.isChecked = checked
            }
        })
    }

    /** A row that is picked once: it runs [onPick] and the sheet leaves. */
    fun addChoice(label: CharSequence, checked: Boolean, onPick: () -> Unit) = apply {
        signature.append("choice|$label|$checked\n")
        val row = row(label)
        if (checked) {
            checkedRow = checkedRow ?: row
            mark(row)
        }
        describe(row, android.widget.RadioButton::class.java.name, checked)
        row.setOnClickListener {
            if (leaving) return@setOnClickListener
            // A listener written for an AlertDialog calls dismiss(); the sheet leaves by itself.
            picking = true
            try {
                onPick()
            } finally {
                picking = false
            }
            leave { super.dismiss() }
        }
    }

    /** A row that changes a value in place: the sheet stays and the row takes the new text. */
    fun addAction(label: CharSequence, icon: Int = 0, onClick: () -> CharSequence) = apply {
        signature.append("action|$label\n")
        val row = row(label, icon)
        row.setOnClickListener { row.text = onClick() }
    }

    /** A view of the caller's own with text fields; the D-pad starts on [start]. */
    fun addForm(form: View, start: View?) = apply {
        signature.append("form\n")
        typing = true
        if (initialFocus == null) initialFocus = start
        put(form, Above.CONTROL)
    }

    private fun row(label: CharSequence, icon: Int = 0) = TextView(context).apply {
        text = label
        tag = "row:$label"
        textSize = 15f
        setTextColor(ContextCompat.getColor(context, R.color.rc_on_surface))
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(52)
        setPadding(dp(TEXT_INSET), dp(10), dp(TEXT_INSET), dp(10))
        compoundDrawablePadding = dp(12)
        if (icon != 0) {
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            TextViewCompat.setCompoundDrawableTintList(this, ColorStateList.valueOf(currentTextColor))
        }
        setBackgroundResource(R.drawable.sheet_row_background)
        TvFocus.makeFocusableItem(this)
        isClickable = true
        if (initialFocus == null) initialFocus = this
        put(this, Above.ROW)
    }

    private fun mark(row: TextView) {
        // Not "selected": the focus ring draws itself over a selected view, and the row in
        // force would look like a second D-pad focus.
        row.isActivated = true
        row.setTextColor(ContextCompat.getColor(context, R.color.brand_accent))
        row.setTypeface(row.typeface, Typeface.BOLD)
        val icon = row.compoundDrawablesRelative[0]
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(
            icon, null, ContextCompat.getDrawable(context, R.drawable.ic_check_24), null
        )
        // One tint for both marks: the accent, which the check is drawn in anyway.
        if (icon != null) {
            TextViewCompat.setCompoundDrawableTintList(row, ColorStateList.valueOf(row.currentTextColor))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.sheet_background)
            isClickable = true
            isFocusable = false
        }
        // Also the way out for TalkBack and switch access. Not a D-pad stop: Back does that.
        val handle = FrameLayout(context).apply {
            contentDescription = context.getString(R.string.common_cancel)
            addView(
                View(context).apply {
                    background = GradientDrawable().apply {
                        setColor(ContextCompat.getColor(context, R.color.rc_sheet_handle))
                        cornerRadius = dp(2).toFloat()
                    }
                },
                FrameLayout.LayoutParams(dp(36), dp(4), Gravity.CENTER)
            )
            setOnClickListener { cancel() }
            isFocusable = false
        }
        panel.addView(handle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(32)))
        title?.let { text ->
            panel.addView(TextView(context).apply {
                this.text = text
                textSize = 17f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.rc_on_surface))
                setPadding(dp(TEXT_INSET + GUTTER), 0, dp(TEXT_INSET + GUTTER), dp(GROUP_GAP))
                ViewCompat.setAccessibilityHeading(this, true)
            })
            ViewCompat.setAccessibilityPaneTitle(panel, text)
            setTitle(text)
        }
        val scroll = ScrollView(context).apply {
            this@ChoiceSheet.scroll = this
            // Stays while there is more than fits: a list cut between two rows looks finished.
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = false
            scrollBarSize = dp(3)
            verticalScrollbarThumbDrawable = GradientDrawable().apply {
                setColor(ContextCompat.getColor(context, R.color.rc_sheet_handle))
                cornerRadius = dp(2).toFloat()
            }
            overScrollMode = View.OVER_SCROLL_NEVER
            // The scrollbar stands in the gutter, clear of the rows and their focus rings.
            scrollBarStyle = View.SCROLLBARS_OUTSIDE_OVERLAY
            setPadding(dp(GUTTER), 0, dp(GUTTER), 0)
            addView(rows)
        }
        panel.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        panel.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        )
        frame.attach(panel, scroll)
        frame.onDismissRequest = { cancel() }
        setContentView(frame, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        window?.let { window ->
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            // Android 10 tells the keyboard's height only to a window that resizes for it.
            @Suppress("DEPRECATION")
            if (typing) window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        ViewCompat.setOnApplyWindowInsetsListener(frame) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val params = panel.layoutParams as FrameLayout.LayoutParams
            params.leftMargin = bars.left
            params.rightMargin = bars.right
            params.topMargin = bars.top + dp(24)
            panel.layoutParams = params
            val keyboard = if (typing) insets.getInsets(WindowInsetsCompat.Type.ime()).bottom else 0
            panel.setPadding(dp(GUTTER), 0, dp(GUTTER), maxOf(bars.bottom, keyboard) + dp(BOTTOM_ROOM) + frame.overshoot)
            insets
        }
        frame.doOnPreDraw { frame.enter() }
    }

    override fun show() {
        // A film hides the system bars, and a new window would bring them back over it.
        val hidden = hostHiddenBars()
        val immersive = hidden != 0
        if (immersive) window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        super.show()
        if (immersive) window?.let { window ->
            WindowCompat.getInsetsController(window, window.decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(hidden)
            }
            window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        }
        restartIdle()
        // The D-pad starts on what is in force now.
        (checkedRow ?: initialFocus)?.let { row -> row.post { row.requestFocus() } }
    }

    private fun hostHiddenBars(): Int {
        var current: Context? = host
        while (current != null && current !is Activity) current = (current as? ContextWrapper)?.baseContext
        val decor = (current as? Activity)?.window?.decorView ?: return 0
        val insets = ViewCompat.getRootWindowInsets(decor) ?: return 0
        var hidden = 0
        for (type in intArrayOf(WindowInsetsCompat.Type.statusBars(), WindowInsetsCompat.Type.navigationBars())) {
            if (!insets.isVisible(type)) hidden = hidden or type
        }
        return hidden
    }

    /** Back, a tap outside, a swipe down. */
    override fun cancel() {
        if (leaving) return
        leave { super.cancel() }
    }

    override fun dismiss() {
        if (!picking) super.dismiss()
    }

    private fun leave(end: () -> Unit) {
        leaving = true
        if (!isShowing) {
            end()
            return
        }
        frame.exit { if (isShowing) end() }
    }

    internal companion object {
        /**
         * The scroll that leaves a control at the same place on the screen after a rebuild. The
         * sheet stands on the bottom edge, so a list that [grew] has moved its top edge. A list
         * that was [cut] keeps its height, and a negative result is room it needs above its rows.
         *
         * @param moved how far down the control went in the rows
         */
        fun keptScroll(scrolled: Int, moved: Int, grew: Int, cut: Boolean): Int =
            if (cut) scrolled + moved else (scrolled + moved - grew).coerceAtLeast(0)

        /** The panel and the list each keep this much free at the sides. */
        const val GUTTER = 6
        /** Text of rows, captions and the title starts this far inside a row. */
        const val TEXT_INSET = 14
        const val ROW_GAP = 4
        const val CONTROL_GAP = 8
        const val GROUP_GAP = 12
        /** Under the last row, above the system bar. */
        const val BOTTOM_ROOM = 20
    }
}
