import type { ShopItem, ItemPatch } from '../types';
import { parsePbDate } from './syncMeta';

export interface ItemRecord extends ItemPatch {
    id: string;
    list?: string;
    external_id?: string;
    name: string;
    category: string;
    checked: boolean;
    updated?: string;
    added_by?: string;
    checked_by?: string;
}

export const itemWriteBody = (item: ShopItem): Required<ItemPatch> => ({
    name: item.name,
    category: item.category,
    checked: item.checked,
    note: item.note,
    quantity: item.quantity || '',
    catalog_source_id: item.catalogSourceId || '',
    catalog_source_kind: item.catalogSourceKind || '',
    catalog_source_category: item.catalogSourceCategory || '',
    in_list: item.inList !== false,
});

// Replays of the same offline UUID use the same PocketBase primary key. Even
// after a lost response / crash a retry can never insert a second purchase.
export function stableItemId(tempId: string): string | undefined {
    if (!tempId.startsWith('local_')) return;
    const hex = tempId.slice(6).replaceAll('-', '').toLowerCase();
    return /^[a-f0-9]{32}$/.test(hex) ? hex.slice(0, 15) : undefined;
}

export function itemCreateBody(item: ShopItem, list: string) {
    const id = stableItemId(item.id);
    return {
        ...(id ? { id } : {}),
        ...itemWriteBody(item), list, external_id: item.id,
    };
}

export function pendingItemPatch(item: ShopItem): ItemPatch {
    // v1.13 only stored a dirty bit. Don't discard an edit made before upgrade.
    return item.pendingPatch ?? (item.dirty ? itemWriteBody(item) : {});
}

function diff(before: ShopItem, after: ShopItem): ItemPatch {
    const original = itemWriteBody(before);
    return Object.fromEntries(Object.entries(itemWriteBody(after))
        .filter(([key, value]) => original[key as keyof ItemPatch] !== value));
}

export function editItem(item: ShopItem, changes: Partial<ShopItem>): ShopItem {
    const updated = { ...item, ...changes, updatedAt: Date.now() };
    const pendingPatch = { ...pendingItemPatch(item), ...diff(item, updated) };
    if (item.id.startsWith('local_')) {
        // Old local drafts have no field mask. Retain the v1.13 diff fallback.
        return item.pendingPatch ? { ...updated, pendingPatch } : updated;
    }
    return { ...updated, pendingPatch, dirty: Object.keys(pendingPatch).length !== 0 };
}

export function fromRecord(record: ItemRecord, local?: ShopItem): ShopItem {
    const serverUpdated = parsePbDate(record.updated);
    return {
        id: record.id,
        dirty: false,
        externalId: record.external_id ?? local?.externalId,
        name: record.name,
        category: record.category || 'other',
        checked: record.checked,
        note: record.note ?? '',
        quantity: record.quantity ?? local?.quantity ?? '',
        catalogSourceId: record.catalog_source_id ?? local?.catalogSourceId ?? '',
        catalogSourceKind: record.catalog_source_kind ?? local?.catalogSourceKind ?? '',
        catalogSourceCategory: record.catalog_source_category ?? local?.catalogSourceCategory ?? '',
        inList: record.in_list !== false,
        addedBy: record.added_by,
        checkedBy: record.checked_by,
        serverUpdated,
        updatedAt: serverUpdated || local?.updatedAt || Date.now(),
    };
}

// Merge remote fields around unsent local intent. Checking something offline
// must not overwrite a note or quantity edited meanwhile on another device.
export function mergeItemRecord(record: ItemRecord, local?: ShopItem, pending = false): ShopItem {
    if (!local) return fromRecord(record);
    if ((local.serverUpdated ?? 0) > parsePbDate(record.updated)) return local;
    if (!local.pendingPatch && (local.dirty || pending)) return local;
    if (!local.dirty) return fromRecord(record, local);
    const patch = pendingItemPatch(local);
    return {
        ...fromRecord({ ...record, ...patch }, local), dirty: true, pendingPatch: patch,
        updatedAt: local.updatedAt, checkedBy: patch.checked === undefined ? record.checked_by : local.checkedBy,
    };
}

// Only clear an acknowledged field if the local value still matches the
// request. A later keystroke or check-off can be queued during this request.
export function acknowledgeUpdate(local: ShopItem, sent: Record<string, unknown>, record: ItemRecord): ShopItem {
    const remaining = Object.fromEntries(Object.entries(pendingItemPatch(local))
        .filter(([key, value]) => sent[key] !== value));
    const dirty = Object.keys(remaining).length > 0;
    const next = { ...local, dirty, pendingPatch: dirty ? remaining : undefined };
    return mergeItemRecord(record, next);
}

export function reconcileCreatedItem(items: ShopItem[], tempId: string, record: ItemRecord) {
    const local = items.find(i => i.id === tempId);
    const real = items.find(i => i.id === record.id);
    if (!local) return { items, deleted: !real, update: undefined };
    const differences = diff(fromRecord(record), local);
    // A prior create can have succeeded even though its response was lost.
    // On retry, keep remote fields another shopper edited since that create.
    const pendingPatch = local.pendingPatch ? Object.fromEntries(Object.entries(differences)
        .filter(([key]) => Object.hasOwn(local.pendingPatch!, key) || key === 'quantity' && record.quantity === undefined)) : differences;
    const dirty = Object.keys(pendingPatch).length > 0;
    const created: ShopItem = {
        ...fromRecord({ ...record, ...pendingPatch }, local), externalId: tempId, updatedAt: local.updatedAt,
        addedBy: record.added_by, checkedBy: record.checked_by,
        dirty, pendingPatch: dirty ? pendingPatch : undefined,
    };
    return {
        items: items.filter(i => i.id !== record.id).map(i => i.id === tempId ? created : i),
        deleted: false,
        update: dirty ? { ...pendingPatch } : undefined,
    };
}

export function mergeRemoteItems(
    localItems: ShopItem[],
    records: ItemRecord[],
    deletedItemIds: string[],
    isPending: (id: string) => boolean = () => false,
    snapshotIds?: ReadonlySet<string>,
    full = true,
): ShopItem[] {
    const localById = new Map(localItems.map(item => [item.id, item]));
    const deleted = new Set(deletedItemIds);
    const remote = records.filter(record => !deleted.has(record.id) && !deleted.has(record.external_id || '')).map(record =>
        mergeItemRecord(record, localById.get(record.id), isPending(record.id)));
    const byId = new Map(remote.map(item => [item.id, item]));
    if (!full) {
        // Keep the user's scroll position and ordering for existing rows.
        const newItems = remote.filter(item => !localById.has(item.id));
        return [...newItems, ...localItems.filter(i => !deleted.has(i.id)).map(i => byId.get(i.id) ?? i)];
    }
    const pending = localItems.filter(item => !deleted.has(item.id) && !byId.has(item.id) &&
        (item.id.startsWith('local_') || (snapshotIds && !snapshotIds.has(item.id))));
    return [...pending, ...remote];
}
