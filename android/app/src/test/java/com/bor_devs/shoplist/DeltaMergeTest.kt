package com.bor_devs.shoplist

import com.bor_devs.shoplist.data.local.ItemEntity
import com.bor_devs.shoplist.data.remote.ItemRecord
import com.bor_devs.shoplist.data.sync.*
import org.junit.Assert.*
import org.junit.Test

class DeltaMergeTest {
    private val local = ItemEntity("a", "Llet", false, "", "dairy", true, 0, 10, false, quantity = "2 L")
    private val remote = ItemRecord("a", "Llet", "dairy", note = "sencera", quantity = "2 L", updated = "2026-10-15 09:00:00.001Z")

    @Test fun offlineCheckAndRemoteNoteSurviveInEitherOrder() {
        val offline = local.edit { copy(checked = true) }
        val received = mergeItemRecord(remote, offline, false, 100)
        assertTrue(received.checked)
        assertEquals("sencera", received.note)
        assertEquals(mapOf("checked" to true), received.pendingPatch())
        val result = received.acknowledge(received.pendingPatch(), remote.copy(checked = true), 101)
        assertFalse(result.dirty)
        assertEquals("sencera", result.note)
        val other = local.edit { copy(note = "bio") }
        val after = mergeItemRecord(remote.copy(checked = true), other, true, 200)
        assertTrue(after.checked)
        assertEquals("bio", after.note)
        assertEquals(mapOf("note" to "bio"), after.pendingPatch())
    }

    @Test fun ackOnlyClearsSentFieldsWithUnchangedValues() {
        val before = local.edit { copy(note = "new", quantity = "1 L") }
        val edited = before.edit { copy(checked = true, note = "whole") }
        val merged = edited.acknowledge(before.pendingPatch(), remote.copy(note = "new", quantity = "1 L"), 2)
        assertTrue(merged.dirty)
        assertEquals(mapOf("note" to "whole", "checked" to true), merged.pendingPatch())
        assertEquals("1 L", merged.quantity)
        val newest = mergeItemRecord(remote.copy(updated = "2026-10-15 09:00:01.000Z", quantity = "5 L"), merged, false, 3)
        val ack = newest.acknowledge(merged.pendingPatch(), remote.copy(checked = true, note = "whole"), 4)
        assertFalse(ack.dirty)
        assertEquals("5 L", ack.quantity)
    }

    @Test fun deltasKeepOmittedRowsAndHonorDeletesAndSnapshotsRacingACreate() {
        val rows = listOf(local, local.copy(id = "b"), local.copy(id = "c"), local.copy(id = "local_x"))
        val delta = reconcileItemSnapshot(rows, listOf(remote, remote.copy(id = "d")), setOf("b"), { false }, 77, full = false)
        assertEquals(setOf("a", "c", "local_x", "d"), delta.map { it.id }.toSet())
        val full = reconcileItemSnapshot(rows, listOf(remote), emptySet(), { false }, 77, snapshotIds = setOf("a", "b"))
        assertEquals(setOf("a", "c", "local_x"), full.map { it.id }.toSet())
        assertEquals(full, reconcileItemSnapshot(full, listOf(remote.copy(note = "old", updated = "2025-01-01 10:00:00.000Z")), emptySet(), { false }, 90, snapshotIds = setOf("a")))
    }

    @Test fun acknowledgedCreationKeepsOnlyLaterIntentAndHasOneStableId() {
        val id = "local_01234567-abcd-4123-a222-bbbbbbbbbbbb"
        assertEquals("01234567abcd412", stableItemId(id))
        assertNull(stableItemId("local_x"))
        val pending = local.copy(id = id, externalId = id).edit { copy(checked = true) }
        val created = reconcileCreatedItem(pending, remote)
        assertEquals("sencera", created.note)
        assertEquals(mapOf("checked" to true), created.pendingPatch())
        assertEquals(id, created.externalId)
    }
}
