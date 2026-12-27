package com.vaultspec.pass

import com.sun.net.httpserver.HttpServer
import com.vaultspec.pass.net.ApiClient
import com.vaultspec.pass.net.ApiClient.ApiException
import java.net.InetSocketAddress
import java.util.Collections
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The older Cloud sign-in calls, through pass-core's transport, against a small local server. */
class ApiClientTest {
    private val seen: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val kept: MutableList<String?> = Collections.synchronizedList(mutableListOf())
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            val body = x.requestBody.readBytes().decodeToString()
            val auth = x.requestHeaders.getFirst("Authorization")
            seen += "${x.requestMethod} ${x.requestURI} ${auth ?: "-"} $body"
            val (status, answer) = when ("${x.requestMethod} ${x.requestURI.path}") {
                "POST /auth/refresh" ->
                    if (body.contains("\"r1\"")) 200 to """{"access_token":"a1","refresh_token":"r2"}"""
                    else 401 to """{"error":"unauthorized","message":"no"}"""
                "GET /attachments/usage" ->
                    if (auth == "Bearer a1") 200 to """{"used":5,"limit":100,"max_file_size":25}""" else 401 to """{"error":"unauthorized","message":"no"}"""
                "PUT /vaults/v/items/i" -> {
                    x.responseHeaders.add("X-Current-Version", "7")
                    409 to """{"error":"version_conflict","message":"Changed elsewhere."}"""
                }
                "DELETE /vaults/v/items/i" -> 204 to ""
                "POST /v1/auth/login" -> 200 to """{"status":"approval_pending","requestId":"q","number":42,"pollToken":"p","expiresAt":"2026-12-28T00:00:00Z"}"""
                "POST /v2/login/approval" ->
                    if (body.contains("\"no-phone\"")) 200 to """{"status":"unavailable"}"""
                    else if (body.contains("\"old-cloud\"")) 404 to """{"error":"not_found","message":"Not here."}"""
                    else 200 to """{"status":"approval_pending","requestId":"q","number":42,"pollToken":"p","expiresAt":"2026-12-28T00:00:00Z","expiresIn":120}"""
                "POST /v2/login/approval/check" -> when {
                    body.contains("\"waiting\"") -> 200 to """{"status":"pending"}"""
                    body.contains("\"denied\"") -> 401 to """{"error":"approval_denied","message":"The sign-in was denied on your phone."}"""
                    else -> 200 to """{"status":"approved"}"""
                }
                "PUT /bucket/f" -> 200 to ""
                "GET /bucket/f" -> 200 to "sealed bytes"
                else -> 404 to """{"error":"not_found","message":"Not here."}"""
            }
            val bytes = answer.toByteArray()
            x.sendResponseHeaders(status, if (status == 204) -1 else bytes.size.toLong())
            if (status != 204) x.responseBody.use { it.write(bytes) } else x.close()
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"

    @After fun stop() = server.stop(0)

    private fun client() = ApiClient(base, base) { kept += it }

    @Test fun cloudSignInAsksThePhone() = runBlocking {
        val login = client().cloudLogin("alex@vaultspec.test", "pw", approval = true) as ApiClient.CloudLogin.ApprovalPending
        assertEquals(42, login.number)
        assertTrue(seen.last().contains("\"approval\":true") && seen.last().contains(" - "))
    }

    @Test fun aVersion2SignInAsksThePhone() = runBlocking {
        val asked = client().cloudAskPhone("l")!!
        assertEquals(42, asked.number)
        // From now, not the server's clock
        assertTrue(java.time.Instant.parse(asked.expiresAt).isAfter(java.time.Instant.now().plusSeconds(100)))
        assertEquals(null, client().cloudAskPhone("no-phone"))
        assertEquals(null, client().cloudAskPhone("old-cloud"))

        assertEquals(false, client().cloudPhoneApproved("waiting", "q", "p"))
        assertEquals(true, client().cloudPhoneApproved("l", "q", "p"))
        try {
            client().cloudPhoneApproved("denied", "q", "p"); fail()
        } catch (e: ApiException) {
            assertEquals("approval_denied", e.code)
            assertEquals("The sign-in was denied on your phone.", e.message)
        }
    }

    @Test fun errorsKeepTheirStatusAndCode() = runBlocking {
        try {
            client().cloudVerify("alex@vaultspec.test", "pw", "123456"); fail()
        } catch (e: ApiException) {
            assertEquals(404, e.status)
            assertEquals("not_found", e.code)
            assertEquals("Not here.", e.message)
        }
        try {
            ApiClient("http://127.0.0.1:9", "http://127.0.0.1:9").cloudRegister("a@b.test", "pw"); fail()
        } catch (e: ApiException) { assertEquals(ApiException.offline.message, e.message) }
    }
}
