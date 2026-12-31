import type { RecordModel } from 'pocketbase';
import type { Directory, DirectoryEntry } from '../types';
import type { SavedList } from '../store/shopStore';
import type { ListMetadata } from './listSync';
import type { pb } from './pocketbase';

export class ServerUpgradeRequired extends Error {}
export class ListAccessChanged extends Error {}

type Client = typeof pb;
const timeout = () => typeof AbortSignal.timeout === 'function' ? AbortSignal.timeout(15_000) : undefined;
const unsupported = (error: unknown) => [404, 405].includes((error as { status?: number })?.status || 0);
const html = (value: unknown) => typeof value === 'string' && /^\s*<(?:!doctype|html)/i.test(value);
const identifier = (value: unknown) => typeof value === 'string' && /^[a-zA-Z0-9_-]+$/.test(value);

export function checkedDirectory(value: Directory, userId: string): Directory {
    if (!userId || value?.userId !== userId) throw new ListAccessChanged();
    if (!Array.isArray(value.lists) || !Array.isArray(value.removed) ||
        value.lists.some(l => !identifier(l?.id) || !identifier(l.membershipId) ||
            !['owner', 'admin', 'guest'].includes(l.role) || typeof l.name !== 'string' || typeof l.emoji !== 'string') ||
        !value.removed.every(identifier)) throw new Error('Invalid list directory');
    const ids = [...value.lists.map(l => l.id), ...value.removed];
    if (new Set(ids).size !== ids.length) throw new Error('Conflicting list directory');
    return value;
}

export async function listDirectory(client: Client, userId: string, allowLegacy = false): Promise<Directory> {
    try {
        let fallback = false;
        const value = await client.send<Directory>('/api/shoplist/lists/mine', {
            method: 'GET', requestKey: null, cache: 'no-store', signal: timeout(),
            // 1.17 serves the web app for unknown GETs. The SDK otherwise
            // converts that response to an object with no user ID.
            fetch: async (url, options) => {
                const response = await fetch(url, options);
                fallback = response.ok && !!response.headers.get('Content-Type')?.toLowerCase().startsWith('text/html');
                return response;
            },
        });
        if (!fallback && !html(value)) return checkedDirectory(value, userId);
    } catch (e) {
        if (!unsupported(e)) throw e;
    }
    // Older servers only support additive recovery. They cannot confirm
    // removal or distinguish an incomplete directory from a revoked link.
    if (!allowLegacy) throw new ServerUpgradeRequired();
    const members = await client.collection('list_members').getFullList<RecordModel & { expand?: { list?: ListMetadata } }>({
        filter: client.filter('user = {:id}', { id: userId }), expand: 'list', requestKey: null,
    });
    const lists: DirectoryEntry[] = [];
    for (const member of members) {
        const list = member.expand?.list;
        if (!list?.id) continue;
        const name = list.data?.listName !== undefined ? list.data.listName : list.name === 'Shopping list' ? '' : list.name;
        lists.push({ id: list.id, membershipId: member.id, role: member.role === 'owner' ? 'owner' : 'admin',
            name: name || '', emoji: list.data?.emoji || '' });
    }
    return { userId, lists, removed: [] };
}

export async function removeMembership(client: Client, userId: string, entry: DirectoryEntry, everyone: boolean) {
    if (everyone && entry.role === 'guest') throw new ListAccessChanged();
    const scope = everyone ? 'everyone' : 'me';
    const receipt = await client.send<{ id: string; scope: string; userId: string }>(`/api/shoplist/lists/${entry.id}/remove`, {
        method: 'POST', body: { membershipId: entry.membershipId, scope }, requestKey: null, signal: timeout(),
    });
    if (receipt?.id !== entry.id || receipt.userId !== userId || receipt.scope !== scope) throw new ListAccessChanged();
}

export async function patchListDetails(client: Client, local: SavedList): Promise<ListMetadata> {
    const id = local.recordId;
    if (!id || local.isLocal || (!local.pendingName && !local.pendingEmoji)) throw new ListAccessChanged();
    const body = {
        ...(local.pendingName ? { name: local.name || '' } : {}),
        ...(local.pendingEmoji ? { emoji: local.emoji } : {}),
    };
    try {
        const result = await client.send<ListMetadata>(`/api/shoplist/lists/${id}/details`, { method: 'PATCH', body, requestKey: null, signal: timeout() });
        if (!html(result)) {
            if (result?.id !== id) throw new ListAccessChanged();
            return result;
        }
    } catch (e) {
        if (!unsupported(e)) throw e;
    }
    // Maintain compatibility with pre-1.18 servers. Read a fresh snapshot so
    // an emoji edit does not replace unrelated fields with an old cache.
    const lists = client.collection('shopping_lists');
    const current = await lists.getOne<ListMetadata>(id, { requestKey: null });
    const data = { ...current.data,
        ...(local.pendingName ? { listName: local.name } : {}),
        ...(local.pendingEmoji ? { emoji: local.emoji } : {}) };
    return lists.update<ListMetadata>(id, { data }, { requestKey: null });
}
