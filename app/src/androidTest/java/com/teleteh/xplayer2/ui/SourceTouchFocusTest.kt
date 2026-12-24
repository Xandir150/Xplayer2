package com.teleteh.xplayer2.ui

import android.os.SystemClock
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.children
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.viewpager2.widget.ViewPager2
import com.teleteh.xplayer2.MainActivity
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.ui.network.formField
import org.junit.Assert.assertEquals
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

    /** A phone may have a keyboard or a remote too: the arrows must not lead to the page beside. */
    @Test
    fun onlyTheVisiblePageTakesTheFocus() {
        ActivityScenario.launch(MainActivity::class.java).use { main ->
            // The neighbours stay attached, as they do after a swipe or a sideways search for focus.
            main.onActivity { it.findViewById<ViewPager2>(R.id.viewPager).offscreenPageLimit = 1 }
            for (page in 0..2) {
                main.onActivity { it.findViewById<ViewPager2>(R.id.viewPager).setCurrentItem(page, false) }
                val expected = (maxOf(page - 1, 0)..page + 1).associateWith { it != page }
                var blocked = emptyMap<Int, Boolean>()
                val end = SystemClock.uptimeMillis() + 5_000
                while (blocked != expected && SystemClock.uptimeMillis() < end) {
                    SystemClock.sleep(50)
                    main.onActivity { blocked = blockedPages(it) }
                }
                assertEquals(expected, blocked)
            }
        }
    }

    /** The attached pages by number, and whether the focus is kept out of each. */
    private fun blockedPages(main: MainActivity): Map<Int, Boolean> {
        val pages = main.findViewById<ViewPager2>(R.id.viewPager).getChildAt(0) as RecyclerView
        return pages.children.associate {
            pages.getChildAdapterPosition(it) to
                ((it as ViewGroup).descendantFocusability == ViewGroup.FOCUS_BLOCK_DESCENDANTS)
        }
    }

    @Test
    fun passwordOfTheSignInWindowIsHidden() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_XPlayer2)
            val password = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            val field = formField(context, R.string.network_smb_password, password)
            assertTrue(field.transformationMethod is PasswordTransformationMethod)
            assertEquals(1, field.maxLines)
        }
    }
}
