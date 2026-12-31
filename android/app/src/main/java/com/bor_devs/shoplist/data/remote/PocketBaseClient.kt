package com.bor_devs.shoplist.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

class PbException(val status: Int, message: String, val bodyText: String = "") : Exception(message) {
    val isNotFound get() = status == 404
    val isConflict get() = status == 409
}

/**
 * A thin PocketBase REST client. The base URL and auth token are mutable at
 * runtime (server wizard / login / guest session), mirroring the JS SDK's
 * `reinitializePocketBase` + `authStore`.
 */
@Singleton
class PocketBaseClient @Inject constructor(
    private val http: OkHttpClient,
    val json: Json,
) {
    // Snapshot the origin and its credentials together, before dispatching
    // to the IO pool. A server change must never retarget an in-flight write.
    internal data class Endpoint(val baseUrl: String, val token: String?)
    @Volatile internal var endpoint = Endpoint("", null)
        private set
    val baseUrl get() = endpoint.baseUrl
    val token get() = endpoint.token

    val hasServer: Boolean get() = baseUrl.isNotBlank()

    @Volatile private var legacyOrigin: String? = null
    @Volatile private var legacyPresence: String? = null
    val createBatchSize: Int get() = if (legacyOrigin == baseUrl) 15 else 100
    internal val createWindowLimit: Int get() = if (legacyOrigin == baseUrl) 20 else 120

    @Synchronized fun setBaseUrl(url: String) {
        val clean = url.trim().trimEnd('/')
        if (clean != baseUrl) endpoint = Endpoint(clean, null)
        legacyOrigin = null
        legacyPresence = null
    }
    @Synchronized fun setToken(t: String?) { endpoint = endpoint.copy(token = t) }

    private val jsonMedia = "application/json".toMediaType()

    // ---- Custom /api/shoplist routes ----

    suspend fun health(serverOverride: String? = null): Boolean = try {
        val base = (serverOverride ?: baseUrl).trim().trimEnd('/')
        decode<HealthResponse>(rawGet("$base/api/shoplist/health", auth = false)).status == "ok"
    } catch (_: Exception) {
        false
    }

    suspend fun capabilities(): HealthResponse = decode(request("GET", "/api/shoplist/health", auth = false))

    suspend fun catalogRequest(method: String, path: String, body: JsonElement?, origin: String, authToken: String?): JsonObject =
        withContext(Dispatchers.IO) {
            val text = execute(method, origin + path, body, true, authToken)
            if (text.isBlank()) JsonObject(emptyMap()) else json.decodeFromString<JsonObject>(text)
        }

    suspend fun createGuest(): AuthResponse =
        decode(request("POST", "/api/shoplist/guests", auth = false))

    suspend fun authRefresh(collection: String): AuthResponse =
        decode(request("POST", "/api/collections/$collection/auth-refresh"))

    suspend fun authWithPassword(identity: String, password: String): AuthResponse =
        decode(request("POST", "/api/collections/users/auth-with-password", buildJsonObject {
            put("identity", identity); put("password", password)
        }, auth = false))

    // Create a real account directly (used by the require_account wall) then sign in.
    suspend fun register(email: String, password: String): AuthResponse {
        request("POST", "/api/collections/users/records", buildJsonObject {
            put("email", email); put("password", password); put("passwordConfirm", password)
            put("account_type", "account"); put("display_name", email.substringBefore("@"))
        }, auth = false)
        return authWithPassword(email, password)
    }

    suspend fun claimAccount(email: String, password: String): AuthResponse =
        decode(request("POST", "/api/shoplist/account/claim", buildJsonObject {
            put("email", email); put("password", password)
        }))

    suspend fun createList(name: String): ListApiResponse =
        decode(request("POST", "/api/shoplist/lists", buildJsonObject { put("name", name) }))

    suspend fun joinList(code: String, restore: Boolean = false): ListApiResponse =
        decode(request("POST", "/api/shoplist/lists/join", buildJsonObject {
            put("code", code)
            if (restore) put("restore", true)
        }))

    suspend fun rotateCode(listId: String): RotateCodeResponse =
        decode(request("POST", "/api/shoplist/lists/$listId/rotate-code", JsonObject(emptyMap())))

    suspend fun presence(listId: String, userId: String, code: String?): List<PresenceDto> {
        val origin = baseUrl
        val path = "/api/shoplist/lists/$listId/presence"
        if (legacyPresence != origin) {
            try { return decode(request("POST", path)) }
            catch (e: PbException) {
                if (e.status !in listOf(404, 405) || origin != baseUrl) throw e
                legacyPresence = origin
            }
        }
        if (code != null) request("PATCH", "/api/collections/users/records/$userId", buildJsonObject {
            put("current_list", code)
            put("last_active_at", java.time.Instant.now().toString())
        })
        return decode(request("GET", path))
    }

    /** Never treat a network or permission failure as an empty list. */
    suspend fun getListChanges(id: String, cursor: String): ListChanges {
        val origin = baseUrl
        if (legacyOrigin != origin) {
            val suffix = if (cursor.isEmpty()) "" else "?since=" + enc(cursor)
            try {
                val raw = request("GET", "/api/shoplist/lists/$id/sync$suffix")
                // v1.13's SPA handler serves index.html with HTTP 200 on
                // unknown GETs. Invalid JSON and permission errors still fail.
                if (raw.trimStart().startsWith("<!doctype html", ignoreCase = true)) {
                    check(origin == baseUrl)
                    legacyOrigin = origin
                } else {
                    val changes = decode<ListChanges>(raw)
                    check(changes.cursor.isNotEmpty() && (cursor.isNotEmpty() || changes.full))
                    return changes.checkList(id)
                }
            } catch (e: PbException) {
                if (!e.isNotFound || origin != baseUrl) throw e
                legacyOrigin = origin
            }
        }
        return coroutineScope {
            val meta = async { getList(id) }
            val items = async { getItems(id) }
            val categories = async { getListCategories(id) }
            val products = async { getListItems(id) }
            val disabledProducts = async { getListDisabledProducts(id) }
            val disabledCategories = async { getListDisabledCategories(id) }
            ListChanges(true, "", meta.await(), items.await(), emptyList(), ListCatalog(
                categories.await(), products.await(), disabledProducts.await(), disabledCategories.await(),
            )).checkList(id)
        }
    }

    private fun ListChanges.checkList(id: String): ListChanges {
        check(list.id == id && (!full || catalog != null) && items.all { it.list == id && it.id.isNotBlank() } &&
            (catalog == null || (catalog.categories.all { it.list == id } && catalog.products.all { it.list == id } &&
                catalog.disabledProducts.all { it.list == id } && catalog.disabledCategories.all { it.list == id }))) {
            "Invalid list snapshot"
        }
        return this
    }

    // ---- Public link sharing (owner-only management) ----

    suspend fun getShare(listId: String): ShareResponse =
        decode(request("GET", "/api/shoplist/lists/$listId/share"))

    suspend fun setShare(listId: String, mode: String, rotate: Boolean = false): ShareResponse =
        decode(request("POST", "/api/shoplist/lists/$listId/share", buildJsonObject {
            put("mode", mode); put("rotate", rotate)
        }))

    suspend fun revokeShare(listId: String) {
        request("POST", "/api/shoplist/lists/$listId/share/revoke", JsonObject(emptyMap()))
    }

    // ---- Link-based membership ----

    suspend fun joinByToken(token: String): JoinResponse =
        decode(request("POST", "/api/shoplist/join/$token", JsonObject(emptyMap())))

    suspend fun addAdmin(listId: String, email: String): AddAdminResponse =
        decode(request("POST", "/api/shoplist/lists/$listId/admins", buildJsonObject { put("email", email) }))

    suspend fun adminLink(listId: String): AdminLinkResponse =
        decode(request("POST", "/api/shoplist/lists/$listId/admin-link", JsonObject(emptyMap())))

    suspend fun listMembers(listId: String): List<MemberDto> =
        decode(request("GET", "/api/shoplist/lists/$listId/members"))

    suspend fun listInvites(): List<InviteDto> =
        decode(request("GET", "/api/shoplist/invites"))

    suspend fun acceptInvite(id: String) {
        request("POST", "/api/shoplist/invites/$id/accept", JsonObject(emptyMap()))
    }

    suspend fun declineInvite(id: String) {
        request("POST", "/api/shoplist/invites/$id/decline", JsonObject(emptyMap()))
    }

    suspend fun removeMember(listId: String, userId: String) {
        request("DELETE", "/api/shoplist/lists/$listId/members/$userId")
    }

    // ---- Public (guest) list ops, gated by the link mode server-side ----

    suspend fun publicSnapshot(token: String): PublicSnapshot =
        decode(request("GET", "/api/shoplist/public/$token"))

    suspend fun publicCheck(token: String, itemId: String, checked: Boolean, displayName: String = "") {
        request("POST", "/api/shoplist/public/$token/items/$itemId/check", buildJsonObject { put("checked", checked); put("displayName", displayName) })
    }

    suspend fun publicAdd(token: String, name: String, category: String, displayName: String = "", quantity: String = "", note: String = "") {
        request("POST", "/api/shoplist/public/$token/items", buildJsonObject { put("name", name); put("category", category); put("displayName", displayName); put("quantity", quantity); put("note", note) })
    }

    suspend fun publicRemove(token: String, itemId: String) {
        request("DELETE", "/api/shoplist/public/$token/items/$itemId")
    }

    // ---- Avatar (multipart upload + color) ----

    suspend fun uploadAvatar(userId: String, bytes: ByteArray, filename: String, mime: String): UserRecord {
        val target = endpoint
        return withContext(Dispatchers.IO) {
            if (target.baseUrl.isBlank()) throw PbException(0, "No server configured")
            val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("avatar", filename, bytes.toRequestBody(mime.toMediaType()))
                .build()
            val builder = Request.Builder().url("${target.baseUrl}/api/collections/users/records/$userId").patch(multipart)
            target.token?.let { builder.header("Authorization", it) }
            http.newCall(builder.build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw PbException(resp.code, "HTTP ${resp.code}", text)
                json.decodeFromString(text)
            }
        }

    }

    suspend fun setAvatarColor(userId: String, color: String): UserRecord =
        decode(request("PATCH", "/api/collections/users/records/$userId", buildJsonObject { put("avatar_color", color) }))

    // ---- Collection CRUD ----

    suspend fun getItem(id: String): ItemRecord =
        decode(request("GET", "/api/collections/shopping_items/records/$id"))

    suspend fun getItems(listId: String): List<ItemRecord> =
        listRecords<ItemRecord>("shopping_items", filter = "list = \"$listId\"", sort = "-created").items

    suspend fun getList(listId: String): ListRecord =
        decode(request("GET", "/api/collections/shopping_lists/records/$listId"))

    suspend fun updateListData(listId: String, data: JsonObject): ListRecord =
        decode(request("PATCH", "/api/collections/shopping_lists/records/$listId", buildJsonObject {
            put("data", data)
        }))

    suspend fun getListCategories(listId: String): List<CategoryRecord> =
        listRecords<CategoryRecord>("list_categories", filter = "list = \"$listId\"").items

    suspend fun getListItems(listId: String): List<ListItemRecord> =
        listRecords<ListItemRecord>("list_items", filter = "list = \"$listId\"").items

    suspend fun getCatalogCategories(): List<CatalogCategoryRecord> =
        listRecords<CatalogCategoryRecord>("catalog_categories", filter = "hidden = false", sort = "order").items

    suspend fun getCatalogItems(): List<CatalogItemRecord> =
        listRecords<CatalogItemRecord>("catalog_items", filter = "hidden = false", expand = "category").items

    suspend fun getAppConfig(): List<AppConfigRecord> =
        listRecords<AppConfigRecord>("app_config").items

    suspend fun getMyListMemberships(userId: String): List<ListMemberRecord> =
        listRecords<ListMemberRecord>("list_members", filter = "user = \"$userId\"", expand = "list").items

    /** Older servers either return 404 or serve their web app for unknown GETs. */
    suspend fun listDirectory(userId: String): ListDirectory? {
        val body = try {
            request("GET", "/api/shoplist/lists/mine")
        } catch (e: PbException) {
            if (e.status == 404 || e.status == 405) return null
            throw e
        }
        if (body.trimStart().startsWith("<!doctype html", ignoreCase = true)) return null
        return decode<ListDirectory>(body).validated(userId)
    }

    suspend fun removeList(listId: String, userId: String, membershipId: String, everyone: Boolean) {
        val removal = if (everyone) "everyone" else "me"
        val receipt = decode<RemovalReceipt>(request("POST", "/api/shoplist/lists/$listId/remove", buildJsonObject {
            put("scope", removal)
            put("membershipId", membershipId)
        }))
        check(receipt.id == listId && receipt.userId == userId && receipt.scope == removal)
    }

    suspend fun editListDetails(id: String, patch: JsonObject): ListRecord {
        val target = endpoint
        val updated = try {
            decode<ListRecord>(request("PATCH", "/api/shoplist/lists/$id/details", patch))
        } catch (e: PbException) {
            // Pre-1.18 servers only support replacing the JSON data field.
            if (e.status !in setOf(404, 405) || endpoint !== target) throw e
            val original = getList(id)
            check(original.id == id && endpoint === target)
            updateListData(id, buildJsonObject {
                original.data?.forEach { (key, value) -> put(key, value) }
                patch["name"]?.let { put("listName", if (it.jsonPrimitive.content.isBlank()) kotlinx.serialization.json.JsonNull else it) }
                patch["emoji"]?.let { put("emoji", it) }
            })
        }
        check(updated.id == id && endpoint === target)
        return updated
    }

    suspend fun createItem(body: JsonObject): ItemRecord =
        decode(request("POST", "/api/collections/shopping_items/records", body))

    suspend fun updateItem(id: String, body: JsonObject): ItemRecord =
        decode(request("PATCH", "/api/collections/shopping_items/records/$id", body))

    suspend fun deleteItem(id: String) {
        request("DELETE", "/api/collections/shopping_items/records/$id")
    }

    suspend fun createListCategory(listId: String, key: String, icon: String): CategoryRecord =
        decode(request("POST", "/api/collections/list_categories/records", buildJsonObject {
            put("list", listId); put("key", key); put("icon", icon); put("name", key)
        }))

    suspend fun deleteListCategory(id: String) {
        request("DELETE", "/api/collections/list_categories/records/$id")
    }

    suspend fun createListItem(listId: String, categoryKey: String, name: String): ListItemRecord =
        decode(request("POST", "/api/collections/list_items/records", buildJsonObject {
            put("list", listId); put("category_key", categoryKey); put("name", name)
        }))

    suspend fun deleteListItem(id: String) {
        request("DELETE", "/api/collections/list_items/records/$id")
    }

    suspend fun getListDisabledProducts(listId: String): List<DisabledProductRecord> =
        listRecords<DisabledProductRecord>("list_disabled_products", filter = "list = \"$listId\"").items

    suspend fun createDisabledProduct(listId: String, name: String): DisabledProductRecord =
        decode(request("POST", "/api/collections/list_disabled_products/records", buildJsonObject {
            put("list", listId); put("name", name)
        }))

    suspend fun deleteDisabledProduct(id: String) {
        request("DELETE", "/api/collections/list_disabled_products/records/$id")
    }

    suspend fun getListDisabledCategories(listId: String): List<DisabledCategoryRecord> =
        listRecords<DisabledCategoryRecord>("list_disabled_categories", filter = "list = \"$listId\"").items

    suspend fun createDisabledCategory(listId: String, key: String): DisabledCategoryRecord =
        decode(request("POST", "/api/collections/list_disabled_categories/records", buildJsonObject {
            put("list", listId); put("key", key)
        }))

    suspend fun deleteDisabledCategory(id: String) {
        request("DELETE", "/api/collections/list_disabled_categories/records/$id")
    }

    /** Batch PATCH multiple items with the same body. */
    suspend fun batchUpdateItems(ids: List<String>, body: JsonObject): List<ItemRecord> =
        itemBatch(ids.map { it to body })

    suspend fun batchDeleteItems(ids: List<String>): Boolean =
        batch(ids.map { "DELETE" to "/api/collections/shopping_items/records/$it" }, null)

    suspend fun batchCreateItems(bodies: List<JsonObject>): List<ItemRecord> =
        itemBatch(bodies.map { null to it })

    private suspend fun itemBatch(requests: List<Pair<String?, JsonObject>>): List<ItemRecord> =
        recordBatch("shopping_items", requests, endpoint).map { json.decodeFromJsonElement(ItemRecord.serializer(), it) }

    /** A catalog batch can be replayed after a lost response. Every row must
     * be acknowledged under its original list and stable client-assigned id. */
    internal suspend fun createCatalogBatch(
        listId: String, rows: List<Pair<String, JsonObject>>, target: Endpoint,
    ) {
        val requests = rows.map { (id, data) -> null to buildJsonObject {
            put("id", id)
            put("list", listId)
            put("name", data.getValue("name"))
            put("category_key", data.getValue("category_key"))
        } }
        val results = recordBatch("list_items", requests, target)
        results.forEachIndexed { index, body ->
            val item = json.decodeFromJsonElement(ListItemRecord.serializer(), body)
            check(item.id == rows[index].first && item.list == listId) { "Invalid catalog batch response" }
        }
    }

    private suspend fun recordBatch(
        collection: String, requests: List<Pair<String?, JsonObject>>, target: Endpoint,
    ): List<JsonElement> {
        val payload = buildJsonObject {
            put("requests", buildJsonArray {
                requests.forEach { (id, b) ->
                    add(buildJsonObject {
                        put("method", if (id == null) "POST" else "PATCH")
                        put("url", "/api/collections/$collection/records" + (id?.let { "/$it" } ?: ""))
                        put("body", b)
                    })
                }
            })
        }
        val resp = withContext(Dispatchers.IO) {
            execute("POST", target.baseUrl + "/api/batch", payload, true, target.token)
        }
        val results = json.decodeFromString<JsonArray>(resp)
        check(results.size == requests.size) { "Incomplete batch response" }
        return results.map { (it as JsonObject).getValue("body") }
    }

    private suspend fun batch(reqs: List<Pair<String, String>>, body: JsonObject?): Boolean {
        val payload = buildJsonObject {
            put("requests", buildJsonArray {
                reqs.forEach { (method, url) ->
                    add(buildJsonObject {
                        put("method", method)
                        put("url", url)
                        if (body != null) put("body", body)
                    })
                }
            })
        }
        return try {
            request("POST", "/api/batch", payload)
            true
        } catch (e: PbException) {
            if (e.status == 404 || e.status == 400) false else throw e
        }
    }

    // ---- Generic list ----

    private suspend inline fun <reified T> listRecords(
        collection: String,
        filter: String? = null,
        sort: String? = null,
        expand: String? = null,
        perPage: Int = 500,
    ): PageResult<T> {
        val params = buildList {
            add("perPage=$perPage")
            add("skipTotal=true")
            filter?.let { add("filter=" + enc(it)) }
            sort?.let { add("sort=" + enc(it)) }
            expand?.let { add("expand=" + enc(it)) }
        }.joinToString("&")
        val items = mutableListOf<T>()
        var page = 1
        var first: PageResult<T>? = null
        do {
            val body = request("GET", "/api/collections/$collection/records?$params&page=$page")
            val result = json.decodeFromString<PageResult<T>>(body)
            if (first == null) first = result
            items.addAll(result.items)
            page++
            // With skipTotal, PocketBase omits a useful totalPages. A short page
            // (including an empty page after an exact multiple) ends the scan.
        } while (result.items.size >= perPage)
        return first!!.copy(items = items)
    }

    // ---- HTTP plumbing ----

    private inline fun <reified T> decode(body: String): T = json.decodeFromString(body)

    suspend fun request(
        method: String,
        path: String,
        body: JsonElement? = null,
        auth: Boolean = true,
    ): String {
        val target = endpoint
        if (target.baseUrl.isBlank()) throw PbException(0, "No server configured")
        require(path.startsWith('/')) { "Expected a relative API path" }
        return withContext(Dispatchers.IO) {
            execute(method, target.baseUrl + path, body, auth, target.token)
        }
    }

    private suspend fun rawGet(url: String, auth: Boolean): String =
        withContext(Dispatchers.IO) { execute("GET", url, null, auth, null) }

    private fun execute(method: String, url: String, body: JsonElement?, auth: Boolean, authToken: String?): String {
        val httpUrl = url.toHttpUrlOrNull() ?: throw PbException(0, "Invalid URL: $url")
        val reqBody = body?.let { json.encodeToString(JsonElement.serializer(), it).toRequestBody(jsonMedia) }
        val builder = Request.Builder().url(httpUrl)
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete(reqBody)
            "POST" -> builder.post(reqBody ?: emptyBody())
            "PATCH" -> builder.patch(reqBody ?: emptyBody())
            else -> builder.method(method, reqBody)
        }
        if (auth) authToken?.let { builder.header("Authorization", it) }
        http.newCall(builder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                // PocketBase wraps a subrequest's 429/5xx in HTTP 400. Do
                // not turn a throttled paste into dozens of single writes.
                val nested = if (resp.code == 400 && httpUrl.encodedPath.endsWith("/api/batch")) runCatching {
                    val data = json.decodeFromString<JsonObject>(text)["data"] as? JsonObject
                    val requests = data?.get("requests") as? JsonObject
                    requests?.values?.firstNotNullOfOrNull { row ->
                        val failure = (row as? JsonObject)?.get("response") as? JsonObject
                        failure?.get("status")?.jsonPrimitive?.intOrNull?.takeIf { it !in setOf(400, 404, 405, 409, 413) }
                    }
                }.getOrNull() else null
                val code = nested ?: resp.code
                throw PbException(code, "HTTP $code for $url", text)
            }
            return text
        }
    }

    private fun emptyBody() = "".toRequestBody(jsonMedia)

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}
