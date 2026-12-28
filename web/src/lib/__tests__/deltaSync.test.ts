import PocketBase from 'pocketbase';
import { describe, expect, it, vi } from 'vitest';
import { acknowledgeUpdate, editItem, fromRecord, itemCreateBody, mergeItemRecord, mergeRemoteItems, pendingItemPatch, reconcileCreatedItem, stableItemId } from '../itemSync';
import { batchSize, canSplitBatch, reserveCreates, setLegacyBatches } from '../batch';
import { listReader } from '../listSync';

vi.mock('../../store/shopStore', () => ({ useShopStore: {} }));
vi.mock('../itemWriteQueue', () => ({ itemQueue: {} }));
vi.mock('../pocketbase', () => ({ pb: {} }));

const record = { id: 'a', list: 'list1', name: 'Llet', checked: false, category: 'dairy', quantity: '2 L', note: '', updated: '2026-10-15 09:00:00.001Z' };
const local = fromRecord(record);

describe('per-field intent', () => {
    it('keeps an offline check and a remote note', () => {
        const edited = editItem(local, { checked: true });
        const next = mergeItemRecord({ ...record, note: 'sencera' }, edited, true);
        expect(next).toMatchObject({ checked: true, note: 'sencera', dirty: true });
        expect(pendingItemPatch(next)).toEqual({ checked: true });
        const result = acknowledgeUpdate(next, { checked: true }, { ...record, checked: true, note: 'sencera' });
        expect(result).toMatchObject({ checked: true, note: 'sencera', dirty: false });
    });

    it('only acknowledges unchanged values and never rolls back newer server data', () => {
        const pending = editItem(local, { note: 'new', quantity: '1 L' });
        const edited = editItem(pending, { note: 'whole', checked: true });
        const received = acknowledgeUpdate(edited, { ...pendingItemPatch(pending) }, { ...record, note: 'new', quantity: '1 L' });
        expect(pendingItemPatch(received)).toEqual({ note: 'whole', checked: true });
        const latest = mergeItemRecord({ ...record, quantity: '5 L', updated: '2026-10-15 09:00:01.000Z' }, received);
        const result = acknowledgeUpdate(latest, { ...pendingItemPatch(received) }, { ...record, note: 'whole', checked: true });
        expect(result).toMatchObject({ quantity: '5 L', note: 'whole', checked: true, dirty: false });
    });

    it('replays a v1.13 dirty row after upgrade', () => {
        expect(pendingItemPatch({ ...local, dirty: true })).toMatchObject({ name: 'Llet', checked: false, quantity: '2 L' });
    });

    it('keeps omitted rows for deltas, honors deletions, and inserts a new item once', () => {
        const previous = [local, { ...local, id: 'b' }, { ...local, id: 'c' }];
        const delta = [record, { ...record, id: 'd' }];
        const first = mergeRemoteItems(previous, delta, ['b'], () => false, undefined, false);
        expect(first.map(i => i.id)).toEqual(['d', 'a', 'c']);
        expect(mergeRemoteItems(first, delta, ['b'], () => false, undefined, false)).toEqual(first);
    });

    it('retries a lost create with the same id and only writes subsequent edits', () => {
        const id = 'local_01234567-abcd-4123-a222-bbbbbbbbbbbb';
        const temp = editItem({ ...local, id, pendingPatch: {} }, { checked: true });
        expect(itemCreateBody(temp, 'list1').id).toBe('01234567abcd412');
        expect(stableItemId('local_x')).toBeUndefined();
        const result = reconcileCreatedItem([temp], id, { ...record, external_id: id, note: 'remote' });
        expect(result.items[0]).toMatchObject({ externalId: id, checked: true, note: 'remote' });
        expect(result.update).toEqual({ checked: true });
    });
});

describe('large local uploads', () => {
    it('paces 313 purchases without blocking their suggestions or a different server', async () => {
        vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'performance'] });
        try {
            const client = {} as PocketBase;
            const times: number[] = [];
            const upload = async () => {
                for (const count of [100, 100, 100, 13]) {
                    await reserveCreates(client, 'shopping_items', count);
                    times.push(performance.now());
                }
            };
            const task = upload();
            await reserveCreates(client, 'list_items', 100);
            await reserveCreates({} as PocketBase, 'shopping_items', 100);
            await vi.advanceTimersByTimeAsync(5199);
            expect(times).toEqual([0]);
            await vi.advanceTimersByTimeAsync(5201);
            await task;
            expect(times).toEqual([0, 5200, 10400, 10400]);
        } finally { vi.useRealTimers(); }
    });

    it('shares the batch endpoint limit across simultaneous uploads', async () => {
        vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'performance'] });
        try {
            const client = {} as PocketBase;
            const times: number[] = [];
            const task = Promise.all(['shopping_items', 'list_items', 'shopping_items', 'list_items'].map(async name => {
                await reserveCreates(client, name, 13);
                times.push(performance.now());
            }));
            await vi.advanceTimersByTimeAsync(1100);
            await task;
            expect(times).toEqual([0, 0, 0, 1100]);
        } finally { vi.useRealTimers(); }
    });

    it('honours the smaller legacy limit', async () => {
        const client = {} as PocketBase;
        setLegacyBatches(client, true);
        await expect(reserveCreates(client, 'list_items', 21)).rejects.toThrow(RangeError);
        await expect(reserveCreates(client, 'shopping_items', batchSize(client))).resolves.toBeUndefined();
    });
});

describe('list reads', () => {
    const catalog = { list_categories: [], list_items: [], list_disabled_categories: [], list_disabled_products: [] };
    const response = { list: { id: 'list1' }, full: true, catalog, items: [record], deleted: [], cursor: 'next' };
    it('sends the previous cursor with a single request', async () => {
        const send = vi.fn().mockResolvedValueOnce(response).mockResolvedValueOnce({ ...response, full: false, items: [] });
        const read = listReader({ send } as unknown as PocketBase, 'list1');
        const result = await read();
        await read(result.cursor);
        expect(send).toHaveBeenLastCalledWith('/api/shoplist/lists/list1/sync', expect.objectContaining({ query: { since: 'next' } }));
        expect(send).toHaveBeenCalledTimes(2);
    });

    it('falls back only for a server without the sync route', async () => {
        const send = vi.fn().mockRejectedValue({ status: 404 });
        const getFullList = vi.fn().mockResolvedValue([]);
        const collection = vi.fn(() => ({ getOne: vi.fn().mockResolvedValue(response.list), getFullList }));
        const client = { send, collection, filter: vi.fn() } as unknown as PocketBase;
        const read = listReader(client, 'list1');
        expect(batchSize(client)).toBe(100);
        expect((await read()).full).toBe(true);
        await read();
        expect(send).toHaveBeenCalledTimes(1);
        expect(getFullList).toHaveBeenCalledTimes(10);
        expect(batchSize(client)).toBe(15);
    });

    it('uses the legacy APIs when the v1.13 SPA returns HTML for unknown routes', async () => {
        const client = new PocketBase('http://127.0.0.1:8090');
        const requests: string[] = [];
        vi.stubGlobal('fetch', async (url: string) => {
            requests.push(url);
            if (url.endsWith('/sync')) return new Response('<!doctype html>', { headers: { 'Content-Type': 'text/html; charset=utf-8' } });
            if (url.endsWith('/list1')) return Response.json(response.list);
            return Response.json({ items: url.includes('shopping_items') ? [record] : [] });
        });
        try {
            const read = listReader(client, 'list1');
            expect(await read()).toMatchObject({ full: true, items: [record] });
            await read();
            expect(requests.filter(url => url.endsWith('/sync'))).toHaveLength(1);
        } finally { vi.unstubAllGlobals(); }
    });

    it('rejects an incomplete catalog before applying any rows', async () => {
        const send = vi.fn().mockResolvedValue({ ...response, catalog: {} });
        const read = listReader({ send } as unknown as PocketBase, 'list1');
        await expect(read()).rejects.toThrow('Invalid list response');
    });

    it.each([401, 403, 429, 500])('keeps wrapped HTTP %i failures out of the single-row fallback', status => {
        const error = { status: 400, response: { data: { requests: { 20: { response: { status } } } } } };
        expect(() => canSplitBatch(error)).toThrow(expect.objectContaining({ status }));
        expect(canSplitBatch({ status: 400 })).toBe(true);
    });

    it.each([401, 403, 429, 500])('never clears data after HTTP %i', async status => {
        const collection = vi.fn();
        const read = listReader({ send: vi.fn().mockRejectedValue({ status }), collection } as unknown as PocketBase, 'list1');
        await expect(read()).rejects.toMatchObject({ status });
        expect(collection).not.toHaveBeenCalled();
    });

    it('rejects deltas on startup and foreign list data', async () => {
        const send = vi.fn().mockResolvedValueOnce({ ...response, full: false })
            .mockResolvedValueOnce({ ...response, items: [{ ...record, list: 'other' }] });
        const read = listReader({ send } as unknown as PocketBase, 'list1');
        await expect(read()).rejects.toThrow('Invalid list response');
        await expect(read()).rejects.toThrow('Invalid list response');
    });
});
