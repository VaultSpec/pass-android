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
