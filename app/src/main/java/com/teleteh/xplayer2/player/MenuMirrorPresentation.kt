package com.teleteh.xplayer2.player

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.text.LineBreakConfig
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.children
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.CornerFamily
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.ui.SbsMirrorLayout

/**
 * The menu in the glasses, controlled with the head, shown while the user is in the main section.
 * It renders the phone's current list and highlights the selected row; the phone stays the single
 * source of truth, and [com.teleteh.xplayer2.ui.glasses.HeadMenu] pushes the state via [render].
 *
 * The list, the gestures and the hints are there only while the glasses really send head readings
 * ([setHeadControl]). Without them one line says to choose on the phone: showing nothing would let
 * Android put the phone's own screen here, cut in half between the eyes.
 *
 * Sizes are parts of the panel's height, not dp: glasses report a density of their own invention
 * (0.625 on an Air 2 Pro), which made 22 sp text 14 pixels high.
 *
 * [com.teleteh.xplayer2.ui.SbsMirrorLayout] draws the content once for each eye.
 */
class MenuMirrorPresentation(
    context: Context,
    display: Display,
    /** Whether turning the head changes the page, and is worth a hint. */
    private val turns: Boolean = true,
    /** The latest readings [gx,gy,gz, ax,ay,az, tempRaw], for the temperature, or null. */
    private val imuProvider: (() -> FloatArray?)? = null,
) : Presentation(context, display) {

    /**
     * One menu row: primary [title], optional [subtitle], source [iconRes] and [chip]. [picture] is the
     * one the phone shows for the row, a frame of the video when it is [wide].
     */
    data class Row(
        val title: String,
        val subtitle: String? = null,
        val iconRes: Int? = null,
        val chip: String? = null,
        val picture: Drawable? = null,
        val wide: Boolean = false,
    )

    /** The activity's: the display's own context does not know the language chosen for this app. */
    private val texts = context.resources

    private var titleView: TextView? = null
    private var listView: LinearLayout? = null
    private var scrollView: ScrollView? = null
    private var menuView: View? = null
    private var noteView: TextView? = null
    private var waitView: TextView? = null
    private var selectedView: View? = null
    private var headControl = false
    private var started = false

    // Last state pushed before the views existed; applied once in onCreate.
    private var pending: State? = null
    private var shown: State? = null
    private var waitText = R.string.head_menu_wait

    private data class State(val title: String?, val rows: List<Row>, val selected: Int, val note: String?)

    // --- Status bar (gesture flash + temp/battery) ---
    private var gestureView: TextView? = null
    private var statusView: TextView? = null
    private var shownStatus: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private val statusTick = object : Runnable {
        override fun run() { updateStatus(); handler.postDelayed(this, STATUS_EVERY_MS) }
    }
    private val clearGesture = Runnable { gestureView?.text = "" }

    /** The gestures the hints explain. */
    enum class Hint { START, BACK, SCROLL, TABS }

    // --- The hints answer: the one of a held lean fills up together with the highlighted row, and
    // the one of a gesture that was understood lights up like a pressed button ---
    private var rowFill: ClipDrawable? = null
    private val hintFills = HashMap<Hint, ClipDrawable>()
    private var litHint: Hint? = null
    private val unlight = Runnable { litHint = null; applyHold() }
    private var holdSide: HeadLean.Side? = null
    private var holdProgress = 0f

    // --- The heads in the hints that show the lean: leaned at rest, straight for a moment ---
    private val leaningHeads = ArrayList<Pair<View, Float>>()
    private val showLean = object : Runnable {
        override fun run() {
            for ((head, angle) in leaningHeads) {
                head.animate().rotation(0f).setStartDelay(0).setDuration(LEAN_MS).withEndAction {
                    head.animate().rotation(angle).setStartDelay(LEAN_REST_MS).setDuration(LEAN_MS).start()
                }.start()
            }
            handler.postDelayed(this, LEAN_EVERY_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildContent())
        window?.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window?.attributes = window?.attributes?.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        hideSystemBars()
        applyHeadControl()
        pending?.let { draw(it) }
        pending = null
    }

    override fun onStart() {
        super.onStart()
        started = true
        handler.removeCallbacksAndMessages(null)
        handler.post(statusTick)
        if (headControl) handler.post(showLean)
    }

    override fun onStop() {
        super.onStop()
        release()
    }

    /** Stops everything that repeats. For a presentation that failed to show, which gets no onStop. */
    fun release() {
        started = false
        handler.removeCallbacksAndMessages(null)
        for ((head, _) in leaningHeads) head.animate().cancel()
    }

    /** Whether head readings are arriving, that is, whether there is anything to control this with. */
    fun setHeadControl(on: Boolean) {
        if (on == headControl) return
        headControl = on
        applyHeadControl()
    }

    private fun applyHeadControl() {
        val menu = menuView ?: return
        menu.visibility = if (headControl) View.VISIBLE else View.GONE
        waitView?.visibility = if (headControl) View.GONE else View.VISIBLE
        handler.removeCallbacks(showLean)
        for ((head, angle) in leaningHeads) { head.animate().cancel(); head.rotation = angle }
        if (headControl && started) handler.post(showLean)
    }

    private fun showSelected() {
        val sv = scrollView ?: return
        val list = listView ?: return
        val sel = selectedView ?: return
        val above = sel.top - sv.height / 3
        sv.scrollTo(0, (list.children.firstOrNull { it.top >= above } ?: sel).top)
        // Half a line of text at the upper edge is hard on the eyes. The end of the list may still
        // stop in the middle of a row: such a row is left out, unless only its empty edge is cut.
        for (row in list.children) {
            val cut = row.top + row.paddingTop < sv.scrollY
            row.alpha = if (cut && row !== sel) 0f else 1f
        }
    }

    /** What to say instead of the menu while there are no head readings. */
    fun setWaitText(text: Int) {
        if (text == waitText) return
        waitText = text
        waitView?.text = texts.getString(text)
    }

    /**
     * Push the current list + highlighted index: at any time, and as often as wanted. [note] is said
     * over the rows.
     */
    fun render(title: String?, rows: List<Row>, selectedIndex: Int, note: String? = null) {
        val state = State(title, rows, selectedIndex, note)
        if (listView == null) pending = state else draw(state)
    }

    private fun draw(state: State) {
        val list = listView ?: return
        val before = shown
        if (state == before) return
        shown = state
        titleView?.text = state.title ?: ""
        noteView?.text = state.note
        noteView?.visibility = if (state.note.isNullOrBlank()) View.GONE else View.VISIBLE
        // With nothing under it, it is what the screen is about. A whole instruction has to fit.
        val size = if (state.rows.isEmpty()) 52 else if ((state.note?.length ?: 0) > LONG_NOTE) 30 else 40
        noteView?.setTextSize(TypedValue.COMPLEX_UNIT_PX, u(size).toFloat())
        rowFill = null
        selectedView = null
        // A nod changes two rows of what can be a long history.
        val same = before != null && before.rows == state.rows
        if (!same) list.removeAllViews()
        state.rows.forEachIndexed { i, row ->
            val selected = i == state.selected
            if (same) {
                if (!selected && i != before?.selected) return@forEachIndexed
                list.removeViewAt(i)
            }
            val rowView = buildRow(list.context, row, selected)
            list.addView(rowView, i)
            if (selected) selectedView = rowView
        }
        applyHold()
    }

    /** Flash the gesture that was just understood, so a false one can be told from a missed one. */
    fun showGesture(hint: Hint, label: String) {
        litHint = hint
        applyHold()
        handler.removeCallbacks(unlight)
        handler.postDelayed(unlight, HINT_LIT_MS)
        gestureView?.text = label
        handler.removeCallbacks(clearGesture)
        handler.postDelayed(clearGesture, GESTURE_SHOWN_MS)
    }

    /** How far the head's hold has come, 0 to 1; [side] is null when there is none. */
    fun showHold(side: HeadLean.Side?, progress: Float) {
        if (side == holdSide && progress == holdProgress) return
        holdSide = side
        holdProgress = progress
        applyHold()
    }

    private fun applyHold() {
        val level = (holdProgress * FULL).toInt()
        val held = when (holdSide) {
            HeadLean.Side.RIGHT -> Hint.START
            HeadLean.Side.LEFT -> Hint.BACK
            null -> null
        }
        rowFill?.level = if (held == Hint.START) level else 0
        for ((hint, fill) in hintFills) {
            fill.level = if (hint == litHint) FULL else if (hint == held) level else 0
        }
    }

    // --- Status ---

    /** Setting a text lays the view out and redraws both eyes even when it is the same. */
    private fun updateStatus() {
        val status = statusText(imuProvider?.invoke()?.getOrNull(6))
        if (status == shownStatus) return
        shownStatus = status
        statusView?.text = status
    }

    private fun statusText(tempRaw: Float?): String {
        val battPct = readBattery()
        val t = tempRaw?.let { "🌡 ${"%.0f".format(it / 132.48f + 25f)}°" } ?: "🌡 —"
        val b = if (battPct >= 0) "🔋 $battPct%" else "🔋 —"
        return "$t  $b"
    }

    private fun readBattery(): Int = try {
        (getContext().getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    } catch (_: Throwable) { -1 }

    // --- Views ---

    /** [v] thousandths of the panel's height (1080 on most glasses), in pixels. */
    private fun u(v: Int): Int = (v * panelHeight / 1000f).toInt()

    private val panelHeight: Int by lazy {
        @Suppress("DEPRECATION")
        android.graphics.Point().also { display.getRealSize(it) }.y
    }

    private fun text(size: Int, color: Int, bold: Boolean = false) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, u(size).toFloat())
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        // A second screen is themed by the system, not by the app: Japanese needs this said here too.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            lineBreakWordStyle = LineBreakConfig.LINE_BREAK_WORD_STYLE_PHRASE
        }
    }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private fun buildContent(): View {
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        titleView = text(54, TEXT, bold = true).also {
            top.addView(it, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        gestureView = text(48, ACCENT, bold = true).also {
            top.addView(it, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = u(40) })
        }
        statusView = text(34, TEXT_DIM).also { top.addView(it) }

        noteView = text(40, TEXT_HOW).apply {
            maxLines = 16
            setLineSpacing(0f, 1.15f)
            visibility = View.GONE
        }

        // On every layout, so it also holds for rows that came while the menu was hidden.
        listView = column().apply {
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> showSelected() }
        }
        scrollView = ScrollView(context).apply {
            // The list on the phone has the focus. Here it would only put a grey box over the rows
            // when a keyboard or a remote control is used.
            isFocusable = false
            isVerticalScrollBarEnabled = false
            addView(listView)
        }

        val menu = column().apply {
            setPadding(u(50), u(40), u(50), u(36))
            addView(top)
            addView(noteView, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = u(28) })
            addView(scrollView, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = u(28); bottomMargin = u(24) })
            addView(buildHints())
        }
        val wait = text(60, TEXT).apply {
            text = texts.getString(waitText)
            maxLines = 2
            gravity = Gravity.CENTER
        }
        menuView = menu
        waitView = wait
        val content = FrameLayout(context).apply {
            addView(menu, MATCH, MATCH)
            addView(wait, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER))
        }
        return SbsMirrorLayout(context).apply {
            setBackgroundColor(Color.BLACK)
            addView(content, MATCH, MATCH)
            attachOverlay()
        }
    }

    /** The four gestures, always in sight: what each does and how it is made. */
    private fun buildHints(): View {
        val rows = column()
        fun row(vararg cells: View) = LinearLayout(context).also { line ->
            cells.forEachIndexed { i, cell ->
                line.addView(cell, LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (i > 0) marginStart = u(16) })
            }
            rows.addView(line, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = u(8) })
        }
        row(
            hint(Hint.START, R.drawable.ic_head, R.string.head_start, R.string.head_start_how, LEAN_DEG),
            hint(Hint.SCROLL, R.drawable.ic_head_nod, R.string.head_scroll, R.string.head_scroll_how),
        )
        row(
            hint(Hint.BACK, R.drawable.ic_head, R.string.head_back, R.string.head_back_how, -LEAN_DEG),
            hint(Hint.TABS, R.drawable.ic_head_turn, R.string.head_tabs, R.string.head_tabs_how)
                .apply { if (!turns) visibility = View.INVISIBLE },
        )
        return rows
    }

    private fun hint(hint: Hint, icon: Int, what: Int, how: Int, lean: Float = 0f): View {
        val (back, fill) = hold()
        hintFills[hint] = fill
        val cell = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(u(14), u(8), u(14), u(8))
            background = back
        }
        val head = ImageView(context).apply {
            setImageResource(icon)
            setColorFilter(ACCENT)
        }
        if (lean != 0f) leaningHeads.add(head to lean)
        cell.addView(head, LinearLayout.LayoutParams(u(58), u(58)).apply { marginEnd = u(14) })
        cell.addView(column().apply {
            addView(text(32, TEXT, bold = true).apply { text = texts.getString(what) })
            addView(text(27, TEXT_HOW).apply { text = texts.getString(how); maxLines = 2 })
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        return cell
    }

    private fun buildRow(ctx: Context, row: Row, selected: Boolean): View {
        val rootRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(u(28), u(20), u(28), u(20))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = u(12) }
            if (selected) {
                val (back, fill) = hold(u(5))
                background = back
                rowFill = fill
            }
        }

        row.iconRes?.let { res ->
            val s = u(78)
            // VK / OK / Yandex Disk are square app-store icons — round their corners so they read as
            // proper app icons. The other source glyphs (local/network/unknown) stay square.
            val isAppIcon = res == R.drawable.ic_source_vk ||
                res == R.drawable.ic_source_ok ||
                res == R.drawable.ic_source_yadisk ||
                res == R.drawable.ic_source_mailru
            val iconView = if (isAppIcon) {
                ShapeableImageView(ctx).apply {
                    shapeAppearanceModel = shapeAppearanceModel.toBuilder()
                        .setAllCorners(CornerFamily.ROUNDED, s * 0.22f)
                        .build()
                }
            } else {
                ImageView(ctx)
            }
            rootRow.addView(iconView.apply {
                setImageResource(res)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = u(28) }
            })
        }

        // A copy: the phone's list is drawing the same picture at this moment.
        row.picture?.let { it.constantState?.newDrawable(ctx.resources) }?.let { picture ->
            rootRow.addView(ShapeableImageView(ctx).apply {
                shapeAppearanceModel = shapeAppearanceModel.toBuilder()
                    .setAllCorners(CornerFamily.ROUNDED, u(12).toFloat())
                    .build()
                setImageDrawable(picture)
                scaleType = if (row.wide) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(u(if (row.wide) 192 else 108), u(108))
                    .apply { marginEnd = u(28) }
            })
        }

        val textCol = column()
        textCol.addView(text(52, if (selected) Color.WHITE else TEXT, bold = selected).apply {
            text = row.title
            // Names of videos are long, and the end often tells them apart.
            if (row.wide) maxLines = 2
        })
        if (!row.subtitle.isNullOrBlank()) {
            textCol.addView(text(34, if (selected) TEXT else TEXT_DIM).apply {
                text = row.subtitle
                setPadding(0, u(8), 0, 0)
            })
        }
        rootRow.addView(textCol, LinearLayout.LayoutParams(0, WRAP, 1f))

        if (!row.chip.isNullOrBlank()) {
            rootRow.addView(text(32, ON_ACCENT, bold = true).apply {
                text = row.chip
                setPadding(u(20), u(8), u(20), u(8))
                background = panel(ACCENT)
                layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = u(24) }
            })
        }
        return rootRow
    }

    private fun panel(color: Int, stroke: Int = 0) = GradientDrawable().apply {
        cornerRadius = u(20).toFloat()
        setColor(color)
        if (stroke > 0) setStroke(stroke, ACCENT)
    }

    /** A panel that fills up from the left with the hold, and the part of it to set the level on. */
    private fun hold(stroke: Int = 0): Pair<Drawable, ClipDrawable> {
        val fill = ClipDrawable(panel(HOLD), Gravity.START, ClipDrawable.HORIZONTAL)
        return LayerDrawable(arrayOf(panel(CARD), fill, panel(Color.TRANSPARENT, stroke))) to fill
    }

    private companion object {
        /** Characters. */
        const val LONG_NOTE = 300
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        const val STATUS_EVERY_MS = 1_000L
        const val GESTURE_SHOWN_MS = 1_200L
        const val HINT_LIT_MS = 500L
        /** The level of a [ClipDrawable] that shows all of it. */
        const val FULL = 10_000
        const val LEAN_DEG = 28f
        const val LEAN_MS = 350L
        const val LEAN_REST_MS = 500L
        const val LEAN_EVERY_MS = 5_000L
        const val ACCENT = 0xFFBB86FC.toInt()
        const val ON_ACCENT = 0xFF14042B.toInt()
        const val TEXT = 0xFFF3F1FB.toInt()
        const val TEXT_DIM = 0xFFA7A2C9.toInt()
        /** Brighter than [TEXT_DIM]: it must read on [HOLD] too. */
        const val TEXT_HOW = 0xFFCFCBE6.toInt()
        const val CARD = 0xFF1C1730.toInt()
        const val HOLD = 0xFF56378C.toInt()
    }

    private fun hideSystemBars() {
        val w = window ?: return
        val decor = w.decorView
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowCompat.setDecorFitsSystemWindows(w, false)
            val controller = WindowInsetsControllerCompat(w, decor)
            controller.hide(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.statusBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            @Suppress("DEPRECATION")
            decor.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                )
        }
    }
}
