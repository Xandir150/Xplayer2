package com.teleteh.xplayer2.ui.util

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.ui.PagerSwipeGate

/** A swipe either way deletes a row: one gesture and one look for every list that has it. */
object SwipeToDelete {

    /**
     * The adapter must be a diffing one: after `notifyDataSetChanged` a swiped row comes back still
     * moved off the side of the screen.
     *
     * @param canDelete rows that answer no leave the gesture to [pager].
     * @param bottomOf where the red under a swiped row ends.
     * @param onDelete must take the row out of the list.
     */
    fun attach(
        list: RecyclerView,
        pager: ViewPager2?,
        canDelete: (position: Int) -> Boolean = { true },
        bottomOf: (row: View) -> Int = { it.bottom },
        onDelete: (position: Int) -> Unit,
    ) {
        val bg = ColorDrawable(ContextCompat.getColor(list.context, R.color.rc_danger))
        val trash = ContextCompat.getDrawable(list.context, android.R.drawable.ic_menu_delete)
            ?.mutate()?.apply { setTint(Color.BLACK) }
        val pad = (16 * list.resources.displayMetrics.density).toInt()

        fun deletable(vh: RecyclerView.ViewHolder): Boolean =
            vh.bindingAdapterPosition.let { it != RecyclerView.NO_POSITION && canDelete(it) }

        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
            override fun onMove(r: RecyclerView, v: RecyclerView.ViewHolder, t: RecyclerView.ViewHolder) = false

            override fun getSwipeDirs(r: RecyclerView, vh: RecyclerView.ViewHolder): Int =
                if (deletable(vh)) super.getSwipeDirs(r, vh) else 0

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val position = vh.bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) onDelete(position)
            }

            // Once this helper takes a gesture over, the gate does not see it end.
            override fun onSelectedChanged(vh: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(vh, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_IDLE) pager?.isUserInputEnabled = true
            }

            override fun onChildDraw(
                c: Canvas, rv: RecyclerView, vh: RecyclerView.ViewHolder,
                dX: Float, dY: Float, actionState: Int, isActive: Boolean
            ) {
                val v = vh.itemView
                val bottom = bottomOf(v)
                when {
                    dX > 0 -> bg.setBounds(v.left, v.top, minOf(v.left + dX.toInt(), v.right), bottom)
                    dX < 0 -> bg.setBounds(maxOf(v.right + dX.toInt(), v.left), v.top, v.right, bottom)
                    else -> bg.setBounds(0, 0, 0, 0)
                }
                bg.draw(c)
                if (dX != 0f && trash != null) {
                    val ih = trash.intrinsicHeight
                    val iw = trash.intrinsicWidth
                    val top = v.top + (bottom - v.top - ih) / 2
                    if (dX > 0) trash.setBounds(v.left + pad, top, v.left + pad + iw, top + ih)
                    else trash.setBounds(v.right - pad - iw, top, v.right - pad, top + ih)
                    trash.draw(c)
                }
                super.onChildDraw(c, rv, vh, dX, dY, actionState, isActive)
            }
        }).attachToRecyclerView(list)
        // A drag that starts on such a row belongs to the row, everywhere else it belongs to the tabs.
        pager?.let { PagerSwipeGate.attach(it, list, ::deletable) }
    }
}
