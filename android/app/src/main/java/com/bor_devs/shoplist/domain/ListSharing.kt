package com.bor_devs.shoplist.domain

/** Sharing is scoped to the saved list, never to the presence of a server or account. */
data class ListSharing(
    val local: Boolean,
    val guest: Boolean,
    val linked: Boolean,
    val accessDenied: Boolean,
    val canManageMembers: Boolean,
    val canManageLink: Boolean,
) {
    val showPending get() = linked && !guest && !accessDenied
}

fun listSharing(list: SavedList?, server: String, sync: SyncState, guestSession: Boolean): ListSharing {
    val guest = guestSession || list?.role == "guest"
    val local = !guest && (server.isBlank() || list == null || list.deviceOnly)
    val linked = !local && server.isNotBlank() && !list?.recordId.isNullOrBlank() &&
        list?.recordId == sync.recordId && (sync.connected || guest)
    val denied = linked && sync.accessDenied
    // A cached record id or an invitation alone does not prove that the
    // current account can still access a server list.
    val member = linked && !guest && !denied && sync.lastSync > 0 &&
        (sync.transport == Transport.LIVE || sync.transport == Transport.POLLING) &&
        (list?.role == "owner" || list?.role == "admin")
    return ListSharing(local, guest, linked, denied, member, member && list?.role == "owner")
}
