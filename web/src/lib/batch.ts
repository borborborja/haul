import type PocketBase from 'pocketbase';

// v1.13 counts subrequests against PocketBase's default 20 creates/5s.
// A legacy server can still accept a big paste in smaller bursts.
const legacyServers = new WeakSet<PocketBase>();
export function setLegacyBatches(client: PocketBase, legacy: boolean) {
    if (legacy) legacyServers.add(client);
    else legacyServers.delete(client);
}
export const batchSize = (client: PocketBase) => legacyServers.has(client) ? 15 : 100;

// Haul counts every create inside a batch. Keep the two high-volume
// collections independent, including across rapid list changes in one tab.
type Reservation = { expires: number; count: number };
const windows = new WeakMap<PocketBase, Map<string, Reservation[]>>();

function queueFor(client: PocketBase, key: string) {
    let queues = windows.get(client);
    if (!queues) windows.set(client, queues = new Map());
    let queue = queues.get(key);
    if (!queue) queues.set(key, queue = []);
    return queue;
}

export async function reserveCreates(client: PocketBase, collection: string, count: number) {
    const bulk = collection === 'shopping_items' || collection === 'list_items';
    const key = bulk ? collection : 'other';
    const limit = bulk && !legacyServers.has(client) ? 120 : 20;
    if (count < 1 || count > limit) throw new RangeError('Invalid create batch size');
    const rows = queueFor(client, key);
    // Both collections use /api/batch, which accepts three requests per second.
    const batches = count > 1 ? queueFor(client, '/api/batch') : null;
    for (;;) {
        const now = performance.now();
        while (rows.length && rows[0].expires <= now) rows.shift();
        while (batches?.length && batches[0].expires <= now) batches.shift();
        const rowWait = rows.reduce((n, batch) => n + batch.count, count) > limit ? rows[0].expires - now : 0;
        const batchWait = batches && batches.length >= 3 ? batches[0].expires - now : 0;
        if (!rowWait && !batchWait) {
            rows.push({ expires: now + 5200, count });
            batches?.push({ expires: now + 1100, count: 1 });
            return;
        }
        await new Promise(resolve => setTimeout(resolve, Math.ceil(Math.max(rowWait, batchWait))));
    }
}

// PocketBase wraps failures of individual requests in an HTTP 400. Only
// unsupported batches and row conflicts should fall back to single requests.
export function canSplitBatch(error: unknown): boolean {
    type Failure = { response?: { status?: number } };
    const e = error as { status?: number; response?: { data?: { requests?: Record<string, Failure> } } };
    const failures = Object.values(e.response?.data?.requests ?? {});
    const nested = failures.map(x => x.response?.status).find(status => status && ![400, 404, 405, 409, 413].includes(status));
    if (nested) throw Object.assign(new Error('Batch request failed', { cause: error }), { status: nested });
    return [400, 404, 405, 409, 413].includes(e.status ?? 0);
}
