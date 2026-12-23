package com.teleteh.xplayer2.ui.nav

import android.content.Context
import android.graphics.Canvas
import android.graphics.RenderNode
import android.os.Build
import android.util.AttributeSet
import android.widget.FrameLayout

/**
 * The pages under [GlassBar]. On Android 12 and later it keeps what it draws in a [RenderNode],
 * which the bar draws a second time, blurred. The node refers to the live views, so a scrolling
 * list shows through the bar without any redraw of the bar.
 */
class BackdropLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    FrameLayout(context, attrs) {

    internal val node: RenderNode? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) RenderNode("backdrop") else null

    override fun dispatchDraw(canvas: Canvas) {
        val node = node
        if (node == null || !canvas.isHardwareAccelerated) {
            super.dispatchDraw(canvas)
            return
        }
        node.setPosition(0, 0, width, height)
        val recording = node.beginRecording()
        try {
            super.dispatchDraw(recording)
        } finally {
            node.endRecording()
        }
        canvas.drawRenderNode(node)
    }
}
