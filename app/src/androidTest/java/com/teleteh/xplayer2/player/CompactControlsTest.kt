package com.teleteh.xplayer2.player

import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.teleteh.xplayer2.R
import java.util.Locale
import kotlin.math.roundToInt
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CompactControlsTest {
    @Test fun largeRussianLabelsKeepTargetsInsideNarrowPanes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val app = instrumentation.targetContext
            for (scale in listOf(1.3f, 1.5f)) {
                val config = Configuration(app.resources.configuration).apply {
                    fontScale = scale
                    setLocale(Locale.forLanguageTag("ru"))
                }
                val context = ContextThemeWrapper(app.createConfigurationContext(config), R.style.Theme_XPlayer2)
                val inflater = LayoutInflater.from(context)
                fun px(dp: Int) = (dp * context.resources.displayMetrics.density).roundToInt()
                fun exact(dp: Int) = View.MeasureSpec.makeMeasureSpec(px(dp), View.MeasureSpec.EXACTLY)
                val overlay = FrameLayout(context)
                inflater.inflate(R.layout.player_controls_overlay, overlay, true)
                overlay.findViewById<TextView>(R.id.tvTitleCenter).text = "Длинное название ".repeat(15)
                overlay.findViewById<TextView>(R.id.btnSbs).text = "2D→3D… 99%"
                overlay.findViewById<View>(R.id.playerActions).visibility = View.VISIBLE
                overlay.findViewById<View>(R.id.btnQuality).visibility = View.VISIBLE
                val remote = inflater.inflate(R.layout.activity_remote_control, null)
                remote.findViewById<View>(R.id.btnShift).visibility = View.VISIBLE
                remote.findViewById<View>(R.id.btnQuality).visibility = View.VISIBLE
                val pc = inflater.inflate(R.layout.activity_pc_link_remote, null)
                pc.findViewById<View>(R.id.boxMedia).visibility = View.VISIBLE
                for (width in listOf(200, 220, 228, 300, 320, 360)) {
                    fun check(root: View, vararg buttons: Int) {
                        root.measure(exact(width), exact(640))
                        root.layout(0, 0, px(width), px(640))
                        for (id in buttons) {
                            val button = root.findViewById<View>(id)
                            val label = "${context.resources.getResourceEntryName(id)} at ${width}dp, scale $scale"
                            assertTrue(label, button.width >= px(48) && button.height >= px(48))
                            assertTrue(label, button.left >= 0 && button.right <= (button.parent as View).width)
                        }
                    }
                    check(overlay, R.id.btnBack, R.id.btnSbs, R.id.btnMore, R.id.btnResizeMode,
                        R.id.btnShift, R.id.btnQuality, R.id.btnAudio, R.id.btnSubtitle)
                    check(remote, R.id.btnRewind, R.id.btnPlayPause, R.id.btnForward, R.id.pageHandle,
                        R.id.btnSbs, R.id.btnShift, R.id.btnResizeMode, R.id.btnQuality, R.id.btnStop,
                        R.id.btnAudio, R.id.btnSubtitle, R.id.btnVolumeBoost)
                    check(pc, R.id.btnMediaPrevious, R.id.btnMediaPlayPause, R.id.btnMediaNext,
                        R.id.btnMediaVolumeDown, R.id.btnMediaVolumeUp, R.id.btnMediaMute,
                        R.id.btnRecenter, R.id.btnStop)
                }
            }
        }
    }
}
