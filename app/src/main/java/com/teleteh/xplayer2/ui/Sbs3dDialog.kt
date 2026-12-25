package com.teleteh.xplayer2.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.content.DialogInterface
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.FocusFinder
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.teleteh.xplayer2.R
import com.google.android.material.button.MaterialButton
import com.teleteh.xplayer2.ui.sheet.ChoiceSheet
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.teleteh.xplayer2.ui.util.TvFocus
import com.teleteh.xplayer2.ui.util.Typing
import com.teleteh.xplayer2.ui.util.showKeepingBarsHidden
import java.lang.ref.WeakReference

/**
 * An alert dialog that is readable on a glasses panel in 3D mode.
 *
 * A system dialog is a window of its own. [SbsMirrorLayout] mirrors the activity's content, but it
 * cannot reach into another window, so on a 32:9 screen a stock dialog stretches across both eyes.
 * This builder has the same fluent calls as the ones the app uses on `AlertDialog.Builder`. A list
 * of choices is a [ChoiceSheet], which mirrors itself. Everything else is a normal `AlertDialog`,
 * or on an ultra-wide screen a dialog of its own with the content inside a [SbsMirrorLayout], so
 * each eye gets a complete copy.
 */
object Sbs3dDialog {

    /** True when [context] is on a screen wide enough that the panel is in side-by-side mode. */
    fun isUltraWide(context: Context): Boolean {
        val m = context.resources.displayMetrics
        return m.heightPixels > 0 && m.widthPixels.toFloat() / m.heightPixels >= 3.2f
    }

    /** A choice in a dialog: an item of its list or one of its buttons. */
    class Choice(val label: CharSequence, val press: () -> Unit)

    /**
     * A dialog as the menu in the glasses repeats it, see [com.teleteh.xplayer2.ui.glasses.HeadMenu].
     * No [choices] when the dialog has a form or a code to compare: that is done on the phone.
     */
    class Shown(
        val dialog: Dialog, val title: CharSequence?, val message: CharSequence?,
        val choices: List<Choice>, val start: Int,
    )

    // Weak: the window of the dialog holds it, so that a closed one does not keep its activity.
    private val shown = ArrayList<WeakReference<Shown>>()

    /** The dialog on top of [activity], if there is one. */
    fun shownOver(activity: Activity): Shown? {
        shown.removeAll { it.get()?.dialog?.isShowing != true }
        return shown.lastOrNull { activityOf(it.get()?.dialog?.context) === activity }?.get()
    }

    private fun activityOf(context: Context?): Activity? {
        var c = context
        while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
        return null
    }

    fun builder(context: Context, mirrored: Boolean = isUltraWide(context)) = Builder(context, mirrored)

    class Builder(private val context: Context, private val mirrored: Boolean) {
        private var title: CharSequence? = null
        private var message: CharSequence? = null
        private var view: View? = null
        private var formSheet = false
        private var items: Array<out CharSequence>? = null
        private var itemListener: DialogInterface.OnClickListener? = null
        private var checkedItem = -1
        private var positive: Pair<CharSequence, DialogInterface.OnClickListener?>? = null
        private var negative: Pair<CharSequence, DialogInterface.OnClickListener?>? = null
        private var positiveFirst = false
        private var onCancel: DialogInterface.OnCancelListener? = null
        private var onDismiss: DialogInterface.OnDismissListener? = null

        fun setTitle(t: CharSequence?) = apply { title = t }
        fun setTitle(resId: Int) = apply { title = context.getString(resId) }
        fun setMessage(m: CharSequence?) = apply { message = m }
        fun setMessage(resId: Int) = apply { message = context.getString(resId) }
        fun setView(v: View?) = apply { view = v }
        /**
         * A form with its own button to send it: a sheet on a normal screen, without the dialog's
         * buttons; a mirrored dialog with them on an ultra-wide one.
         */
        fun setFormSheet(v: View) = apply { view = v; formSheet = true }
        fun setItems(labels: Array<out CharSequence>, l: DialogInterface.OnClickListener) =
            apply { items = labels; itemListener = l }
        /** As [setItems], with the choice in force at [checked]. */
        fun setSingleChoiceItems(labels: Array<out CharSequence>, checked: Int, l: DialogInterface.OnClickListener) =
            apply { items = labels; checkedItem = checked; itemListener = l }

        fun setPositiveButton(text: CharSequence, l: DialogInterface.OnClickListener?) =
            apply { positive = text to l }
        fun setPositiveButton(resId: Int, l: DialogInterface.OnClickListener?) =
            setPositiveButton(context.getString(resId), l)
        fun setNegativeButton(text: CharSequence, l: DialogInterface.OnClickListener?) =
            apply { negative = text to l }
        fun setNegativeButton(resId: Int, l: DialogInterface.OnClickListener?) =
            setNegativeButton(context.getString(resId), l)
        /** Keys and game controllers start on the positive button instead of the first one. */
        fun startOnPositive() = apply { positiveFirst = true }
        fun setOnCancelListener(l: DialogInterface.OnCancelListener?) = apply { onCancel = l }
        fun setOnDismissListener(l: DialogInterface.OnDismissListener?) = apply { onDismiss = l }

        private fun hasEditText(v: View): Boolean =
            v is android.widget.EditText || (v is ViewGroup && (0 until v.childCount).any { hasEditText(v.getChildAt(it)) })

        private fun firstEditText(v: View): View? {
            if (v is android.widget.EditText) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) firstEditText(v.getChildAt(i))?.let { return it }
            return null
        }

        fun show(): Dialog = showDialog().also { dialog ->
            val info = Shown(dialog, title, message, choices(dialog), checkedItem.coerceAtLeast(0))
            dialog.window?.decorView?.setTag(R.id.tag_shown_dialog, info)
            shown.removeAll { it.get()?.dialog?.isShowing != true }
            shown.add(WeakReference(info))
        }

        private fun choices(dialog: Dialog): List<Choice> {
            if (view != null) return emptyList()
            fun choice(label: CharSequence, which: Int, listener: DialogInterface.OnClickListener?) = Choice(label) {
                if (dialog.isShowing) {
                    listener?.onClick(dialog, which)
                    dialog.dismiss()
                }
            }
            return items.orEmpty().mapIndexed { i, label -> choice(label, i, itemListener) } + listOfNotNull(
                negative?.let { choice(it.first, DialogInterface.BUTTON_NEGATIVE, it.second) },
                positive?.let { choice(it.first, DialogInterface.BUTTON_POSITIVE, it.second) },
            )
        }

        private fun showDialog(): Dialog = when {
            // A sheet has no buttons: a swipe, Back and a tap outside are its "Cancel".
            items != null && view == null && message == null && positive == null &&
                negative?.second == null -> showSheet()
            // The drawn keyboard lives in this card, so a form that needs it comes here in 2D as well.
            mirrored || (view?.let(::hasEditText) == true && Typing.systemKeyboardIgnoresKeys(context)) -> {
                // Above the keyboard drawn into the card, a long form has to scroll.
                if (formSheet) {
                    view = FormScrollView(context).apply { addView(view) }
                    // A remote works these glasses, on a phone too: the default highlight is hard to see.
                    view?.let { TvFocus.applyToButtons(it) }
                }
                showMirrored()
            }
            formSheet -> showForm()
            else -> showSystem()
        }

        private fun showSheet(): Dialog {
            val sheet = ChoiceSheet(context, title, mirrored)
            items?.forEachIndexed { i, label ->
                sheet.addChoice(label, i == checkedItem) { itemListener?.onClick(sheet, i) }
            }
            sheet.setOnCancelListener(onCancel)
            sheet.setOnDismissListener(onDismiss)
            sheet.show()
            return sheet
        }

        private fun showForm(): Dialog {
            val form = checkNotNull(view)
            val sheet = ChoiceSheet(context, title, mirrored)
            sheet.addForm(form, firstEditText(form))
            sheet.setOnCancelListener(onCancel)
            sheet.setOnDismissListener(onDismiss)
            TvFocus.prepareFields(form)
            TvFocus.applyToButtons(form)
            sheet.show()
            return sheet
        }

        private fun showSystem(): Dialog {
            val b = MaterialAlertDialogBuilder(context)
            title?.let { b.setTitle(it) }
            message?.let { b.setMessage(it) }
            view?.let { b.setView(it) }
            items?.let { labels -> itemListener?.let { b.setItems(labels, it) } }
            positive?.let { b.setPositiveButton(it.first, it.second) }
            negative?.let { b.setNegativeButton(it.first, it.second) }
            b.setOnCancelListener(onCancel)
            b.setOnDismissListener(onDismiss)
            return b.show().also(::prepareForRemote)
        }

        /** Shows which button is chosen, and starts on one. A stock dialog starts on its text. */
        private fun prepareForRemote(dialog: AlertDialog) {
            view?.let(TvFocus::prepareFields)
            val buttons = listOf(DialogInterface.BUTTON_NEGATIVE, DialogInterface.BUTTON_POSITIVE)
                .mapNotNull { dialog.getButton(it) }.filter { it.visibility == View.VISIBLE }
            buttons.forEach { (it as? MaterialButton)?.let(TvFocus::outline) }
            // The first arrow key after a touch finds its own way. A list has the focus by itself.
            if (items != null) return
            val start = view?.let { firstEditText(it) } ?: (if (positiveFirst) buttons.lastOrNull() else buttons.firstOrNull()) ?: return
            // Posted: before the first layout a view has no size and refuses the focus.
            dialog.window?.decorView?.post { if (!start.isInTouchMode) start.requestFocus() }
        }

        private fun showMirrored(): Dialog {
            val dialog = Dialog(context)
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            val dm = context.resources.displayMetrics
            fun dp(v: Int) = (v * dm.density).toInt()
            // A step lighter than the pages, or a card on black is hard to make out.
            val surface = ContextCompat.getColor(context, R.color.rc_row)
            val onSurface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
            val accent = MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, Color.rgb(120, 170, 255))

            // A form with text fields gets the keyboard drawn into the dialog: the system one is
            // a separate window that would stretch across both eyes. The keyboard takes half the
            // height, so the buttons go up beside the title and the margins get narrow.
            val typing = view?.let(::hasEditText) == true
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                // Consume taps inside the card so only taps on the backdrop cancel the dialog.
                isClickable = true
                isFocusable = false
                setPadding(dp(24), dp(if (typing) 8 else 20), dp(24), dp(if (typing) 8 else 12))
                background = GradientDrawable().apply {
                    setColor(surface)
                    cornerRadius = dp(16).toFloat()
                }
            }
            val heading = title?.let {
                TextView(context).apply {
                    text = it
                    textSize = 20f
                    maxLines = if (typing) 1 else 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(onSurface)
                    if (!typing) setPadding(0, 0, 0, dp(12))
                }
            }
            val buttons = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            if (typing) {
                card.addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(heading ?: Space(context), LinearLayout.LayoutParams(0, -2, 1f))
                    addView(buttons, LinearLayout.LayoutParams(-2, -2))
                }, LinearLayout.LayoutParams(-1, -2))
            } else {
                heading?.let(card::addView)
            }
            message?.let {
                card.addView(TextView(context).apply {
                    text = it
                    textSize = 16f
                    setTextColor(onSurface)
                    setPadding(0, 0, 0, dp(12))
                })
            }
            var firstFocus: View? = null
            var keyboard: SbsKeyboard? = null
            view?.let { v ->
                (v.parent as? ViewGroup)?.removeView(v)
                TvFocus.prepareFields(v)
                if (typing) {
                    keyboard = SbsKeyboard(context).also { it.attachTo(v) }
                    val params = LinearLayout.LayoutParams(-1, 0, 1f)
                    if (v is FormScrollView) {
                        // The scrollbar stands in the card's margin, not over the fields.
                        params.marginEnd = -dp(8)
                        v.setPadding(0, 0, dp(8), 0)
                    }
                    card.addView(v, params)
                    card.addView(keyboard, LinearLayout.LayoutParams(-1, -2))
                } else {
                    // Let a long pairing sheet scroll without pushing the action buttons off-screen.
                    card.addView(v, LinearLayout.LayoutParams(-1, -2, if (v is ScrollView) 1f else 0f))
                }
            }
            items?.let { labels ->
                val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                labels.forEachIndexed { i, label ->
                    val row = TextView(context).apply {
                        text = if (i == checkedItem) "✓ $label" else label
                        textSize = 16f
                        setTextColor(onSurface)
                        setPadding(dp(8), dp(12), dp(8), dp(12))
                        isClickable = true
                        setOnClickListener {
                            itemListener?.onClick(dialog, i)
                            dialog.dismiss()
                        }
                    }
                    TvFocus.makeFocusableItem(row)
                    if (firstFocus == null || i == checkedItem) firstFocus = row
                    list.addView(row)
                }
                val scroll = ScrollView(context).apply { addView(list) }
                card.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            }
            fun button(spec: Pair<CharSequence, DialogInterface.OnClickListener?>, which: Int) {
                val btn = TextView(context).apply {
                    text = spec.first
                    textSize = 16f
                    setTextColor(accent)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(dp(16), dp(if (typing) 8 else 12), dp(16), dp(if (typing) 8 else 12))
                    isClickable = true
                    setOnClickListener {
                        spec.second?.onClick(dialog, which)
                        dialog.dismiss()
                    }
                }
                TvFocus.makeFocusableItem(btn)
                val wanted = firstFocus == null || (positiveFirst && which == DialogInterface.BUTTON_POSITIVE)
                if (wanted && keyboard == null) firstFocus = btn
                buttons.addView(btn)
            }
            negative?.let { button(it, DialogInterface.BUTTON_NEGATIVE) }
            positive?.let { button(it, DialogInterface.BUTTON_POSITIVE) }
            if (!typing && buttons.childCount > 0) card.addView(buttons, LinearLayout.LayoutParams(-1, -2))

            // In 3D one eye is half the screen: size the card against that. A form that is here for
            // the drawn keyboard alone has the whole screen.
            val eyeWidth = if (mirrored) dm.widthPixels / 2 else dm.widthPixels
            val frame = FrameLayout(context).apply {
                setOnClickListener { dialog.cancel() }
                isFocusable = false
            }
            frame.addView(
                card,
                FrameLayout.LayoutParams(
                    (eyeWidth * 0.8f).toInt(),
                    if (keyboard != null) (dm.heightPixels * 0.94f).toInt() else ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )
            val mirror = SbsMirrorLayout(context)
            mirror.forceMirror = mirrored
            mirror.addView(frame)
            mirror.attachOverlay()
            dialog.setContentView(mirror, ViewGroup.LayoutParams(-1, -1))
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(0x99000000.toInt()))
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            }
            dialog.setCanceledOnTouchOutside(true)
            dialog.setOnCancelListener(onCancel)
            dialog.setOnDismissListener(onDismiss)
            dialog.showKeepingBarsHidden(context) { dialog.show() }
            // Posted: before the first layout a view has no size and refuses the focus.
            (firstFocus ?: view?.let { firstEditText(it) })?.let { start -> start.post { start.requestFocus() } }
            return dialog
        }
    }
}

/**
 * A form above the drawn keyboard. Up and down stay in it while it has somewhere to go: the arrows
 * are measured from the cursor of a field, so the keys under the form would win over its buttons,
 * and a remote would never get to them.
 */
private class FormScrollView(context: Context) : ScrollView(context) {
    override fun focusSearch(focused: View?, direction: Int): View? {
        if (focused != null && focused !== this && (direction == View.FOCUS_UP || direction == View.FOCUS_DOWN)) {
            FocusFinder.getInstance().findNextFocus(this, focused, direction)?.let { return it }
        }
        return super.focusSearch(focused, direction)
    }
}
