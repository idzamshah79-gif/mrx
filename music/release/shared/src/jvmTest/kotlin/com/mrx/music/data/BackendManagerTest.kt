package com.mrx.music.data

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackendManagerTest {
    private lateinit var primary: MockWebServer
    private lateinit var secondary: MockWebServer

    @BeforeTest
    fun setUp() {
        primary = MockWebServer()
        secondary = MockWebServer()
        primary.start()
        secondary.start()
    }

    @AfterTest
    fun tearDown() {
        primary.shutdown()
        secondary.shutdown()
        BackendManager.configure(BackendManager.DEFAULT_RENDER_URL)
    }

    @Test
    fun enforcesHttpsForNonLoopbackProductionUrls() {
        assertEquals(null, BackendManager.sanitizeEndpointUrl("http://mrx-music-rust-backend.onrender.com"))
        assertEquals(
            BackendManager.DEFAULT_RENDER_URL,
            BackendManager.sanitizeEndpointUrl("${BackendManager.DEFAULT_RENDER_URL}/"),
        )
        assertEquals(
            "http://127.0.0.1:${primary.port}",
            BackendManager.sanitizeEndpointUrl(
                "http://127.0.0.1:${primary.port}",
                allowLocalhostHttp = true,
            ),
        )
    }

    @Test
    fun retries5xxWithSameIdempotencyKeyAndUpdatesOnlineStatus() = runBlocking {
        BackendManager.configure(
            primaryUrl = primary.url("/").toString(),
            failoverEnabled = false,
            allowLocalhostHttp = true,
        )
        primary.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":"overloaded"}"""))
        primary.enqueue(MockResponse().setResponseCode(200).setBody("""{"accepted":true}"""))

        val resp = BackendManager.postJson(
            path = "/api/v1/streak/check-in",
            jsonBody = """{"clientId":"c1","sessionId":"s1","listenedSeconds":60}""",
            idempotencyKey = "idem-123",
            maxAttempts = 2,
            initialBackoffMs = 0L,
        )

        assertEquals(200, resp.code)
        val req1 = primary.takeRequest()
        val req2 = primary.takeRequest()
        assertEquals("idem-123", req1.getHeader("Idempotency-Key"))
        assertEquals("idem-123", req2.getHeader("Idempotency-Key"))
        assertEquals(BackendManager.BackendHealth.ONLINE, BackendManager.status.value.health)
    }

    @Test
    fun neverRetriesOrFailsOverOn400_401_403_422() = runBlocking {
        BackendManager.configure(
            primaryUrl = primary.url("/").toString(),
            secondaryUrl = secondary.url("/").toString(),
            failoverEnabled = true,
            allowLocalhostHttp = true,
        )
        for (status in listOf(400, 401, 403, 422)) {
            primary.enqueue(MockResponse().setResponseCode(status).setBody("""{"error":"rejected"}"""))
            val ex = assertFailsWith<BackendManager.BackendHttpException> {
                BackendManager.postJson(
                    path = "/api/parties",
                    jsonBody = """{}""",
                    maxAttempts = 3,
                    initialBackoffMs = 0L,
                )
            }
            assertEquals(status, ex.statusCode)
        }
        assertEquals(4, primary.requestCount)
        assertEquals(0, secondary.requestCount)
    }

    @Test
    fun healthProbeParsesRustIdentityAndSetsOfflineWhenUnreachable() = runBlocking {
        val url = primary.url("/").toString()
        BackendManager.configure(
            primaryUrl = url,
            failoverEnabled = false,
            allowLocalhostHttp = true,
        )
        primary.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"status":"ok","backend":"rust","backendId":"render-rust-testing","role":"render-only","version":"1.10.1","apiVersion":"v1","databaseConfigured":false,"databaseHealthy":true}""",
            ),
        )
        assertTrue(BackendManager.probeHealth())
        val status = BackendManager.status.value
        assertEquals("rust", status.identity?.backend)
        assertEquals("render-only", status.identity?.role)
        assertFalse(status.usingSecondary)

        primary.enqueue(MockResponse().setResponseCode(502))
        assertFalse(BackendManager.probeHealth())
        assertEquals(BackendManager.BackendHealth.OFFLINE, BackendManager.status.value.health)
    }
}
