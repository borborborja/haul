package com.bor_devs.shoplist

import com.bor_devs.shoplist.data.remote.PbException
import com.bor_devs.shoplist.data.remote.PocketBaseClient
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PocketBaseClientTest {
    @Test fun v113HtmlFallbackIsDetectedOnceAndStillLoadsItems() = runTest {
        val probes = AtomicInteger()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            val body = when {
                path.endsWith("/sync") -> { probes.incrementAndGet(); "<!doctype html>\n<html></html>" }
                path.endsWith("/records/list1") -> """{"id":"list1"}"""
                path.contains("shopping_items") -> """{"items":[{"id":"milk","list":"list1","quantity":"2 L"}]}"""
                else -> """{"items":[]}"""
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        val client = PocketBaseClient(http, Json)
        client.setBaseUrl("https://example.test")
        repeat(2) {
            val result = client.getListChanges("list1", "")
            assertTrue(result.full)
            assertEquals("2 L", result.items.single().quantity)
            assertEquals(15, client.createBatchSize)
        }
        assertEquals(1, probes.get())
    }

    @Test fun catalogUsesOneAuthenticatedRequestAndPreservesTheBatchFailureStatus() = runTest {
        val calls = AtomicInteger()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            assertEquals("/api/batch", req.url.encodedPath)
            assertEquals("session", req.header("Authorization"))
            val ok = calls.incrementAndGet() == 1
            val body = if (ok) """[{"body":{"list":"one","id":"a"}},{"body":{"list":"one","id":"b"}}]"""
                else """{"data":{"requests":{"1":{"response":{"status":429}}}}}"""
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                .code(if (ok) 200 else 400).message("Response").body(body.toResponseBody()).build()
        }.build()
        val client = PocketBaseClient(http, Json)
        client.setBaseUrl("https://example.test")
        client.setToken("session")
        val rows = listOf("a","b").map { id ->
            id to JsonObject(mapOf("name" to JsonPrimitive(id), "category_key" to JsonPrimitive("other")))
        }
        client.createCatalogBatch("one", rows, client.endpoint)
        assertEquals(1, calls.get())
        val result = runCatching { client.createCatalogBatch("one", rows, client.endpoint) }
        assertEquals(429, (result.exceptionOrNull() as PbException).status)
        assertEquals(2, calls.get())
    }

    @Test fun permissionFailureDoesNotFallBackOrClearItems() = runTest {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            check(chain.request().url.encodedPath.endsWith("/sync"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(403).message("Forbidden").body("{}".toResponseBody()).build()
        }.build()
        val client = PocketBaseClient(http, Json)
        client.setBaseUrl("https://example.test")
        val error = runCatching { client.getListChanges("list1", "") }.exceptionOrNull()
        assertEquals(403, (error as PbException).status)
    }

    @Test fun switchingServerDropsThePreviousToken() {
        val client = PocketBaseClient(OkHttpClient(), Json)
        client.setBaseUrl("https://example.test")
        client.setToken("old-session")
        client.setBaseUrl("https://example.test/")
        assertEquals("old-session", client.token)
        client.setBaseUrl("https://other.example.test")
        assertEquals(null, client.token)
    }

    @Test fun readsEveryPageEvenWithUnknownTotals() = runTest {
        val requested = mutableListOf<Int>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val page = chain.request().url.queryParameter("page")!!.toInt()
            requested.add(page)
            val count = if (page == 1) 500 else if (page == 2) 2 else 0
            val items = (0 until count).joinToString(",") { "{\"id\":\"${page}_$it\",\"name\":\"Product $it\"}" }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body("{\"page\":$page,\"perPage\":500,\"totalItems\":-1,\"totalPages\":-1,\"items\":[$items]}".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val client = PocketBaseClient(http, Json { ignoreUnknownKeys = true })
        client.setBaseUrl("https://example.test")
        val items = client.getItems("testlist")
        assertEquals(listOf(1, 2), requested)
        assertEquals(502, items.size)
        assertTrue(items.any { it.id == "2_1" })
    }

    @Test fun exactFullPageFetchesOneEmptyPageAndStops() = runTest {
        var calls = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            val items = if (calls == 1) (0 until 500).joinToString(",") { "{\"id\":\"$it\"}" } else ""
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body("{\"items\":[$items]}".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val client = PocketBaseClient(http, Json { ignoreUnknownKeys = true })
        client.setBaseUrl("https://example.test")
        assertEquals(500, client.getItems("list").size)
        assertEquals(2, calls)
    }
}
