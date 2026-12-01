package com.synclyric.protocol

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BleNotificationAckTrackerTest {

    @Test
    fun `completes wait for matching generation and device address`() = runBlocking {
        val tracker = BleNotificationAckTracker()
        val gen = tracker.resetAll()
        val wait = tracker.beginWait(gen, "aa:bb:cc:dd:ee:01")
        assertNotNull(wait)

        assertFalse(tracker.onNotificationSent(gen, "aa:bb:cc:dd:ee:02", 0))
        assertFalse(wait!!.isCompleted)

        assertTrue(tracker.onNotificationSent(gen, "AA:BB:CC:DD:EE:01", 0))
        assertEquals(0, wait.await())
    }

    @Test
    fun `absorbs delayed callback from timed-out packet so next packet wait is not released early`() = runBlocking {
        val tracker = BleNotificationAckTracker()
        val gen = tracker.resetAll()
        val dev = "AA:BB:CC:DD:EE:01"

        val pkt1 = tracker.beginWait(gen, dev)!!
        tracker.onTimeout(gen, dev, pkt1)
        assertTrue(pkt1.isCancelled)

        val pkt2 = tracker.beginWait(gen, dev)!!
        // Delayed ACK arrives for pkt1 -> must be absorbed, leaving pkt2 uncompleted
        assertFalse(tracker.onNotificationSent(gen, dev, 0))
        assertFalse(pkt2.isCompleted)

        // Real ACK for pkt2 completes pkt2
        assertTrue(tracker.onNotificationSent(gen, dev, 0))
        assertEquals(0, pkt2.await())
    }

    @Test
    fun `generation bump isolates stale callbacks from previous gatt server instance`() = runBlocking {
        val tracker = BleNotificationAckTracker()
        val oldGen = tracker.resetAll()
        val newGen = tracker.resetAll()
        val dev = "AA:BB:CC:DD:EE:01"

        val newWait = tracker.beginWait(newGen, dev)!!
        assertFalse(tracker.onNotificationSent(oldGen, dev, 0))
        assertFalse(newWait.isCompleted)

        assertTrue(tracker.onNotificationSent(newGen, dev, 0))
        assertEquals(0, newWait.await())
    }

    @Test
    fun `device disconnect aborts active wait and clears late ack counter`() = runBlocking {
        val tracker = BleNotificationAckTracker()
        val gen = tracker.resetAll()
        val dev = "AA:BB:CC:DD:EE:01"

        val pkt1 = tracker.beginWait(gen, dev)!!
        tracker.onTimeout(gen, dev, pkt1)
        val pkt2 = tracker.beginWait(gen, dev)!!
        tracker.onDeviceDisconnected(gen, dev, failureStatus = -1)
        assertEquals(-1, pkt2.await())

        // Reconnected same device on packet 3 should not have stale late ACK absorbed
        val pkt3 = tracker.beginWait(gen, dev)!!
        assertTrue(tracker.onNotificationSent(gen, dev, 0))
        assertEquals(0, pkt3.await())
    }
}
