package com.bor_devs.shoplist

import com.bor_devs.shoplist.data.remote.AddAdminResponse
import com.bor_devs.shoplist.data.remote.AdminResult
import com.bor_devs.shoplist.domain.*
import com.bor_devs.shoplist.ui.components.syncDisplay
import com.bor_devs.shoplist.ui.i18n.actions
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ListSharingTest {
    private val server = "https://shop.example.test"
    private val language = actions(Lang.CA)
    private val owner = SavedList("a", "Casa", recordId = "remote")
    private val live = SyncState(connected = true, recordId = "remote", lastSync = 123, transport = Transport.LIVE)
    private val items = List(313) { ShopItem("local_$it", "Producte $it", dirty = it % 2 == 0) }

    @Test fun anAccountAndStaleErrorsNeverMakeALocalListPendingOrShareable() {
        for (list in listOf(
            SavedList("a"), SavedList("a", isLocal = false),
            owner.copy(isLocal = true), owner.copy(autoSync = false),
            Json.decodeFromString<SavedList>("""{"id":"a","recordId":"remote","isLocal":true,"autoSync":true}"""),
        )) {
            val result = syncDisplay(language, list.copy(pendingName = true), server,
                live.copy(transport = Transport.ERROR), false, items, 7, 16, "HTTP_403")
            assertEquals(Transport.LOCAL, result.state)
            assertEquals(language.share, result.label)
            assertEquals(0, result.pending)
            assertTrue(result.access.local)
            assertFalse(result.access.canManageLink || result.access.canManageMembers || result.ready)
        }
    }

    @Test fun aLocalActivationCanReportProgressWithoutCountingLocalEdits() {
        val creating = SyncState(activation = Activation.CREATING)
        val result = syncDisplay(language, SavedList("a"), server, creating, false, items, 0, 0, null)
        assertEquals(Transport.CONNECTING, result.state)
        assertEquals(0, result.pending)
        assertFalse(result.ready)
    }

    @Test fun aRealQueueBelongsOnlyToTheCorrespondingListAndMustFinishBeforeInviting() {
        val linked = owner.copy(pendingName = true, pendingEmoji = true)
        val result = syncDisplay(language, linked, server, live, false, items, 2, 4, null)
        assertEquals(313 + 2 + 4 + 1, result.pending)
        assertFalse(result.ready)
        val next = syncDisplay(language, linked.copy(recordId = "other"), server, live, false, items, 2, 4, "HTTP_400")
        assertFalse(next.access.linked || next.ready)
        assertEquals(0, next.pending)
    }

    @Test fun noCodeDoesNotMeanLocalAndNoIdDoesNotAuthorizeAMemberAction() {
        val admin = Json.decodeFromString<SavedList>("""{"id":"a","role":"admin","recordId":"remote"}""")
        val access = listSharing(admin, server, live, false)
        assertFalse(access.local)
        assertTrue(access.canManageMembers)
        assertFalse(access.canManageLink)
        assertTrue(listSharing(owner, server, live, false).canManageLink)
        val legacy = listSharing(SavedList("a", code = "OLD"), server, live, false)
        assertFalse(legacy.local || legacy.linked || legacy.canManageMembers)
        assertTrue(listSharing(owner, "", live, false).local)
    }

    @Test fun permissionsRequireACurrentSuccessfulReadAndNeverApplyToAPublicViewer() {
        for (sync in listOf(live.copy(connected = false), live.copy(lastSync = 0),
            live.copy(transport = Transport.OFFLINE), live.copy(transport = Transport.ERROR),
            live.copy(accessDenied = true), live.copy(recordId = "other"))) {
            val access = listSharing(owner, server, sync, false)
            assertFalse(access.canManageMembers || access.canManageLink)
        }
        val denied = syncDisplay(language, owner, server, live.copy(accessDenied = true), false, items, 0, 0, null)
        assertEquals(Transport.ERROR, denied.state)
        assertEquals(0, denied.pending)
        assertFalse(denied.access.local)
        for (access in listOf(listSharing(owner, server, live, true),
            listSharing(owner.copy(role = "guest"), server, live, false))) {
            assertTrue(access.guest)
            assertFalse(access.local || access.canManageMembers || access.canManageLink || access.showPending)
        }
    }

    @Test fun invitationResponsesMatchNewAndLegacyServersAndUnknownResponsesAreNotSuccess() {
        fun result(body: String) = Json.decodeFromString<AddAdminResponse>(body).result()
        assertEquals(AdminResult.INVITED, result("""{"invited":true}"""))
        assertEquals(AdminResult.ALREADY_MEMBER, result("""{"alreadyMember":true}"""))
        assertEquals(AdminResult.NO_ACCOUNT, result("""{"noAccount":true}"""))
        assertEquals(AdminResult.ADDED, result("""{"ok":true}"""))
        assertThrows(IllegalStateException::class.java) { result("{}") }
    }
}
