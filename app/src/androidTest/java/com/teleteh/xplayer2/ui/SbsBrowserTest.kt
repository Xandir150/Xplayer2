package com.teleteh.xplayer2.ui

import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.CheckBox
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.ui.network.PcConnectActivity
import com.teleteh.xplayer2.ui.util.DisplayUtils
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SbsBrowserTest {
    @Test fun browsersShareTheSameMirroringAndManualOverride() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_XPlayer2)
            for (layout in listOf(R.layout.activity_pc_connect, R.layout.activity_vk_club)) {
                val root = LayoutInflater.from(context).inflate(layout, null) as SbsMirrorLayout
                fun measure() {
                    root.measure(
                        View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
                    )
                }
                measure()
                val initial = if (DisplayUtils.isPrimaryUltraWide(context)) 960 else 1920
                assertEquals(initial, root.getChildAt(0).measuredWidth)
                val toggle = root.findViewById<CheckBox>(R.id.sbsToggle)
                toggle.isChecked = true
                measure()
                assertEquals(960, root.getChildAt(0).measuredWidth)
                toggle.isChecked = false
                measure()
                assertEquals(initial, root.getChildAt(0).measuredWidth)
            }
        }
    }

    @Test fun cancellingDeclinesOnceAndProgrammaticDismissDoesNotDecline() {
        var declined = 0
        var accepted = 0
        ActivityScenario.launch(PcConnectActivity::class.java).use { scenario ->
            for (mirror in listOf(false, true)) {
                scenario.onActivity { activity ->
                    fun prompt() = Sbs3dDialog.builder(activity, mirrored = mirror)
                        .setView(activity.layoutInflater.inflate(R.layout.dialog_pc_pairing, null))
                        .setPositiveButton(R.string.pclink_pair_accept) { _, _ -> accepted++ }
                        .setNegativeButton(R.string.common_cancel) { _, _ -> declined++ }
                        .setOnCancelListener { declined++ }
                        .show()
                    prompt().dismiss()
                    prompt().cancel()
                }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            }
            assertEquals(2, declined)
            assertEquals(0, accepted)
        }
    }
}
