import { useEffect } from 'react';
import { Capacitor } from '@capacitor/core';
import { pb, ensureGuestSession } from '../lib/pocketbase';
import { useShopStore } from '../store/shopStore';

// "Server ⇒ everything synced." When a server is available and the active list
// is still purely local (no code/recordId), promote it to a shared list
// automatically. The local items (local_ ids) are then pushed by useListSync's
// connect effect. Local-only mode remains for native builds with no serverUrl.
export function useAutoSync(invitation = false) {
    const connected = useShopStore((s) => s.sync.connected);
    const recordId = useShopStore((s) => s.sync.recordId);
    const code = useShopStore((s) => s.sync.code);
    const activeListId = useShopStore((s) => s.activeListId);
    const started = useShopStore((s) => s.items.length > 0 || !!s.listName);
    const serverUrl = useShopStore((s) => s.serverUrl);
    const autoSync = useShopStore(s => s.lists.find(l => l.id === s.activeListId)?.autoSync !== false);

    useEffect(() => {
        let cancelled = false;
        let running = false;
        let retry: ReturnType<typeof setTimeout>;
        let attempt = 0;
        const run = async () => {
            if (invitation || cancelled || running || !navigator.onLine) return;
            // Web is always served by its origin; native needs an explicit server.
            const serverAvailable = Capacitor.getPlatform() === 'web' || !!useShopStore.getState().serverUrl;
            if (!serverAvailable) return;
            // Leave admin and explicit join-by-URL flows alone.
            if (window.location.hash.startsWith('#/admin') || window.location.pathname.startsWith('/admin')) return;
            const params = new URLSearchParams(window.location.search);
            if (params.get('c') || params.get('code')) return;

            const s = useShopStore.getState();
            if (s.lists.find(l => l.id === s.activeListId)?.autoSync === false) return;
            if (s.sync.connected || s.sync.recordId || s.sync.code) return;
            // Never auto-create the pristine default list (no name, no items) — that
            // produced empty "shadow" lists, e.g. for an account that already has
            // lists elsewhere. Only promote a list the user actually started.
            if (s.items.length === 0 && !s.listName) return;

            running = true;
            clearTimeout(retry);
            s.setSyncState({ transport: 'connecting' });
            try {
                if (!await ensureGuestSession()) throw new Error('No session');
                if (cancelled) return;
                const { listName } = useShopStore.getState();
                const rec = await pb.send<{ id: string; inviteCode: string }>('/api/shoplist/lists', {
                    method: 'POST',
                    body: { name: listName || 'Shopping list' },
                });
                if (cancelled) return;
                const st = useShopStore.getState();
                // A real connect may have landed while we were creating; don't double up.
                if (st.activeListId !== activeListId || st.sync.connected || st.sync.recordId || st.sync.code) return;
                st.bindLocalCatalog(rec.id);
                st.setSyncState({ connected: true, code: rec.inviteCode, recordId: rec.id, msg: '', msgType: 'success' });
                st.registerActiveListSync({ code: rec.inviteCode, recordId: rec.id });
                st.addToSyncHistory(rec.inviteCode);
                localStorage.setItem('shopListSyncCode', rec.inviteCode);
            } catch {
                if (cancelled) return;
                useShopStore.getState().setSyncState({ transport: navigator.onLine ? 'retrying' : 'offline' });
                retry = setTimeout(run, Math.min(60000, 2000 * 2 ** attempt++));
            } finally {
                running = false;
            }
        };
        run();
        const onOnline = () => { void run(); };
        window.addEventListener('online', onOnline);
        window.addEventListener('haul:sync', onOnline);
        return () => {
            cancelled = true;
            clearTimeout(retry);
            window.removeEventListener('online', onOnline);
            window.removeEventListener('haul:sync', onOnline);
        };
    }, [connected, recordId, code, activeListId, started, serverUrl, autoSync, invitation]);
}
