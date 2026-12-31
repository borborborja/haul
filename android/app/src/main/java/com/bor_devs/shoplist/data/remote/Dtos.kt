package com.bor_devs.shoplist.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
data class AuthResponse(
    val token: String,
    val record: UserRecord,
)

@Serializable
data class UserRecord(
    val id: String,
    val email: String? = null,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("account_type") val accountType: String? = null,
    @SerialName("current_list") val currentList: String? = null,
    val avatar: String = "",
    @SerialName("avatar_color") val avatarColor: String = "",
    val collectionName: String? = null,
)

/** Response of the custom /api/shoplist/lists and /lists/join routes (camelCase). */
@Serializable
data class ListApiResponse(
    val id: String,
    val name: String = "",
    val inviteCode: String = "",
    val removed: Boolean = false,
    val userId: String? = null,
)

@Serializable
data class RotateCodeResponse(val inviteCode: String)

@Serializable
data class ShareResponse(val token: String = "", val mode: String = "")

// ---- Link-based membership ----

@Serializable
data class JoinResponse(val listId: String = "", val name: String = "", val role: String = "", val mode: String = "")

@Serializable
data class AdminLinkResponse(val token: String = "")

@Serializable
data class AddAdminResponse(
    val invited: Boolean = false,
    val alreadyMember: Boolean = false,
    val noAccount: Boolean = false,
    val ok: Boolean = false, // older servers granted access immediately
) {
    fun result(): AdminResult = when {
        noAccount -> AdminResult.NO_ACCOUNT
        alreadyMember -> AdminResult.ALREADY_MEMBER
        invited -> AdminResult.INVITED
        ok -> AdminResult.ADDED
        else -> error("Unrecognized invitation response")
    }
}

enum class AdminResult { INVITED, ALREADY_MEMBER, NO_ACCOUNT, ADDED }

@Serializable
data class MemberDto(
    val userId: String = "",
    val name: String = "",
    val role: String = "",
    val avatarUrl: String = "",
    val color: String = "",
    val lastActiveAt: String = "",
)

// ---- Public (guest) snapshot ----

@Serializable
data class PublicListDto(val name: String = "", val emoji: String = "")

@Serializable
data class PublicItemDto(
    val id: String = "",
    val name: String = "",
    val category: String = "other",
    val checked: Boolean = false,
    val note: String = "",
    val addedBy: String = "",
    val checkedBy: String = "",
    val quantity: String = "",
)

@Serializable
data class PublicCatDto(val key: String = "", val icon: String = "", val name: Map<String, String> = emptyMap())

@Serializable
data class PublicSnapshot(
    val list: PublicListDto = PublicListDto(),
    val mode: String = "",
    val items: List<PublicItemDto> = emptyList(),
    val categories: List<PublicCatDto> = emptyList(),
    val quantitySupported: Boolean = false,
)

@Serializable
data class HealthResponse(val status: String = "", @SerialName("supports_quantity") val supportsQuantity: Boolean = false)

@Serializable
data class PresenceDto(
    val id: String,
    val username: String = "",
    val lastActiveAt: String = "",
)

@Serializable
data class ItemRecord(
    val id: String,
    val name: String = "",
    val category: String = "other",
    val checked: Boolean = false,
    @SerialName("in_list") val inList: Boolean = true,
    val note: String = "",
    @SerialName("external_id") val externalId: String = "",
    @SerialName("added_by") val addedBy: String = "",
    @SerialName("checked_by") val checkedBy: String = "",
    val list: String = "",
    val updated: String = "",
    val created: String = "",
    val collectionName: String? = null,
    val quantity: String? = null,
    @SerialName("catalog_source_id") val sourceId: String? = null,
    @SerialName("catalog_source_kind") val sourceKind: String? = null,
    @SerialName("catalog_source_category") val sourceCategory: String? = null,
)

@Serializable
data class ListRecord(
    val id: String,
    val name: String = "",
    @SerialName("invite_code") val inviteCode: String = "",
    val data: JsonObject? = null,
    val updated: String = "",
)

@Serializable
data class CategoryRecord(
    val id: String,
    val key: String = "",
    val icon: String = "",
    val name: String = "",
    val list: String = "",
)

@Serializable
data class ListItemRecord(
    val id: String,
    @SerialName("category_key") val categoryKey: String = "",
    val name: String = "",
    val list: String = "",
)

@Serializable
data class DisabledProductRecord(
    val id: String,
    val name: String = "",
    val list: String = "",
)

@Serializable
data class DisabledCategoryRecord(
    val id: String,
    val key: String = "",
    val list: String = "",
)

@Serializable
data class InviteDto(
    val id: String,
    val listId: String = "",
    val listName: String = "",
    val inviter: String = "",
    val role: String = "",
)

@Serializable
data class CatalogCategoryRecord(
    val id: String,
    val key: String = "",
    val icon: String = "",
    val color: String = "",
    @SerialName("name_es") val nameEs: String = "",
    @SerialName("name_ca") val nameCa: String = "",
    @SerialName("name_en") val nameEn: String = "",
    val order: Int = 0,
    val hidden: Boolean = false,
)

@Serializable
data class CatalogItemRecord(
    val id: String,
    val category: String = "",
    @SerialName("name_es") val nameEs: String = "",
    @SerialName("name_ca") val nameCa: String = "",
    @SerialName("name_en") val nameEn: String = "",
    val hidden: Boolean = false,
    val expand: CatalogItemExpand? = null,
)

@Serializable
data class CatalogItemExpand(val category: CatalogCategoryRecord? = null)

@Serializable
data class AppConfigRecord(
    val id: String,
    val key: String = "",
    val value: JsonElement? = null,
)

@Serializable
data class ListMemberRecord(
    val id: String,
    val list: String = "",
    val user: String = "",
    val role: String = "editor",
    val expand: ListMemberExpand? = null,
)

@Serializable
data class ListMemberExpand(val list: ListRecord? = null)

@Serializable
data class DirectoryList(
    val id: String,
    val membershipId: String,
    val role: String,
    val name: String = "",
    val emoji: String = "",
)

@Serializable
data class ListDirectory(val userId: String, val lists: List<DirectoryList>, val removed: List<String>) {
    fun validated(user: String): ListDirectory {
        require(userId.isNotBlank() && userId == user)
        val known = lists.map { it.id }.toSet()
        require(known.size == lists.size && lists.all {
            it.id.isNotBlank() && it.membershipId.isNotBlank() && it.role in setOf("owner", "admin", "guest")
        })
        require(removed.none { it.isBlank() || it in known })
        return this
    }
}

@Serializable
internal data class RemovalReceipt(val id: String, val userId: String, val scope: String)

/** A realtime SSE message payload: `{action, record}`. */
@Serializable
data class RealtimeMessage(
    val action: String = "",
    val record: JsonObject? = null,
)

@Serializable
data class PageResult<T>(
    val page: Int = 1,
    val perPage: Int = 0,
    val totalItems: Int = 0,
    val totalPages: Int = 0,
    val items: List<T> = emptyList(),
)

/** A full snapshot or a bounded set of changes since the previous cursor. */
@Serializable
data class ListChanges(
    val full: Boolean,
    val cursor: String,
    val list: ListRecord,
    val items: List<ItemRecord>,
    val deleted: List<String>,
    val catalog: ListCatalog? = null,
)

@Serializable
data class ListCatalog(
    @SerialName("list_categories") val categories: List<CategoryRecord>,
    @SerialName("list_items") val products: List<ListItemRecord>,
    @SerialName("list_disabled_products") val disabledProducts: List<DisabledProductRecord>,
    @SerialName("list_disabled_categories") val disabledCategories: List<DisabledCategoryRecord>,
)
