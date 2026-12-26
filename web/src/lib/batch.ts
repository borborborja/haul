import type PocketBase from 'pocketbase';

// v1.13 counts subrequests against PocketBase's default 20 creates/5s.
// A legacy server can still accept a big paste in smaller bursts.
const legacyServers = new WeakSet<PocketBase>();
export function setLegacyBatches(client: PocketBase, legacy: boolean) {
    if (legacy) legacyServers.add(client);
    else legacyServers.delete(client);
}
export const batchSize = (client: PocketBase) => legacyServers.has(client) ? 15 : 100;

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
