package com.vaultspec.pass

import com.sun.net.httpserver.HttpServer
import com.vaultspec.pass.crypto.VSPOrg
import com.vaultspec.pass.net.ApiClient
import com.vaultspec.pass.net.ApiClient.ApiException
import java.net.InetSocketAddress
import java.util.Collections
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** ApiClient's typed calls, through pass-core's transport, against a small local server. */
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

    private fun client(refresh: String?) = ApiClient(base, base, refresh) { kept += it }

    @Test fun signedInCallsRefreshFirstAndKeepTheNewToken() = runBlocking {
        val api = client("r1")
        val usage = api.storageUsage()
        assertEquals(5L, usage.used)
        assertEquals(listOf<String?>("r2"), kept)
        assertEquals("r2", api.refreshToken)
        api.deleteItem("v", "i", 3)
        assertTrue(seen.last().startsWith("DELETE /vaults/v/items/i?expected_version=3 Bearer a1"))
    }

    @Test fun errorsKeepTheirStatusCodeAndVersion() = runBlocking {
        val api = client("r1")
        try {
            api.putItem("v", "i", VSPOrg.SealedItem(1, n = "n", c = "c"), expectedVersion = 3)
            fail()
        } catch (e: ApiException) {
            assertEquals(409, e.status)
            assertEquals("version_conflict", e.code)
            assertEquals("Changed elsewhere.", e.message)
            assertEquals(7, e.currentVersion)
        }
    }

    @Test fun aRefusedRefreshSignsOut() = runBlocking {
        val api = client("old")
        try { api.storageUsage(); fail() } catch (e: ApiException) { assertEquals(ApiException.signedOut.message, e.message) }
        assertNull(api.refreshToken)
        assertEquals(listOf<String?>(null), kept)
    }

    @Test fun cloudAndStorage() = runBlocking {
        val api = client(null)
        val login = api.cloudLogin("alex@vaultspec.test", "pw", approval = true) as ApiClient.CloudLogin.ApprovalPending
        assertEquals(42, login.number)
        assertTrue(seen.last().contains("\"approval\":true") && seen.last().contains(" - "))
        api.upload("$base/bucket/f", mapOf("Content-Type" to "application/octet-stream"), "sealed bytes".toByteArray())
        assertTrue(seen.last().startsWith("PUT /bucket/f - sealed bytes"))
        assertArrayEquals("sealed bytes".toByteArray(), api.download("$base/bucket/f"))
        try {
            ApiClient("http://127.0.0.1:9", "http://127.0.0.1:9", null) {}.storageUsage(); fail()
        } catch (e: ApiException) { assertEquals(ApiException.signedOut.message, e.message) }
        try {
            ApiClient("http://127.0.0.1:9", "http://127.0.0.1:9", "r") {}.storageUsage(); fail()
        } catch (e: ApiException) { assertEquals(ApiException.offline.message, e.message) }
    }
}
