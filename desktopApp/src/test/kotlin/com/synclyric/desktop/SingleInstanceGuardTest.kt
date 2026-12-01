package com.synclyric.desktop

import com.synclyric.desktop.config.SingleInstanceGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SingleInstanceGuardTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `prevents second instance while lock is held and allows reacquire after release`() {
        val lockFile = tempFolder.newFile("synclyric.lock")
        val first = SingleInstanceGuard(lockFile)
        val second = SingleInstanceGuard(lockFile)

        assertTrue(first.tryAcquire())
        assertFalse(second.tryAcquire())

        first.release()
        assertTrue(second.tryAcquire())
        second.release()
    }
}
