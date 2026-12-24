package com.teleteh.xplayer2.ui

import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.teleteh.xplayer2.R
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SourceTouchFocusTest {
    @Test
    fun sourceActionsKeepDpadFocusWithoutTakingFocusOnFirstTap() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_XPlayer2)
            val inflater = LayoutInflater.from(context)
            val pcPage = inflater.inflate(R.layout.fragment_pc_mirror, null)
            val actions = listOf(
                inflater.inflate(R.layout.item_vk_video, null),
                inflater.inflate(R.layout.item_card_row, null), // Yandex Disk and Mail Cloud
                pcPage.findViewById<View>(R.id.btnFindPc)
            )
            for (action in actions) {
                assertTrue(action.isFocusable)
                assertFalse(action.isFocusableInTouchMode)
            }
        }
    }
}
