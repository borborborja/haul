package com.bor_devs.shoplist

import com.bor_devs.shoplist.data.prefs.ListScope
import com.bor_devs.shoplist.data.remote.DirectoryList
import com.bor_devs.shoplist.data.remote.ListDirectory
import com.bor_devs.shoplist.data.remote.PbException
import com.bor_devs.shoplist.data.remote.PocketBaseClient
import com.bor_devs.shoplist.data.repo.RemovalPlan
import com.bor_devs.shoplist.data.repo.edited
import com.bor_devs.shoplist.data.repo.mergeDirectory
import com.bor_devs.shoplist.data.repo.removedListIds
import com.bor_devs.shoplist.domain.SavedList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class ListDirectoryTest {
    private val saved = SavedList("a", "Casa", "🥕", recordId = "r1")
    private val member = DirectoryList("r1", "m1", "admin", "Casa nova", "🍝")
    private val guest = DirectoryList("g", "mg", "guest")
    private val directory = ListDirectory("me", listOf(member, guest), listOf("r2"))
    private val target = ListScope("https://example.test", "me", "a", "r1")

    @Test fun onlyConfirmedRemovalsAffectLinkedListsAndAllTheirDuplicates() {
        val lists = listOf(saved, saved.copy(id = "b", recordId = "r2"), SavedList("c", code = "TOKEN", recordId = "r2", role = "guest"),
            saved.copy(id = "d", recordId = "r2", isLocal = true), saved.copy(id = "e", recordId = "r2", autoSync = false),
            SavedList("f", "Nom local"))
        assertTrue(removedListIds(lists, emptySet()).isEmpty())
        assertEquals(setOf("b", "c"), removedListIds(lists, directory.removed.toSet()))
        assertEquals(lists, mergeDirectory(lists, "a", ListDirectory("me", emptyList(), emptyList()), true) { error("addition") })
    }

    @Test fun onlyAValidatedAdminOfThatListCanRequestGlobalRemoval() {
        val plan = RemovalPlan(target, false, true, member)
        assertTrue(plan.canDeleteEveryone)
        assertTrue(plan.copy(access = member.copy(role = "owner")).canDeleteEveryone)
        assertFalse(plan.copy(access = null).canDeleteEveryone)
        assertFalse(plan.copy(access = member.copy(role = "guest")).canDeleteEveryone)
        assertFalse(plan.copy(access = member.copy(id = "other")).canDeleteEveryone)
        assertFalse(plan.copy(access = member.copy(membershipId = "")).canDeleteEveryone)
        assertFalse(plan.copy(local = true).canDeleteEveryone)
    }

    @Test fun accountAndDirectoryAreValidatedAsOneBeforeApplyingRemovals() {
        assertEquals(directory, directory.validated("me"))
        for (invalid in listOf(directory.copy(userId = "another"), directory.copy(removed = listOf("r1")),
            directory.copy(removed = listOf("")), directory.copy(lists = listOf(member, member)),
            directory.copy(lists = listOf(member.copy(membershipId = ""))),
            directory.copy(lists = listOf(member.copy(role = "unknown"))))) {
            assertThrows(IllegalArgumentException::class.java) { invalid.validated("me") }
        }
    }

    @Test fun inactiveNamesAndEmojisRefreshButPendingFieldsAndTheActiveStreamWin() {
        val edited = saved.edited("Casa", "🍎")
        assertTrue(edited.pendingEmoji)
        assertFalse(edited.pendingName)
        val restored = mergeDirectory(listOf(edited), "another", directory, true) { error("duplicate") }.single()
        assertEquals("🍎", restored.emoji)
        assertEquals("Casa nova", restored.name)
        assertEquals("admin", restored.role)
        assertEquals("🍝", mergeDirectory(listOf(saved), "another", directory, true) { "" }.single().emoji)
        assertEquals("🥕", mergeDirectory(listOf(saved), "a", directory, true) { "" }.single().emoji)
        val local = SavedList("l").edited(null, "🍎")
        assertFalse(local.pendingName || local.pendingEmoji)
        assertEquals("🍎", local.emoji)
    }

    @Test fun linkGuestsAreNotDiscoveredOrReusedAsAdminTokens() {
        assertTrue(mergeDirectory(emptyList(), "", directory, false) { "new" }.isEmpty())
        val addition = mergeDirectory(emptyList(), "", directory, true) { "new" }.single()
        assertEquals("r1", addition.recordId)
        assertEquals("🍝", addition.emoji)
        val upgraded = mergeDirectory(listOf(saved.copy(role = "guest", code = "private")), "a", directory, true) { "" }.single()
        assertNull(upgraded.code)
        assertEquals("admin", upgraded.role)
    }

    private fun client(respond: (Request) -> Pair<Int, String>): PocketBaseClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("session", request.header("Authorization"))
            val (code, body) = respond(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("Response").body(body.toResponseBody()).build()
        }.build()
        return PocketBaseClient(http, Json).apply {
            setBaseUrl(target.server)
            setToken("session")
        }
    }

    private fun Request.readBody() = Json.parseToJsonElement(Buffer().apply { requireNotNull(body).writeTo(this) }.readUtf8()).jsonObject

    @Test fun anOldServerOrPermissionErrorCannotConfirmRemoval() = runTest {
        assertNull(client { 404 to "{}" }.listDirectory("me"))
        assertNull(client { 200 to "<!doctype html><html></html>" }.listDirectory("me"))
        val refused = runCatching { client { 403 to "{}" }.listDirectory("me") }
        assertEquals(403, (refused.exceptionOrNull() as PbException).status)
        val wrongUser = client { 200 to """{"userId":"no","lists":[],"removed":["r1"]}""" }
        assertTrue(runCatching { wrongUser.listDirectory("me") }.isFailure)
    }

    @Test fun deleteChecksUserListAndScopeOnTheReceipt() = runTest {
        val api = client { request ->
            assertEquals("/api/shoplist/lists/r1/remove", request.url.encodedPath)
            assertEquals("POST", request.method)
            assertEquals("m1", request.readBody().getValue("membershipId").jsonPrimitive.content)
            assertEquals("me", request.readBody().getValue("scope").jsonPrimitive.content)
            200 to """{"id":"r1","userId":"me","scope":"me"}"""
        }
        api.removeList("r1", "me", "m1", false)
        for (bad in listOf("""{"id":"r1","userId":"me","scope":"me"}""",
            """{"id":"r1","userId":"other","scope":"everyone"}""", """{"id":"r2","userId":"me","scope":"everyone"}""")) {
            assertTrue(runCatching { client { 200 to bad }.removeList("r1", "me", "m1", true) }.isFailure)
        }
    }

    @Test fun onlyModifiedDetailsAreSentAndOldServersKeepUnrelatedData() = runTest {
        val patch = buildJsonObject { put("emoji", "☕") }
        val server = client { req ->
            assertEquals("/api/shoplist/lists/r1/details", req.url.encodedPath)
            assertEquals("PATCH", req.method)
            assertEquals(patch, req.readBody())
            200 to """{"id":"r1","data":{"emoji":"☕"}}"""
        }
        server.editListDetails("r1", patch)
        val calls = mutableListOf<String>()
        val old = client { req ->
            calls.add(req.method)
            when {
                req.url.encodedPath.endsWith("/details") -> 405 to "{}"
                req.method == "GET" -> 200 to """{"id":"r1","data":{"other":5,"listName":"Nova"}}"""
                else -> {
                    assertEquals(Json.parseToJsonElement("""{"other":5,"listName":"Nova","emoji":"☕"}"""), req.readBody()["data"])
                    200 to """{"id":"r1","data":{"emoji":"☕"}}"""
                }
            }
        }
        old.editListDetails("r1", patch)
        assertEquals(listOf("PATCH", "GET", "PATCH"), calls)
    }

    @Test fun onlyBackgroundReconnectionUsesTheLegacyRestoreFlag() = runTest {
        val api = client { req ->
            val restore = req.readBody()["restore"]?.jsonPrimitive?.content == "true"
            if (restore) 200 to """{"id":"r1","userId":"me","removed":true}""" else 200 to """{"id":"r1"}"""
        }
        assertTrue(api.joinList("CODE", restore = true).removed)
        assertFalse(api.joinList("CODE").removed)
    }
}
