package com.teleteh.xplayer2.ui.pclink

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.ui.util.TvFocus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

/**
 * That the PC-Mirror tab's layout inflates, carries every view the fragment binds, and starts in
 * the state it is supposed to.
 *
 * Same reasoning as the remote's layout test — `PcMirrorFragment` binds `lateinit` fields, so a
 * renamed id is a crash rather than a compile error. The starting visibilities are worth pinning
 * too: the fragment shows the session card only once it has read a live session, so a card left
 * visible in the XML would flash "streaming" at a user who has never paired with anything.
 */
@RunWith(AndroidJUnit4::class)
class PcMirrorTabLayoutTest {

    private val root: View by lazy {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val themed = android.view.ContextThemeWrapper(context, R.style.Theme_XPlayer2)
        LayoutInflater.from(themed).inflate(R.layout.fragment_pc_mirror, null)
    }

    @Test
    fun upLeadsToTheTabFromTheFirstRowAndTheAddButton() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val list = root.findViewById<RecyclerView>(R.id.rvPairedPcs)
            val add = root.findViewById<View>(R.id.btnFindPc)
            val tab = View(root.context)
            list.layoutManager = LinearLayoutManager(root.context)
            list.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun getItemCount() = 2
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                    object : RecyclerView.ViewHolder(View(parent.context).apply {
                        layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 80)
                        isFocusable = true
                    }) {}
                override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
            }
            val spec = View.MeasureSpec.makeMeasureSpec(1024, View.MeasureSpec.EXACTLY)
            list.measure(spec, spec)
            list.layout(0, 0, 1024, 1024)
            assertEquals(2, list.childCount)
            // The button is shown only while there is no list, so nothing lies between.
            assertSame(tab, TvFocus.upTarget(root, add, tab))
            assertNull(TvFocus.upTarget(root, list.getChildAt(1), tab))
            assertSame(tab, TvFocus.upTarget(root, list.getChildAt(0), tab))
            list.adapter = null
        }
    }

    @Test
    fun everyViewTheTabBindsIsThere() {
        for (id in listOf(
            R.id.cardSession,
            R.id.boxIdle,
            R.id.tvServerName,
            R.id.tvLinkState,
            R.id.scrollSession,
            R.id.emptyPcs,
            R.id.rvPairedPcs,
            R.id.btnFindPc,
            R.id.btnGetLink,
            R.id.btnOpenRemote,
            R.id.btnDisconnect
        )) {
            assertNotNull(
                "fragment_pc_mirror is missing a view PcMirrorFragment binds",
                root.findViewById<View>(id)
            )
        }
    }

    @Test
    fun itOpensOnTheWayInNotOnAClaimThatSomethingIsStreaming() {
        assertEquals(View.GONE, root.findViewById<View>(R.id.cardSession).visibility)
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.boxIdle).visibility)
        // The view for no computers answers a question the store has not been asked yet:
        // showPairings() turns it on once the read comes back, so nobody with paired PCs sees it
        // flash over their list.
        assertEquals(View.GONE, root.findViewById<View>(R.id.emptyPcs).visibility)
    }
}
