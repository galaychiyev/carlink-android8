package com.carlink.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {
    @Test
    fun `versions are compared as numbers`() {
        assertTrue(isNewerVersion("v1.2.0", "1.1.0"))
        assertTrue(isNewerVersion("1.10.0", "1.9.0"))
        assertTrue(isNewerVersion("1.1.1", "1.1"))
        assertFalse(isNewerVersion("1.1.0", "1.1.0"))
        assertFalse(isNewerVersion("1.1", "1.1.0"))
        assertFalse(isNewerVersion("1.0.9", "1.1.0"))
    }

    @Test
    fun `release notes lose markdown and the install section`() {
        val md = "## Install\n\nDownload `x.apk`\n\n## New\n\n- **Night mode** works\n"
        assertEquals("New\n• Night mode works", cleanReleaseNotes(md))
    }
}
