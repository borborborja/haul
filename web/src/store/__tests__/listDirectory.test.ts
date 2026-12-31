import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { checkedDirectory, ListAccessChanged, ServerUpgradeRequired } from '../../lib/listApi';
import type { SavedList } from '../shopStore';
import type { ShopItem } from '../../types';

const mocks = vi.hoisted(() => ({
    send: vi.fn(), getFullList: vi.fn(), getOne: vi.fn(), update: vi.fn(),
    authStore: { isValid: true, record: { id: 'alice', collectionName: 'users', account_type: 'account' } },
}));
vi.mock('../../lib/pocketbase', () => ({
    pb: { baseURL: 'https://a.example', authStore: mocks.authStore, send: mocks.send, filter: () => '',
        collection: () => ({ getFullList: mocks.getFullList, getOne: mocks.getOne, update: mocks.update }) },
    normalizeServerUrl: (url: string) => url.replace(/\/+$/, ''),
}));
vi.mock('../../lib/itemWriteQueue', () => ({ enqueueItemUpdate: vi.fn(), enqueueItemDelete: vi.fn(), itemQueue: { clear: vi.fn() } }));

let store: typeof import('../shopStore').useShopStore;
let api: typeof import('../../lib/listDirectory');
const linked: SavedList = { id: 'saved', name: 'Home', emoji: '🏠', recordId: 'remote', code: 'CODE', isLocal: false };
const local: SavedList = { id: 'mine', name: null, emoji: '🥕', recordId: null, code: null, isLocal: true };
const entry = { id: 'remote', membershipId: 'member', role: 'owner' as const, name: 'House', emoji: '🍞' };
const directory = { userId: 'alice', lists: [entry], removed: [] as string[] };
const removed = { userId: 'alice', lists: [], removed: ['remote'] };
const item: ShopItem = { id: 'milk', name: 'Milk', category: 'dairy', checked: false, note: '', inList: true };
const storage = { getItem: vi.fn(() => 'CODE'), setItem: vi.fn(), removeItem: vi.fn() };
const base = 'https://a.example';
const cache = { listName: 'Home', items: [item], code: 'CODE', recordId: 'remote' };

beforeAll(async () => {
    vi.stubGlobal('localStorage', { ...storage, getItem: () => null });
    vi.stubGlobal('window', { matchMedia: () => ({ matches: false }), localStorage });
    vi.stubGlobal('navigator', { onLine: true });
    store = (await import('../shopStore')).useShopStore;
    api = await import('../../lib/listDirectory');
    vi.stubGlobal('localStorage', storage);
});

beforeEach(() => {
    vi.clearAllMocks();
    mocks.send.mockReset();
    mocks.authStore.record.id = 'alice';
    mocks.authStore.record.account_type = 'account';
    const initial = store.getInitialState();
    store.setState({ ...initial, serverUrl: base, lists: [linked, local], listName: linked.name,
        activeListId: linked.id, items: [item], listCaches: { mine: { ...cache, code: null, listName: null, recordId: null, items: [] } },
        sync: { ...initial.sync, recordId: 'remote', connected: true, code: 'CODE', owner: true,
            syncHistory: [{ code: 'CODE', lastUsed: 1 }, { code: 'KEEP', lastUsed: 2 }] } }, true);
});

describe('list removal scopes', () => {
    it('never applies an incomplete, contradictory or foreign directory', async () => {
        for (const invalid of [{ ...directory, userId: 'bob' }, { ...directory, lists: [entry, entry] },
            { ...directory, removed: ['remote'] }, { ...directory, removed: [''] }, { ...directory, lists: [{ ...entry, membershipId: '' }] }]) {
            expect(() => checkedDirectory(invalid, 'alice')).toThrow();
        }
        mocks.send.mockResolvedValueOnce({ ...directory, lists: [] });
        await api.refreshLists();
        expect(store.getState().lists).toEqual([linked, local]);
        mocks.send.mockRejectedValueOnce({ status: 503 });
        await expect(api.refreshLists()).rejects.toMatchObject({ status: 503 });
        expect(store.getState().items).toEqual([item]);
    });

    it('requires the current server membership and a matching full receipt', async () => {
        mocks.send.mockResolvedValueOnce(directory).mockResolvedValueOnce({ id: 'remote', scope: 'everyone', userId: 'alice' });
        const plan = await api.planRemoval(api.captureList(linked));
        await expect(api.confirmRemoval(plan, false)).rejects.toBeInstanceOf(ListAccessChanged);
        expect(mocks.send).toHaveBeenLastCalledWith('/api/shoplist/lists/remote/remove',
            expect.objectContaining({ method: 'POST', body: { membershipId: 'member', scope: 'me' } }));
        expect(store.getState().lists).toEqual([linked, local]);
        mocks.authStore.record.id = 'other';
        await expect(api.confirmRemoval(plan, true)).rejects.toBeInstanceOf(ListAccessChanged);
        expect(mocks.send).toHaveBeenCalledTimes(2);
    });

    it('prevents a guest from requesting a global deletion even when saved with a code', async () => {
        mocks.send.mockResolvedValueOnce({ ...directory, lists: [{ ...entry, role: 'guest' }] });
        const plan = await api.planRemoval(api.captureList(linked));
        await expect(api.confirmRemoval(plan, true)).rejects.toBeInstanceOf(ListAccessChanged);
        expect(mocks.send).toHaveBeenCalledTimes(1);
    });

    it('preserves local data on earlier servers and keeps additive recovery available', async () => {
        mocks.send.mockResolvedValueOnce('<!doctype html>').mockRejectedValueOnce({ status: 405 });
        await expect(api.planRemoval(api.captureList(linked))).rejects.toBeInstanceOf(ServerUpgradeRequired);
        mocks.getFullList.mockResolvedValueOnce([{ id: 'anotherMember', expand: { list: { id: 'work', name: 'Work', data: { emoji: '💼' } } } }]);
        await api.refreshLists();
        expect(store.getState().lists.map(l => l.recordId)).toEqual(['remote', null, 'work']);
    });

    it('discards all copies of a linked list and no local copies or other workspaces', async () => {
        store.setState({
            lists: [linked, { ...linked, id: 'duplicate' }, { ...local, recordId: 'remote' }],
            autoClearScheduled: 123, listCaches: { ...store.getState().listCaches, duplicate: cache },
            catalogInitializedScopes: [base + '\nsaved\nremote', base + '\nduplicate\nremote', base + '\nmine\n', 'https://b.example\nsaved\nremote'],
        });
        mocks.send.mockResolvedValueOnce(removed);
        await api.refreshLists();
        const s = store.getState();
        expect(s.lists.map(l => l.id)).toEqual(['mine']);
        expect(s.items).toEqual([]);
        expect(s.activeListId).toBe('mine');
        expect(s.listCaches.duplicate).toBeUndefined();
        expect(s.catalogInitializedScopes).toEqual([base + '\nmine\n', 'https://b.example\nsaved\nremote']);
        expect(s.autoClearScheduled).toBeNull();
        expect(s.sync.owner).toBe(false);
        expect(s.sync.recordId).toBeNull();
        expect(s.lists[0].recordId).toBeNull();
        expect(s.sync.syncHistory.map(h => h.code)).toEqual(['KEEP']);
        expect(storage.removeItem).toHaveBeenCalledWith('shopListSyncCode');
    });

    it('does not let a delayed recovery undo a confirmed removal', async () => {
        let resume!: () => void;
        mocks.send.mockResolvedValueOnce(directory)
            .mockImplementationOnce(() => new Promise(resolve => { resume = () => resolve(directory); }))
            .mockResolvedValueOnce({ id: 'remote', userId: 'alice', scope: 'me' });
        const plan = await api.planRemoval(api.captureList(linked));
        const old = api.refreshLists();
        await api.confirmRemoval(plan, false);
        resume();
        await old;
        expect(store.getState().lists).toEqual([local]);
        mocks.send.mockResolvedValueOnce(directory);
        await api.refreshLists();
        expect(store.getState().lists[1].recordId).toBe('remote');
    });

    it('leaves replacement bindings and other sessions untouched during a read', async () => {
        mocks.send.mockResolvedValue(removed);
        const first = api.refreshLists();
        store.setState({ lists: [{ ...linked, recordId: 'other' }, local] });
        await first;
        expect(store.getState().lists).toHaveLength(2);
        store.setState({ lists: [linked, local] });
        const second = api.refreshLists();
        mocks.authStore.record.id = 'other';
        await second;
        expect(store.getState().lists).toEqual([linked, local]);
    });

    it('removes only the selected inactive local list and keeps the active connection', async () => {
        const plan = await api.planRemoval(api.captureList(local));
        await api.confirmRemoval(plan, false);
        expect(mocks.send).not.toHaveBeenCalled();
        expect(store.getState().lists).toEqual([linked]);
        expect(store.getState().sync.connected).toBe(true);
        expect(store.getState().items).toEqual([item]);
        expect(store.getState().listCaches).toEqual({});
    });

    it('rechecks a revoked copy in case the user was invited back while confirming', async () => {
        mocks.send.mockResolvedValueOnce({ ...directory, lists: [] }).mockResolvedValueOnce(directory);
        const plan = await api.planRemoval(api.captureList(linked));
        expect(plan.access).toBeUndefined();
        await expect(api.confirmRemoval(plan, false)).rejects.toBeInstanceOf(ListAccessChanged);
        expect(store.getState().lists).toEqual([linked, local]);
    });
});

describe('list details', () => {
    it('keeps a simultaneous name change while patching only the emoji', async () => {
        const target = api.captureList(linked);
        store.setState({ listName: 'New', lists: [{ ...linked, name: 'New' }, local] });
        api.editSavedList(target, 'Home', '☕');
        expect(store.getState().listName).toBe('New');
        const list = store.getState().lists[0];
        expect(list.pendingEmoji).toBe(true);
        mocks.send.mockResolvedValueOnce({ id: 'remote', data: { emoji: '☕' } });
        await api.syncListDetails(list);
        expect(mocks.send).toHaveBeenCalledWith('/api/shoplist/lists/remote/details',
            expect.objectContaining({ method: 'PATCH', body: { emoji: '☕' } }));
        expect(store.getState().lists[0].pendingEmoji).toBe(false);
    });

    it('keeps a newer local edit pending after the previous write finishes', async () => {
        api.editSavedList(api.captureList(linked), null, '🍞');
        mocks.send.mockResolvedValueOnce({ id: 'remote', data: { listName: null, emoji: '🍞' } });
        const list = store.getState().lists[0];
        const saving = api.syncListDetails(list);
        api.editSavedList(api.captureList(list), null, '🍎');
        await saving;
        expect(store.getState().lists[0]).toMatchObject({ name: null, emoji: '🍎', pendingEmoji: true, pendingName: false });
    });

    it('keeps pending fields when refreshing an inactive list, then retries its write', async () => {
        store.getState().switchList('mine');
        mocks.send.mockRejectedValueOnce({ status: 503 });
        api.editSavedList(api.captureList(linked), 'Home', '🍎');
        await vi.waitFor(() => expect(mocks.send).toHaveBeenCalledTimes(1));
        mocks.send.mockResolvedValueOnce(directory).mockResolvedValueOnce({ id: 'remote' });
        await api.refreshLists();
        await vi.waitFor(() => expect(store.getState().lists[0].pendingEmoji).toBe(false));
        expect(store.getState().activeListId).toBe('mine');
        store.getState().switchList('saved');
        expect(store.getState().listName).toBe('House');
        expect(store.getState().lists[0].emoji).toBe('🍎');
    });

    it('merges legacy data without losing unrelated fields', async () => {
        api.editSavedList(api.captureList(linked), 'Home', '💼');
        mocks.send.mockRejectedValueOnce({ status: 404 });
        mocks.getOne.mockResolvedValueOnce({ id: 'remote', data: { listName: 'Renamed', legacy: 3 } });
        mocks.update.mockResolvedValueOnce({ id: 'remote', data: { emoji: '💼' } });
        await api.syncListDetails(store.getState().lists[0]);
        expect(mocks.update).toHaveBeenCalledWith('remote', { data: { listName: 'Renamed', legacy: 3, emoji: '💼' } }, { requestKey: null });
    });
});
