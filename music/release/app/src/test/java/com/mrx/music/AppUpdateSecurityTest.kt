package com.mrx.music

import com.mrx.music.data.AppUpdateChecker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateSecurityTest {

    @Test
    fun `hasCompatibleSigner allows matching digest and rejects mismatched or empty candidate signers`() {
        val installed = listOf("a1b2c3d4")
        assertTrue(AppUpdateChecker.hasCompatibleSigner(listOf("A1B2C3D4"), installed))
        assertFalse(AppUpdateChecker.hasCompatibleSigner(listOf("deadbeef"), installed))
        assertFalse(AppUpdateChecker.hasCompatibleSigner(emptyList(), installed))
        // Unsigned local dev builds without an installed cert baseline allow fallback check
        assertTrue(AppUpdateChecker.hasCompatibleSigner(emptyList(), emptyList()))
    }
}
