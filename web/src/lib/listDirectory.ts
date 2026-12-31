import { useShopStore, type SavedList, type ShopState } from '../store/shopStore';
import { isAccountSession } from '../utils/auth';
import { localId } from './localId';
import { pb, normalizeServerUrl } from './pocketbase';
import type { DirectoryEntry } from '../types';
import { ListAccessChanged, listDirectory, patchListDetails, removeMembership } from './listApi';

const state = useShopStore.getState;
let revision = 0;
let applied = 0;

// Never let a GET issued before a confirmed leave or rejoin undo that action.
export function invalidateDirectory() { applied = ++revision; }

export function captureList(list: SavedList) {
    return { list, server: state().serverUrl, client: pb, userId: pb.authStore.record?.id };
}
export type ListTarget = ReturnType<typeof captureList>;

function currentList(target: ListTarget): SavedList | undefined {
    if (pb !== target.client || target.server !== state().serverUrl || target.userId !== pb.authStore.record?.id) return;
    return state().lists.find(l => l.id === target.list.id && l.recordId === target.list.recordId &&
        l.isLocal === target.list.isLocal && (l.recordId || l.code === target.list.code));
}

export interface RemovalPlan {
    target: ListTarget;
    local: boolean;
    account: boolean;
    access?: DirectoryEntry;
}

export async function planRemoval(target: ListTarget): Promise<RemovalPlan> {
    const list = currentList(target);
    if (!list) throw new ListAccessChanged();
    if (list.isLocal && !list.code && !list.recordId) return { target, local: true, account: false };
    if (!target.userId || !list.recordId || list.isLocal) throw new ListAccessChanged();
    const directory = await listDirectory(target.client, target.userId);
    if (!currentList(target)) throw new ListAccessChanged();
    return { target, local: false, account: isAccountSession(target.client.authStore),
        access: directory.lists.find(l => l.id === list.recordId) };
}

export function hasUnsyncedWork(s: ShopState, id: string) {
    const list = s.lists.find(l => l.id === id);
    if (!list?.recordId) return false;
    const cache = id === s.activeListId ? s : s.listCaches[id];
    const origin = normalizeServerUrl(s.serverUrl || pb.baseURL);
    return Boolean(list.pendingEmoji || list.pendingName || cache?.deletedItemIds?.length ||
        cache?.items.some(i => i.dirty || i.id.startsWith('local_')) ||
        s.catalogEntries.some(e => e.origin === origin && e.listId === id && e.revision > e.acknowledged));
}

export async function confirmRemoval({ target, local, account, access }: RemovalPlan, everyone: boolean) {
    const list = currentList(target);
    if (!list || (everyone && (!access || access.role === 'guest'))) throw new ListAccessChanged();
    if (local) {
        if (!list.isLocal || list.code || list.recordId) throw new ListAccessChanged();
    } else {
        if (!target.userId || !list.recordId || isAccountSession(target.client.authStore) !== account) throw new ListAccessChanged();
        if (access) {
            if (list.recordId !== access.id) throw new ListAccessChanged();
            await removeMembership(target.client, target.userId, access, everyone);
        } else if ((await planRemoval(target)).access) {
            throw new ListAccessChanged();
        }
        invalidateDirectory();
        if (target.client !== pb || target.userId !== pb.authStore.record?.id || target.server !== state().serverUrl) return;
    }
    // A membership event can already have discarded the list by the time
    // the POST acknowledgement arrives. Never switch or remove twice.
    if (!currentList(target)) return;
    const ids = state().lists.filter(l => l.id === list.id ||
        (!local && !l.isLocal && l.recordId === list.recordId)).map(l => l.id);
    state().discardLists(new Set(ids));
}

export function editSavedList(target: ListTarget, name: string | null, emoji: string) {
    const list = currentList(target);
    if (!list) throw new ListAccessChanged();
    const changedName = name !== target.list.name;
    const changedEmoji = emoji !== target.list.emoji;
    const next = {
        ...list,
        ...(changedName ? { name, pendingName: !!list.recordId || !!list.code } : {}),
        ...(changedEmoji ? { emoji, pendingEmoji: !!list.recordId || emoji !== '🛒' } : {}),
    };
    if (!changedName && !changedEmoji) return;
    invalidateDirectory();
    useShopStore.setState(s => ({
        lists: s.lists.map(l => l.id === list.id ? next : l),
        ...(s.activeListId === list.id ? { listName: next.name } : {}),
        ...(s.listCaches[list.id] ? { listCaches: { ...s.listCaches, [list.id]: { ...s.listCaches[list.id], listName: next.name } } } : {}),
    }));
    if (state().activeListId !== next.id && next.recordId && navigator.onLine) {
        void syncListDetails(next).catch(() => { /* Keep saved edits for the next refresh. */ });
    }
}

// Active and background edits share a single writer per saved list. If the
// user edits again during a request, only the matching fields are acknowledged.
const writers = new Map<string, Promise<void>>();
export async function syncListDetails(list: SavedList) {
    const target = captureList(list);
    while (writers.has(list.id)) await writers.get(list.id);
    const current = currentList(target);
    if (!current || !current.recordId || current.isLocal || !target.userId || (!current.pendingName && !current.pendingEmoji)) return;
    const request = patchListDetails(target.client, current);
    const done = request.then(() => {}, () => {});
    writers.set(list.id, done);
    try {
        const result = await request;
        const latest = currentList(target);
        if (!latest) return;
        invalidateDirectory();
        useShopStore.setState(s => ({ lists: s.lists.map(l => l.id === current.id ? {
            ...l, pendingName: l.pendingName && (!current.pendingName || l.name !== current.name),
            pendingEmoji: l.pendingEmoji && (!current.pendingEmoji || l.emoji !== current.emoji),
        } : l) }));
        return result;
    } finally {
        if (writers.get(list.id) === done) writers.delete(list.id);
    }
}

export async function refreshLists(select = false, current: () => boolean = () => true): Promise<number> {
    const client = pb;
    const user = client.authStore.record?.id;
    const before = state();
    if (!user || !current()) return 0;
    const request = ++revision;
    const directory = await listDirectory(client, user, true);
    if (!current() || client !== pb || pb.authStore.record?.id !== user || before.serverUrl !== state().serverUrl || request < applied) return 0;
    applied = request;
    const removed = new Set(directory.removed);
    const bindings = new Map(before.lists.filter(l => !l.isLocal).map(l => [l.id, l.recordId]));
    const discard = state().lists.filter(l => !l.isLocal && l.recordId && removed.has(l.recordId) && bindings.get(l.id) === l.recordId);
    if (discard.length) state().discardLists(new Set(discard.map(l => l.id)));

    const entries = directory.lists.filter(l => l.role !== 'guest');
    const remote = new Map(entries.map(l => [l.id, l]));
    const s = state();
    const known = new Set(s.lists.filter(l => !l.isLocal).map(l => l.recordId));
    const caches = { ...s.listCaches };
    let changed = false;
    const lists = s.lists.map(list => {
        // The active list has a versioned stream. Do not overwrite that
        // stream with directory data that may have been read earlier.
        if (list.id === s.activeListId || list.isLocal || !list.recordId) return list;
        const entry = remote.get(list.recordId);
        if (!entry || bindings.get(list.id) !== list.recordId) return list;
        const name = list.pendingName ? list.name : entry.name || null;
        const emoji = list.pendingEmoji ? list.emoji : entry.emoji || list.emoji || '🛒';
        if (name === list.name && emoji === list.emoji) return list;
        changed = true;
        if (caches[list.id]) caches[list.id] = { ...caches[list.id], listName: name };
        return { ...list, name, emoji };
    });
    if (isAccountSession(client.authStore)) {
        for (const entry of entries) {
            if (known.has(entry.id)) continue;
            lists.push({ id: `list_${localId()}`, name: entry.name || null, emoji: entry.emoji || '🛒',
                code: null, recordId: entry.id, isLocal: false });
            changed = true;
        }
    }
    if (changed) useShopStore.setState({ lists, listCaches: caches });
    if (select && !remote.has(s.sync.recordId || '')) {
        const target = lists.find(l => l.recordId && remote.has(l.recordId));
        if (target) state().switchList(target.id);
    }
    for (const list of lists) {
        if (list.id !== state().activeListId && list.recordId && remote.has(list.recordId) && (list.pendingEmoji || list.pendingName)) {
            void syncListDetails(list).catch(() => { /* Deferred until online. */ });
        }
    }
    return entries.length;
}
