import { useEffect } from 'react';
import { catalogStatus } from '../store/productActions';
import { useShopStore } from '../store/shopStore';
import { ensureGuestSession, pb } from '../lib/pocketbase';
import { hasPendingWrite, parsePbDate } from '../lib/syncMeta';
import { itemQueue } from '../lib/itemWriteQueue';
import { mergeRemoteItems, type ItemRecord } from '../lib/itemSync';
import { catalogCollections, catalogRows, listReader, pushPendingItems, type ListMetadata } from '../lib/listSync';
import { syncListDetails } from '../lib/listDirectory';
import { triggerHaptic } from '../utils/haptics';
import type { ShopItem } from '../types';

const state = useShopStore.getState;
const statusOf = (error: unknown) => (error as { status?: number }).status ?? 0;

// The cursor belongs to one list, client and account. A fresh session always
// gets a full snapshot before applying deltas. The durable outbox lives in the
// store, so losing a browser tab never loses unsent edits.
export function useListSync() {
    const listId = useShopStore(s => s.activeListId);
    const id = useShopStore(s => s.sync.recordId);
    const legacyCode = useShopStore(s => s.sync.recordId ? null : s.sync.code);
    const server = useShopStore(s => s.serverUrl);
    const user = useShopStore(s => s.auth.userId);
    const quantity = useShopStore(s => s.quantitySupported);

    useEffect(() => state().refreshCatalogProjection(), [listId, id, server, quantity]);
    // Acknowledging a purchase should not rebuild the whole catalog.
    useEffect(() => useShopStore.subscribe((s, old) => {
        if (s.items === old.items) return;
        const next = catalogStatus(s);
        if (s.catalogSyncStatus !== next.catalogSyncStatus || s.catalogSyncError !== next.catalogSyncError) {
            useShopStore.setState(next);
        }
    }), []);

    useEffect(() => {
        if (id || !legacyCode) return;
        let cancelled = false;
        const client = pb;
        const reconnect = async () => {
            if (!navigator.onLine || !await ensureGuestSession() || cancelled) return;
            try {
                const principal = client.authStore.record?.id;
                const list = await client.send<{ id: string; userId?: string; removed?: boolean }>('/api/shoplist/lists/join', {
                    method: 'POST', body: { code: legacyCode, restore: true },
                });
                if (cancelled || client !== pb || !principal || principal !== client.authStore.record?.id ||
                    state().activeListId !== listId || state().sync.code !== legacyCode || state().sync.recordId) return;
                if (list.removed === true) {
                    if (list.userId !== principal || !list.id) throw new Error('Unconfirmed list removal');
                    state().discardLists(new Set(state().lists.filter(l => l.id === listId ||
                        (!l.isLocal && l.recordId === list.id)).map(l => l.id)));
                } else if (list.id) state().setSyncState({ recordId: list.id, connected: true });
            } catch {
                if (!cancelled) state().setSyncState({ transport: 'error' });
            }
        };
        void reconnect();
        window.addEventListener('online', reconnect);
        window.addEventListener('haul:sync', reconnect);
        return () => {
            cancelled = true;
            window.removeEventListener('online', reconnect);
            window.removeEventListener('haul:sync', reconnect);
        };
    }, [legacyCode, listId, id, server, user]);

    useEffect(() => {
        if (!id) return;
        const client = pb;
        const read = listReader(client, id);
        let stopped = false;
        const current = () => !stopped && client === pb && state().sync.recordId === id &&
            state().activeListId === listId && state().auth.userId === user;
        let cursor = '';
        let lastRead = 0;
        let attempts = 0;
        let pulling = false;
        let followUp = false;
        let ready = false;
        let listening = false;
        let subscribed = false;
        let live = false;
        let metadata: ListMetadata | undefined;
        let pullTimer: ReturnType<typeof setTimeout>;
        let pushTimer: ReturnType<typeof setTimeout>;
        let catalogTimer: ReturnType<typeof setTimeout>;
        let closingGap = false;
        const removedDuringRead = new Set<string>();
        const subscriptions: Array<() => Promise<void>> = [];
        const activeList = () => state().lists.find(l => l.id === listId);
        const offline = () => {
            if (!current()) return;
            live = false;
            clearTimeout(pullTimer);
            state().setSyncState({ transport: 'offline' });
        };
        const later = (delay: number) => {
            clearTimeout(pullTimer);
            if (current() && navigator.onLine && !document.hidden) {
                pullTimer = setTimeout(() => void pull(), delay);
            }
        };
        const failed = (error: unknown, readingList = false) => {
            if (!current()) return;
            if (!navigator.onLine) { offline(); return; }
            const status = statusOf(error);
            const denied = [400, 401, 403, 404].includes(status);
            const accessDenied = readingList && [401, 403, 404].includes(status);
            if (accessDenied) ready = false;
            state().setSyncState({ transport: denied ? 'error' : 'retrying', msgType: 'error',
                ...(accessDenied ? { accessDenied: true, connected: false, owner: false } : {}) });
            later(denied ? 60000 : Math.min(60000, Math.max(status === 429 ? 5000 : 0, 1500 * 2 ** attempts++)));
        };
        const applyMetadata = (list: ListMetadata) => {
            if (!current() || list.id !== id || parsePbDate(list.updated) < parsePbDate(metadata?.updated)) return;
            metadata = list;
            const local = activeList();
            const name = local?.pendingName ? state().listName : list.data?.listName !== undefined
                ? list.data.listName : list.name === 'Shopping list' ? null : list.name || state().listName;
            const emoji = local?.pendingEmoji ? local.emoji : list.data?.emoji || local?.emoji || '🛒';
            const code = list.invite_code || state().sync.code;
            if (name !== state().listName || local?.name !== name || emoji !== local?.emoji || code !== state().sync.code) {
                useShopStore.setState(s => ({
                    listName: name, sync: { ...s.sync, code },
                    lists: s.lists.map(l => l.id === listId ? { ...l, name, emoji, code } : l),
                }));
            }
        };
        const pushMetadata = async () => {
            const local = activeList();
            if (!metadata || !local || (!local.pendingName && !local.pendingEmoji)) return;
            const result = await syncListDetails(local);
            if (result && current()) applyMetadata(result);
        };
        let pushing = false;
        let pushAgain = false;
        const push = async () => {
            if (!current() || !ready || !navigator.onLine) return;
            if (pushing) { pushAgain = true; return; }
            pushing = true;
            try {
                // A slow suggestion upload must not block a shopping item.
                await Promise.all([state().flushCatalogChanges(), pushPendingItems(id, current), pushMetadata()]);
            } catch (error) { failed(error); }
            finally {
                pushing = false;
                if (pushAgain && current()) { pushAgain = false; void push(); }
            }
        };
        // A paste produces one SSE event per row. Coalesce each short burst
        // before persisting the store and rendering the shopping list.
        let itemTimer: ReturnType<typeof setTimeout> | undefined;
        const events = new Map<string, { action: string; record: ItemRecord }>();
        const applyEvents = () => {
            clearTimeout(itemTimer);
            itemTimer = undefined;
            if (!events.size || !current()) return;
            const records: ItemRecord[] = [];
            const removed: string[] = [];
            for (const { action, record } of events.values()) {
                if (action === 'delete') removed.push(record.id);
                else records.push(record);
            }
            events.clear();
            state().confirmItemBatch(records);
            const { items, deletedItemIds, sync } = state();
            const merged = mergeRemoteItems(items, records, [...deletedItemIds, ...removed], hasPendingWrite, undefined, false);
            useShopStore.setState({ items: merged, sync: { ...sync, lastSync: Date.now() } });
            if (records.length === 1) {
                const local = items.find(i => i.id === records[0].id);
                const next = merged.find(i => i.id === records[0].id);
                if (next && !local?.dirty) notify(local, next);
            }
        };
        const onItem = (action: string, record: ItemRecord) => {
            if (!current() || record.list !== id) return;
            if (action === 'delete' && pulling) removedDuringRead.add(record.id);
            events.set(record.id, { action, record });
            itemTimer ??= setTimeout(applyEvents, 25);
        };

        // Subscribe first where possible, then close the connection gap with
        // a delta. A proxy blocking SSE can never stall REST reads or writes.
        const subscribe = async () => {
            if (listening || !current()) return;
            listening = true;
            const filter = client.filter('list = {:id}', { id });
            const attach = async (subscription: Promise<() => Promise<void>>) => {
                const unsubscribe = await subscription;
                if (!current()) { await unsubscribe(); return; }
                subscriptions.push(unsubscribe);
            };
            const results = await Promise.allSettled([
                attach(client.realtime.subscribe('PB_CONNECT', () => {
                    if (!current() || !subscribed) return;
                    live = true;
                    void pull(true);
                })),
                attach(client.collection('shopping_items').subscribe<ItemRecord>('*', event => onItem(event.action, event.record), { filter })),
                attach(client.collection('shopping_lists').subscribe<ListMetadata>(id, event => {
                    if (!current()) return;
                    if (event.action === 'update') applyMetadata(event.record);
                    if (event.action === 'delete') failed({ status: 404 }, true);
                })),
                ...catalogCollections.map(collection => attach(client.collection(collection).subscribe('*', event => {
                    if (!current() || event.record.list !== id) return;
                    // One refresh per burst instead of four reads per row.
                    clearTimeout(catalogTimer);
                    catalogTimer = setTimeout(() => void pull(true), 180);
                }, { filter }))),
            ]);
            if (!current()) return;
            if (results.some(result => result.status === 'rejected')) {
                await Promise.allSettled(subscriptions.splice(0).map(unsubscribe => unsubscribe()));
                listening = false;
                live = false;
                if (ready) state().setSyncState({ transport: 'polling' });
                later(8000);
                return;
            }
            subscribed = true;
            live = client.realtime.isConnected;
            if (closingGap || ready) void pull(true);
        };

        async function pull(force = false) {
            if (!current()) return;
            if (!navigator.onLine) { offline(); return; }
            if (pulling) { if (force) followUp = true; return; }
            pulling = true;
            clearTimeout(pullTimer);
            removedDuringRead.clear();
            try {
                if (!ready) {
                    state().setSyncState({ transport: 'connecting', connected: false, owner: false });
                    if (!await ensureGuestSession()) throw new Error('Session unavailable');
                }
                if (!current()) return;
                if (!listening) {
                    // Bound the initial wait for the subscription handshake.
                    await Promise.race([subscribe(), new Promise(resolve => setTimeout(resolve, 600))]);
                    if (!current()) return;
                    closingGap = !subscribed;
                }
                const snapshot = new Set(state().items.map(i => i.id));
                const started = Date.now();
                const changes = await read(cursor);
                if (!current()) return;
                applyEvents();
                applyMetadata(changes.list);
                if (changes.full || changes.items.length || changes.deleted.length) {
                    state().confirmItemBatch(changes.items);
                    const { items, deletedItemIds } = state();
                    const deleted = [...deletedItemIds, ...changes.deleted, ...removedDuringRead];
                    const merged = mergeRemoteItems(items, changes.items, deleted, hasPendingWrite, snapshot, changes.full);
                    useShopStore.setState({ items: merged });
                }
                if (changes.catalog) state().mergeCatalogSnapshot(catalogRows(changes.catalog), started);
                cursor = changes.cursor;
                lastRead = Date.now();
                ready = true;
                attempts = 0;
                state().setSyncState({ connected: true, owner: !!changes.list.invite_code, accessDenied: false,
                    transport: !navigator.onLine ? 'offline' : live ? 'live' : 'polling',
                    lastSync: lastRead, msg: '', msgType: 'success' });
                later(live ? 90000 : 10000);
                void state().checkAndAutoClear();
                void push();
            } catch (error) { failed(error, true); }
            finally {
                pulling = false;
                if (followUp && current()) { followUp = false; void pull(); }
            }
        }

        const disconnected = (topics: string[]) => {
            if (!current() || !topics.length) return;
            live = false;
            state().setSyncState({ transport: navigator.onLine ? 'polling' : 'offline' });
            later(4000);
        };
        const resume = () => {
            if (document.hidden) { clearTimeout(pullTimer); return; }
            if (Date.now() - lastRead > 2000 || !live) void pull();
            else later(90000);
        };
        const online = () => { live = subscribed && client.realtime.isConnected; void pull(true); };
        const manual = () => {
            if (!navigator.onLine) { offline(); return; }
            state().setSyncState({ transport: 'connecting' });
            itemQueue.flush();
            if (state().catalogSyncStatus === 'error') void state().retryCatalogChanges();
            void pull(true);
        };
        const unwatch = useShopStore.subscribe((s, old) => {
            if (!current()) return;
            if (s.items !== old.items && pulling) {
                const ids = new Set(s.items.map(i => i.id));
                old.items.forEach(i => { if (!ids.has(i.id)) removedDuringRead.add(i.id); });
            }
            if (s.sync.syncVersion !== old.sync.syncVersion || s.lists !== old.lists &&
                (activeList()?.pendingName || activeList()?.pendingEmoji)) {
                clearTimeout(pushTimer);
                pushTimer = setTimeout(() => void push(), 55);
            }
        });
        client.realtime.onDisconnect = disconnected;
        window.addEventListener('focus', resume);
        document.addEventListener('visibilitychange', resume);
        window.addEventListener('online', online);
        window.addEventListener('offline', offline);
        window.addEventListener('haul:sync', manual);
        void pull();
        return () => {
            stopped = true;
            unwatch();
            clearTimeout(pullTimer);
            clearTimeout(pushTimer);
            clearTimeout(catalogTimer);
            clearTimeout(itemTimer);
            if (client.realtime.onDisconnect === disconnected) client.realtime.onDisconnect = undefined;
            window.removeEventListener('focus', resume);
            document.removeEventListener('visibilitychange', resume);
            window.removeEventListener('online', online);
            window.removeEventListener('offline', offline);
            window.removeEventListener('haul:sync', manual);
            void Promise.allSettled(subscriptions.splice(0).map(unsubscribe => unsubscribe()));
        };
    }, [id, listId, server, user]);
}

function notify(local: ShopItem | undefined, item: ShopItem) {
    if (!('Notification' in window) || Notification.permission !== 'granted' || item.inList === false) return;
    const { notifyOnAdd, notifyOnCheck } = state();
    const added = notifyOnAdd && !item.checked && (!local || local.checked || local.inList === false);
    const bought = notifyOnCheck && item.checked && local && !local.checked;
    if (!added && !bought) return;
    try {
        new Notification('Haul', { body: `${added ? '+' : '✓'} ${item.name}`, icon: '/pwa-192x192.png', tag: 'shoplist-update' });
        triggerHaptic(100);
    } catch { /* Some mobile browsers only support service-worker notifications. */ }
}
