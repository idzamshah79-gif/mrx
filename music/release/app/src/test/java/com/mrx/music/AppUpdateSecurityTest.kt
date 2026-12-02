package com.mrx.music

import com.mrx.music.data.AppUpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test
    fun `parseBackendUpdatePayload reads Go backend v1 schema and enforces package match`() {
        val payload = """
            {
              "packageId": "com.mrx.music",
              "latestVersionName": "1.10.2",
              "latestVersionCode": 44,
              "minSupportedVersionCode": 44,
              "releaseNotes": "Bug fixes and updater hardening",
              "apkDownloadUrl": "https://github.com/idzamshah79-gif/mrx/releases/download/v1.10.2/MrxMusic-v1.10.2.apk",
              "apkFileSize": 91234567,
              "apkSha256": "${"a".repeat(64)}",
              "requiredUpdate": false,
              "releasesUrl": "https://github.com/idzamshah79-gif/mrx/releases"
            }
        """.trimIndent()

        val parsed = AppUpdateChecker.parseBackendUpdatePayload(
            rawJson = payload,
            currentVersionName = "1.10.1",
            currentVersionCode = 43,
            expectedPackageId = "com.mrx.music",
        )
        assertNotNull(parsed)
        assertEquals("1.10.2", parsed!!.version)
        assertEquals(44, parsed.versionCode)
        assertTrue(parsed.isRequired)
        assertEquals("a".repeat(64), parsed.apkSha256)
        assertEquals(91234567L, parsed.apkSize)

        val wrongPkg = AppUpdateChecker.parseBackendUpdatePayload(
            rawJson = payload,
            currentVersionName = "1.10.1",
            currentVersionCode = 43,
            expectedPackageId = "com.dev.mrx.music",
        )
        assertNull(wrongPkg)
    }
}
