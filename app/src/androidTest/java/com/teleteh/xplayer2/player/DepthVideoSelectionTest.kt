package com.teleteh.xplayer2.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.source.chunk.Chunk
import androidx.media3.exoplayer.source.chunk.MediaChunk
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@UnstableApi
@RunWith(AndroidJUnit4::class)
class DepthVideoSelectionTest {
    @Test fun forwardsJavaDefaultsAndOnlyAddsTheVideoReset() {
        val type = ExoTrackSelection::class.java
        // Includes inherited TrackSelection methods, even if Media3 adds a default later.
        for (method in type.methods) {
            if (method.declaringClass.isInterface && !Modifier.isStatic(method.modifiers)) {
                val concrete = VideoSelection::class.java.getMethod(method.name, *method.parameterTypes)
                assertFalse("must forward ${method.name}", concrete.declaringClass.isInterface)
            }
        }
        val chunk = object : Chunk(
            ByteArrayDataSource(byteArrayOf(1)), DataSpec(Uri.EMPTY), C.DATA_TYPE_MEDIA,
            Format.Builder().build(), C.SELECTION_REASON_UNKNOWN, null, 0L, 1L, "synthetic-pathway",
        ) {
            override fun cancelLoad() {}
            override fun load() {}
        }
        val queue = emptyList<MediaChunk>()
        val calls = mutableListOf<String>()
        val delegate = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            when (method.name) {
                "equals" -> proxy === args!![0]
                "hashCode" -> System.identityHashCode(proxy)
                else -> {
                    calls.add(method.name)
                    when (method.name) {
                        "getLatestBitrateEstimate" -> 123456L
                        "shouldCancelChunkLoad" -> {
                            assertEquals(42L, args!![0])
                            assertSame(chunk, args[1])
                            assertSame(queue, args[2])
                            true
                        }
                        "onPlayWhenReadyChanged" -> {
                            assertEquals(true, args!![0])
                            null
                        }
                        "length" -> 3
                        else -> null
                    }
                }
            }
        } as ExoTrackSelection
        val reset: () -> Unit = { calls.add("reset") }
        val wrapper = VideoSelection(delegate, reset)
        assertEquals(wrapper, VideoSelection(delegate, reset))
        assertEquals(wrapper.hashCode(), VideoSelection(delegate, reset).hashCode())
        val selection: ExoTrackSelection = wrapper
        selection.onRebuffer()
        selection.onPlayWhenReadyChanged(true)
        assertTrue(selection.shouldCancelChunkLoad(42L, chunk, queue))
        selection.clearTrackExclusions()
        assertEquals(123456L, selection.latestBitrateEstimate)
        assertEquals(3, selection.length())
        selection.onDiscontinuity()
        assertEquals(listOf(
            "onRebuffer", "onPlayWhenReadyChanged", "shouldCancelChunkLoad",
            "clearTrackExclusions", "getLatestBitrateEstimate", "length", "onDiscontinuity", "reset",
        ), calls)
    }
}
