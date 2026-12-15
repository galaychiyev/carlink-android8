package com.carlink.usb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbDropDetectorTest {
    @Test
    fun `a normal start with a few drops is not unstable`() {
        val d = UsbDropDetector()
        repeat(5) { assertFalse(d.onDrop(it * 4_000L)) }
        assertFalse(d.isUnstable(20_000))
    }

    @Test
    fun `a drop every five seconds warns once and clears after a quiet minute`() {
        val d = UsbDropDetector()
        val raised = (0 until 12).count { d.onDrop(it * 5_000L) }
        assertEquals(1, raised)
        assertTrue(d.isUnstable(55_000 + 59_000))
        assertFalse(d.isUnstable(55_000 + 61_000))
    }

    @Test
    fun `rare drops never warn`() {
        val d = UsbDropDetector()
        repeat(20) { assertFalse(d.onDrop(it * 30_000L)) }
    }
}
