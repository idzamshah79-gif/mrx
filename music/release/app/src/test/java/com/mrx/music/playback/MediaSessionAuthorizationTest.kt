package com.mrx.music.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSessionAuthorizationTest {

    @Test
    fun `own app and system media controllers are allowed`() {
        assertTrue(isControllerAllowed("com.mrx.music", "com.mrx.music", false, false, false))
        assertTrue(isControllerAllowed("com.android.systemui", "com.mrx.music", false, false, false))
        assertTrue(isControllerAllowed("com.google.android.projection.gearhead", "com.mrx.music", false, false, false))
    }

    @Test
    fun `automotive and trusted controllers keep working`() {
        assertTrue(isControllerAllowed("vendor.car", "com.mrx.music", false, true, false))
        assertTrue(isControllerAllowed("vendor.companion", "com.mrx.music", false, false, true))
        assertTrue(isControllerAllowed("vendor.trusted", "com.mrx.music", true, false, false))
    }

    @Test
    fun `an unknown third-party app is rejected`() {
        assertFalse(isControllerAllowed("com.example.malware", "com.mrx.music", false, false, false))
    }
}
