package com.teleteh.xplayer2.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.color.MaterialColors
import com.teleteh.xplayer2.ui.util.TvFocus

/**
 * An on-screen keyboard that lives inside the view tree.
 *
 * The system keyboard is a window of its own, so [SbsMirrorLayout] cannot draw it once per eye: on
 * a 32:9 panel it spreads over both. This one is ordinary views, so the mirror copies it, and every
 * key is focusable, so a remote or the head-gesture D-pad can press it. Keys write into the last
 * [EditText] that had focus, which is why pressing a key (focus moves to it) does not lose the field.
 * That field keeps an accent frame. OK on a field goes straight to the keys and up from the top row
 * goes back: walking down through the fields instead would always end on the last of them.
 */
class SbsKeyboard(context: Context) : LinearLayout(context) {

    private enum class Page(val rows: List<String>) {
        EN(listOf("1234567890", "qwertyuiop", "asdfghjkl", "zxcvbnm")),
        RU(listOf("1234567890", "йцукенгшщзх", "фывапролджэ", "ячсмитьбю")),
        SYM(listOf("1234567890", "@#$%&*-+=/^", "()[]{}<>_\\|", ".,:;!?'\"~`"));
    }

    private var page = Page.EN
    private var shift = false
    private var target: EditText? = null
    /** The field that wears the frame: the one typed into last. */
    private var marked: EditText? = null
    private val fields = ArrayList<EditText>()
    private val dm = context.resources.displayMetrics

    init {
        orientation = VERTICAL
        render()
    }

    /** Route typing to the fields under [root] and keep the system keyboard from opening for them. */
    fun attachTo(root: View) {
        fun walk(v: View) {
            if (v is EditText) {
                v.showSoftInputOnFocus = false
                v.setOnFocusChangeListener { _, has -> if (has) aim(v) }
                v.setOnClickListener { aim(v); focusLetters() }
                fields.add(v)
                if (target == null) target = v
            } else if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(root)
    }

    private fun aim(field: EditText) {
        target = field
        if (marked === field) return
        marked?.foreground = null
        marked = field
        field.foreground = GradientDrawable().apply {
            setStroke(dp(2), MaterialColors.getColor(field, androidx.appcompat.R.attr.colorPrimary))
            // The radius of the form's fields, or their own frame shows beside this one.
            cornerRadius = dp(14).toFloat()
        }
    }

    /** Where the keys write: the field typed into last, or the first one if a form has hidden that. */
    private fun current(): EditText? {
        val field = target
        if (field == null || field.isShown) return field
        return fields.firstOrNull { it.isShown }?.also(::aim)
    }

    private fun focusLetters() {
        (getChildAt(1) as? ViewGroup)?.getChildAt(0)?.requestFocus()
    }

    override fun focusSearch(focused: View?, direction: Int): View? {
        // Up from the digits leads back to the field being typed into, not to whichever is closest.
        if (direction == View.FOCUS_UP && focused?.parent === getChildAt(0)) current()?.let { return it }
        return super.focusSearch(focused, direction)
    }

    private fun dp(v: Int) = (v * dm.density).toInt()

    private fun render() {
        // The keys are rebuilt, the focused one too. Without this a D-pad would be thrown out of the
        // keyboard by every capital letter.
        val focused = focusedChild as? ViewGroup
        val focusRow = indexOfChild(focused)
        val focusCol = focused?.indexOfChild(focused.focusedChild) ?: -1
        // Meanwhile the window focuses the first field it finds, which would then get the typing.
        val field = target
        removeAllViews()
        page.rows.forEachIndexed { i, row ->
            val line = row()
            row.forEach { c -> line.addView(key(label(c.toString())) { type(label(c.toString())) }, keyLp(1f)) }
            if (i == page.rows.lastIndex) line.addView(key("⌫") { backspace() }, keyLp(1.5f))
            addView(line)
        }
        val bottom = row()
        bottom.addView(key(if (shift) "⇧•" else "⇧") { shift = !shift; render() }, keyLp(1.5f))
        bottom.addView(
            key(if (page == Page.SYM) "ABC" else "?#+") {
                page = if (page == Page.SYM) Page.EN else Page.SYM; render()
            }, keyLp(1.5f)
        )
        bottom.addView(
            key(if (page == Page.RU) "EN" else "RU") {
                page = if (page == Page.RU) Page.EN else Page.RU; render()
            }, keyLp(1.5f)
        )
        bottom.addView(key("␣") { type(" ") }, keyLp(5f))
        bottom.addView(key(".") { type(".") }, keyLp(1f))
        addView(bottom)
        if (focusRow >= 0 && focusCol >= 0) {
            (getChildAt(focusRow) as? ViewGroup)
                ?.let { it.getChildAt(minOf(focusCol, it.childCount - 1)) }?.requestFocus()
            field?.let(::aim)
        }
    }

    private fun label(c: String) = if (shift && page != Page.SYM) c.uppercase() else c

    private fun row() = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_HORIZONTAL
    }

    /** Lower keys on a low screen: the form above needs room for two of its rows. */
    private fun keyLp(weight: Float) =
        LayoutParams(0, minOf(dp(44), dm.heightPixels * 2 / 25), weight).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }

    private fun key(text: String, onPress: () -> Unit) = TextView(context).apply {
        this.text = text
        textSize = 18f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setTypeface(typeface, Typeface.BOLD)
        background = GradientDrawable().apply {
            setColor(0xFF3A3A40.toInt())
            cornerRadius = dp(6).toFloat()
        }
        isClickable = true
        setOnClickListener { onPress() }
        TvFocus.makeFocusableItem(this)
    }

    private fun type(s: String) {
        val e = current() ?: return
        val start = e.selectionStart.coerceAtLeast(0)
        val end = e.selectionEnd.coerceAtLeast(0)
        e.text.replace(minOf(start, end), maxOf(start, end), s)
        // One capital per press, like a phone keyboard.
        if (shift) { shift = false; render() }
    }

    private fun backspace() {
        val e = current() ?: return
        val start = e.selectionStart.coerceAtLeast(0)
        val end = e.selectionEnd.coerceAtLeast(0)
        if (start != end) e.text.delete(minOf(start, end), maxOf(start, end))
        else if (start > 0) e.text.delete(start - 1, start)
    }
}
