import { batchSize, canSplitBatch, reserveCreates, setLegacyBatches } from './batch';
import type PocketBase from 'pocketbase';
import type { RecordModel } from 'pocketbase';
import { type CatalogCollection } from './catalogSync';
import { itemCreateBody, pendingItemPatch, stableItemId, type ItemRecord } from './itemSync';
import { enqueueItemDelete, enqueueItemUpdate, itemQueue } from './itemWriteQueue';
import { hasPendingWrite, pendingCreates } from './syncMeta';
import { useShopStore } from '../store/shopStore';
import { pb } from './pocketbase';
import type { ShopItem } from '../types';

export type ListMetadata = {
    id: string;
    name: string;
    data?: { listName?: string | null; emoji?: string; [key: string]: unknown } | null;
    invite_code?: string;
    updated?: string;
};
type RemoteCatalog = Record<CatalogCollection, RecordModel[]>;
export interface ListChanges {
    full: boolean;
    cursor: string;
    list: ListMetadata;
    items: ItemRecord[];
    deleted: string[];
    catalog?: RemoteCatalog;
}

export const catalogCollections: CatalogCollection[] = ['list_categories', 'list_items', 'list_disabled_products', 'list_disabled_categories'];

export function catalogRows(catalog: RemoteCatalog) {
    return catalogCollections.flatMap(collection => catalog[collection].map(record => {
        const data: Record<string, string> = {};
        if (collection === 'list_categories') {
            data.key = record.key;
            data.name = record.name || record.key;
            data.icon = record.icon || '📦';
        } else if (collection === 'list_items') {
            data.category_key = record.category_key;
            data.name = record.name;
        } else if (collection === 'list_disabled_products') data.name = record.name;
        else data.key = record.key;
        return { id: record.id, collection, data };
    }));
}

// A legacy fallback is used only when the server does not have the route.
// Permission failures must not be interpreted as an empty list.
export function listReader(client: PocketBase, id: string) {
    let legacy = false;
    return async (cursor = ''): Promise<ListChanges> => {
        if (!legacy) {
            try {
                const changes = await client.send<ListChanges>(`/api/shoplist/lists/${id}/sync`, {
                    method: 'GET', query: cursor ? { since: cursor } : {}, requestKey: null,
                    // v1.13 serves index.html with HTTP 200 on unknown GETs.
                    // Check the MIME type before the SDK turns HTML into {}.
                    fetch: async (url, options) => {
                        const response = await fetch(url, options);
                        if (response.ok && response.headers.get('Content-Type')?.startsWith('text/html')) {
                            legacy = true;
                        }
                        return response;
                    },
                    signal: typeof AbortSignal.timeout === 'function' ? AbortSignal.timeout(15000) : undefined,
                });
                if (!legacy) {
                    if (changes.list?.id !== id || !Array.isArray(changes.items) || !Array.isArray(changes.deleted) ||
                        typeof changes.full !== 'boolean' || (!cursor && !changes.full) || !changes.cursor ||
                        (changes.full && !changes.catalog) || changes.items.some(i => i.list !== id || !i.id) ||
                        (changes.catalog && catalogCollections.some(name => !Array.isArray(changes.catalog?.[name]) ||
                            changes.catalog[name].some(row => row.list !== id || !row.id)))) throw new Error('Invalid list response');
                    setLegacyBatches(client, false);
                    return changes;
                }
            } catch (error) {
                if ((error as { status?: number }).status !== 404) throw error;
                legacy = true;
            }
        }
        setLegacyBatches(client, true);
        const filter = client.filter('list = {:id}', { id });
        const [list, items, ...catalog] = await Promise.all([
            client.collection('shopping_lists').getOne<ListMetadata>(id),
            client.collection('shopping_items').getFullList<ItemRecord>({ filter, sort: '-created' }),
            ...catalogCollections.map(name => client.collection(name).getFullList({ filter })),
        ]);
        if (list?.id !== id || items.some(item => item.list !== id) ||
            catalog.some(rows => rows.some(row => row.list !== id))) throw new Error('Invalid list response');
        return { full: true, cursor: '', list, items, deleted: [],
            catalog: Object.fromEntries(catalogCollections.map((name, i) => [name, catalog[i]])) as RemoteCatalog };
    };
}

export async function pushPendingItems(id: string, isCurrent: () => boolean) {
    if (!isCurrent() || !navigator.onLine) return;
    const client = pb;
    const state = useShopStore.getState();
    if (state.quantitySupported === null && state.items.some(i => i.quantity)) {
        await state.checkServerCapabilities();
    }
    if (!isCurrent()) return;
    const { items, deletedItemIds, quantitySupported } = useShopStore.getState();
    const available = (id: string) => !hasPendingWrite(id) && !itemQueue.has('shopping_items', id);
    const creates: ShopItem[] = [];
    const creating = new Set([...pendingCreates].map(stableItemId));
    for (const deleted of deletedItemIds) {
        if (!deleted.startsWith('local_') && !creating.has(deleted) && available(deleted)) enqueueItemDelete(deleted);
    }
    for (const item of items) {
        if (item.quantity && quantitySupported !== true) continue;
        if (item.id.startsWith('local_')) {
            if (!pendingCreates.has(item.id)) creates.push(item);
        } else if (item.dirty && available(item.id)) {
            enqueueItemUpdate(item.id, { ...pendingItemPatch(item) });
        }
    }
    if (!creates.length) return;
    const confirm = (item: ShopItem, record: ItemRecord) => {
        if (pb === client && record?.list === id && record.external_id === item.id) {
            useShopStore.getState().confirmItemCreated(item.id, record);
        }
    };
    creates.forEach(i => pendingCreates.add(i.id));
    try {
        const size = batchSize(client);
        for (let offset = 0; offset < creates.length && isCurrent(); offset += size) {
            const planned = creates.slice(offset, offset + size);
            await reserveCreates(client, 'shopping_items', planned.length);
            if (!isCurrent() || !navigator.onLine) return;
            // The user can keep shopping while a large list is being uploaded.
            const latest = new Map(useShopStore.getState().items.map(item => [item.id, item]));
            const group = planned.map(item => latest.get(item.id)).filter((item): item is ShopItem => !!item);
            if (group.length > 1) {
                try {
                    const batch = client.createBatch();
                    for (const item of group) batch.collection('shopping_items').create(itemCreateBody(item, id));
                    const results = await batch.send();
                    const records = results.map(result => result.body as unknown as ItemRecord);
                    if (records.length !== group.length || records.some((row, i) => row?.list !== id ||
                        !row.id || row.external_id !== group[i].id)) throw new Error('Incomplete batch');
                    if (pb === client) useShopStore.getState().confirmItemBatch(records);
                    continue;
                } catch (error) {
                    // A connection failure can mean "committed but response lost".
                    // Reconcile on the next pull instead of re-posting the batch.
                    if (!canSplitBatch(error)) throw error;
                }
            }
            let rejected: unknown;
            for (const item of group) {
                if (!isCurrent()) return;
                const body = itemCreateBody(item, id);
                try {
                    confirm(item, await client.collection('shopping_items').create<ItemRecord>(body));
                } catch (error) {
                    if ((error as { status?: number }).status !== 400) throw error;
                    if (body.id) {
                        const existing = await client.collection('shopping_items').getOne<ItemRecord>(body.id).catch(() => null);
                        if (existing?.external_id === item.id && existing.list === id) {
                            confirm(item, existing);
                            continue;
                        }
                    }
                    rejected = error;
                }
            }
            if (rejected) throw rejected;
        }
    } finally {
        creates.forEach(i => pendingCreates.delete(i.id));
    }
}
