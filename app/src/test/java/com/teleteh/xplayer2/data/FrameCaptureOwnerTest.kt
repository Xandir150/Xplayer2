package com.teleteh.xplayer2.data

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class FrameCaptureOwnerTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun reopeningTheSameAddressStillRetiresItsOldCapture() {
        val owner = FrameCaptureOwner()
        val old = owner.capture()
        owner.retire()
        val current = owner.capture()
        assertFalse(old.isCurrent())
        assertTrue(current.isCurrent())
        assertFalse(old.publish { error("retired capture cannot publish") })
        assertTrue(current.publish { true })
    }

    @Test fun retirementDuringCompressionCannotReplaceThePriorFileOrLeaveATemporaryFile() {
        val owner = FrameCaptureOwner()
        val capture = owner.capture()
        val files = PosterFiles(File(folder.root, "posters"))
        val target = files.frame("same-address")
        assertTrue(files.write(target) { it.write("prior".toByteArray()); true })
        assertFalse(files.write(target, publish = capture::publish) {
            it.write("candidate".toByteArray())
            owner.retire()
            true
        })
        assertEquals("prior", target.readText())
        assertFalse(File(target.path + ".tmp").exists())
    }

    @Test fun aSuccessfulCaptureCanBeMovedWithItsFilmBeforeTheNextSource() {
        val owner = FrameCaptureOwner()
        val old = owner.capture()
        val files = PosterFiles(File(folder.root, "posters"))
        val target = files.frame("same-address")
        assertTrue(files.write(target, publish = old::publish) { it.write("old".toByteArray()); true })
        owner.retire()
        files.move("same-address", "previous")
        val fresh = owner.capture()
        assertTrue(files.write(target, publish = fresh::publish) { it.write("new".toByteArray()); true })
        assertFalse(files.write(target, publish = old::publish) { it.write("late".toByteArray()); true })
        assertEquals("old", files.find("previous")?.readText())
        assertEquals("new", files.find("same-address")?.readText())
    }

    @Test fun retirementAndTheAtomicRenameHaveOneOrder() {
        val owner = FrameCaptureOwner()
        val capture = owner.capture()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val retiring = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val publish = pool.submit<Boolean> {
                capture.publish {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    true
                }
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val retire = pool.submit {
                retiring.countDown()
                owner.retire()
            }
            assertTrue(retiring.await(5, TimeUnit.SECONDS))
            // Retirement cannot invalidate the token midway through the already-linearized rename.
            assertTrue(capture.isCurrent())
            release.countDown()
            assertTrue(publish.get(5, TimeUnit.SECONDS))
            retire.get(5, TimeUnit.SECONDS)
            assertFalse(capture.isCurrent())
            assertFalse(capture.publish { error("retirement wins the next publication") })
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }
}
